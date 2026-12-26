package com.sporttutor;

import com.sporttutor.core.*;
import com.sporttutor.member.Accounts;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;

@RestController
public class Assistant {
  private final Store db;
  private final Accounts accounts;
  private final Semaphore permits = new Semaphore(3);

  public Assistant(Store db, Accounts accounts) {
    this.db = db;
    this.accounts = accounts;
  }

  @Value("${sport.model.url:}")
  String url;

  @Value("${sport.model.name:}")
  String model;

  @Value("${sport.model.key:}")
  String key;

  @PostMapping("/api/v1/assistant")
  public Object suggest(@AuthenticationPrincipal Actor a, @RequestBody Map<String, Object> body) {
    a.require("STUDENT");
    accounts.limit("recommend:" + a.uid(), 8);
    var f = new Fields(body);
    String query = f.text("query", 120);
    long child = f.id("child");
    db.child(a, child);
    var candidates =
        db.rows(
            """
select s.id,p.name,p.sport,s.starts,v.name venue
from booking_slot s join course_product p on p.id=s.product
join resource_venue v on v.id=s.venue
where p.active=1 and v.active=1 and s.id=s.series_id and s.request_id is null
and not exists(select 1 from booking_watch w where w.slot=s.id and w.state in (\'OFFER\',\'WAIT\')) and s.starts>now() and (s.deadline is null or s.deadline>now() or s.status='FORMED')
and not exists (select 1 from booking_slot t where t.series_id=s.id and
  (t.status='VOID' or t.capacity<=(select count(*) from booking_entry b where b.slot=t.id and b.state not in ('LEAVE','CANCEL','MOVED'))
  or exists(select 1 from booking_entry b join booking_slot other on b.slot=other.id where b.child=?
  and b.state not in ('LEAVE','CANCEL','MOVED') and other.starts<t.ends and other.ends>t.starts)))
order by s.starts limit 30
""",
            child);
    if (candidates.isEmpty()) return Map.of("answer", "当前没有可约时段，可以提交个性化需求。");
    candidates.sort(
        Comparator.comparingInt(row -> -score(query, row.get("name") + " " + row.get("sport"))));
    boolean assisted = false;
    // Model can only choose a permitted id. Never send a child's profile or raw user text.
    if (url.startsWith("https://") && !key.isBlank() && permits.tryAcquire()) {
      try {
        var options =
            candidates.stream()
                .map(row -> row.get("id") + " " + row.get("sport") + " " + row.get("name"))
                .toList();
        var tags =
            candidates.stream()
                .map(row -> row.get("sport").toString())
                .filter(query::contains)
                .distinct()
                .toList();
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(4));
        var response =
            RestClient.builder()
                .requestFactory(factory)
                .build()
                .post()
                .uri(url)
                .header("Authorization", "Bearer " + key)
                .body(
                    Map.of(
                        "model",
                        model,
                        "messages",
                        List.of(
                            Map.of(
                                "role",
                                "user",
                                "content",
                                "只返回最契合目标的一个数字编号。目标 " + tags + " 可选 " + options))))
                .retrieve()
                .body(Result.class);
        var answer = response.choices().getFirst().message().content().trim();
        var chosen = candidates.stream().filter(row -> row.get("id").equals(answer)).findFirst();
        if (chosen.isPresent()) {
          candidates.remove(chosen.get());
          candidates.addFirst(chosen.get());
          assisted = true;
        }
      } catch (RuntimeException ignored) {
        /* optional ranking, database results remain usable */
      } finally {
        permits.release();
      }
    }
    var lines =
        candidates.stream()
            .limit(3)
            .map(
                x ->
                    x.get("name")
                        + " · "
                        + x.get("starts").toString().replace('T', ' ')
                        + " · "
                        + x.get("venue"))
            .toList();
    return Map.of(
        "answer",
        (assisted ? "模型辅助推荐" : "按关键词和空档匹配") + "，请在选课页核对并确认。\n" + String.join("\n", lines));
  }

  private int score(String q, String label) {
    return (int) q.chars().distinct().filter(c -> label.indexOf(c) >= 0).count();
  }

  record Result(List<Choice> choices) {}

  record Choice(Message message) {}

  record Message(String content) {}
}
