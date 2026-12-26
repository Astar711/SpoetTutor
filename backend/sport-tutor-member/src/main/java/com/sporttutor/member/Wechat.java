package com.sporttutor.member;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import java.time.Duration;
import java.util.Locale;
import org.springframework.core.env.Environment;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

@Service
public class Wechat {
  private final Environment env;
  private final Store db;

  Wechat(Environment env, Store db) {
    this.env = env;
    this.db = db;
  }

  record Identity(String app, String open) {}

  record Exchange(String openid) {}

  private Identity identity(String role, String code) {
    allow(role.equals("STUDENT") || role.equals("COACH"));
    String prefix = "sport.wx." + role.toLowerCase(Locale.ROOT);
    String app = env.getProperty(prefix + ".appid", "");
    String secret = env.getProperty(prefix + ".secret", "");
    if (app.isBlank() || secret.isBlank()) throw new Fault(503, "未配置本端微信登录，请使用账号登录");
    var factory = new SimpleClientHttpRequestFactory();
    factory.setConnectTimeout(Duration.ofSeconds(2));
    factory.setReadTimeout(Duration.ofSeconds(4));
    Exchange result;
    try {
      result =
          RestClient.builder()
              .requestFactory(factory)
              .build()
              .get()
              .uri(
                  "https://api.weixin.qq.com/sns/jscode2session?appid={app}&secret={secret}&js_code={code}&grant_type=authorization_code",
                  app,
                  secret,
                  code)
              .retrieve()
              .body(Exchange.class);
    } catch (RuntimeException e) {
      throw new Fault(503, "微信服务暂不可用");
    }
    if (result == null || result.openid() == null || result.openid().isBlank())
      throw new Fault(401, "微信凭证无效");
    return new Identity(app, result.openid());
  }

  public long resolve(String role, String code) {
    var id = identity(role, code);
    return db.one(
            "select w.uid from member_wechat w join member_role r on r.uid=w.uid join"
                + " member_account a on a.id=w.uid where app_id=? and open_id=? and kind=? and"
                + " enabled=1 and granted=1",
            id.app(),
            id.open(),
            role)
        .id("uid");
  }

  public void bind(Actor actor, String code) {
    var id = identity(actor.role(), code);
    check(
        db.run(
                "insert into member_wechat(app_id,open_id,uid) select ?,?,id from member_account"
                    + " where id=? and lifecycle='ACTIVE'",
                id.app(),
                id.open(),
                actor.uid())
            == 1,
        "账号状态已更新");
  }
}
