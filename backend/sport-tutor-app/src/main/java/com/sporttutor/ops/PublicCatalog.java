package com.sporttutor.ops;

import com.sporttutor.core.Fault;
import com.sporttutor.trade.api.CourseCatalog;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/v1")
public class PublicCatalog {
  public record Changed() {}

  // A single Redis key stores either a lease or the public JSON list. Deleting it
  // after commit also prevents a slower, pre-commit reader from repopulating it.
  private static final String KEY = "st:public:products:v2";
  private static final DefaultRedisScript<Long> PUBLISH = new DefaultRedisScript<>("""
      if redis.call('get',KEYS[1]) ~= ARGV[1] then return 0 end
      redis.call('set',KEYS[1],ARGV[2],'EX',45)
      return 1
      """, Long.class);

  private final CourseCatalog courses;
  private final StringRedisTemplate redis;
  private final ObjectMapper json;
  private final MeterRegistry registry;

  public PublicCatalog(CourseCatalog courses, StringRedisTemplate redis, ObjectMapper json, MeterRegistry registry) {
    this.courses = courses;
    this.redis = redis;
    this.json = json;
    this.registry = registry;
  }

  @GetMapping(value = "/catalog", produces = "application/json")
  public String products() {
    try {
      for (int attempt = 0; attempt < 7; attempt++) {
        String value = redis.opsForValue().get(KEY);
        if (value != null && value.startsWith("[")) {
          count(attempt == 0 ? "hit" : "shared");
          return value;
        }
        if (value == null) {
          String owner = "loading:" + UUID.randomUUID();
          if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(KEY, owner, Duration.ofSeconds(3)))) {
            String snapshot = json.writeValueAsString(courses.published());
            if (Long.valueOf(1).equals(redis.execute(PUBLISH, List.of(KEY), owner, snapshot))) {
              count("loaded");
              return snapshot;
            }
            count("superseded");
            continue;
          }
        }
        Thread.sleep(Math.min(50, 5L << attempt));
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (DataAccessException e) {
      count("unavailable");
      throw new Fault(503, "目录暂不可用");
    }
    count("busy");
    throw new Fault(503, "目录正在更新，请稍后重试");
  }

  @TransactionalEventListener
  public void invalidate(Changed event) {
    try {
      redis.delete(KEY);
      count("invalidated");
    } catch (DataAccessException e) {
      // The database has committed. Do not misreport this as a failed command.
      count("invalidation_failed");
    }
  }

  private void count(String outcome) {
    registry.counter("sport.catalog.requests", "outcome", outcome).increment();
  }
}
