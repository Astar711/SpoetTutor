package com.sporttutor.ops;

import com.sporttutor.core.*;
import com.sporttutor.trade.api.CourseCatalog;
import java.time.Duration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/v1")
public class PublicCatalog {
  public record Changed() {}

  private final CourseCatalog courses;
  private final StringRedisTemplate redis;
  private final ObjectMapper json;

  public PublicCatalog(CourseCatalog courses, StringRedisTemplate redis, ObjectMapper json) {
    this.courses = courses;
    this.redis = redis;
    this.json = json;
  }

  // No remaining seats, discounts or private addresses enter this cache.
  @GetMapping(value = "/catalog", produces = "application/json")
  public String products() {
    String key = "st:public:products:v1";
    String snapshot = redis.opsForValue().get(key);
    if (snapshot != null) return snapshot;
    snapshot = json.writeValueAsString(courses.published());
    redis.opsForValue().set(key, snapshot, Duration.ofSeconds(45));
    return snapshot;
  }

  @TransactionalEventListener
  public void invalidate(Changed event) {
    redis.delete("st:public:products:v1");
  }
}
