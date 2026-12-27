package com.sporttutor;

import java.util.Arrays;
import org.springframework.core.env.Environment;

/** Check the deployment profile before Flyway, seed data and network clients start. */
final class ProductionSettings {
  private ProductionSettings() {}

  static void verify(Environment e) {
    if (!e.matchesProfiles("prod")) return;
    require(!e.getProperty("sport.remote.enabled", Boolean.class, false), "simulation disabled");
    require(!e.matchesProfiles("local", "smoke"), "mixed profiles");
    require("false".equalsIgnoreCase(e.getProperty("spring.flyway.enabled")), "offline migrations");
    require("st_app".equals(e.getProperty("spring.datasource.username")), "runtime database role");
    String url = e.getRequiredProperty("spring.datasource.url");
    String[] options = url.substring(url.indexOf('?') + 1).split("&");
    require(url.startsWith("jdbc:mysql://") && url.contains("?")
        && Arrays.stream(options).filter(p -> p.regionMatches(true, 0, "sslMode=", 0, 8)).count() == 1
        && Arrays.stream(options).anyMatch("sslMode=VERIFY_IDENTITY"::equalsIgnoreCase), "MySQL TLS identity");
    require(e.getProperty("spring.data.redis.ssl.enabled", Boolean.class, false), "Redis TLS");
    require(e.getProperty("spring.rabbitmq.ssl.enabled", Boolean.class, false), "RabbitMQ TLS");
    String metrics = e.getRequiredProperty("sport.metrics.token");
    String key = e.getRequiredProperty("sport.privacy.key");
    require(key.matches("[a-fA-F0-9]{64}") && metrics.strip().length() >= 32
        && !metrics.equalsIgnoreCase(key) && !metrics.equalsIgnoreCase(e.getProperty("sport.privacy.previous")),
        "independent credentials");
    for (var k : new String[]{"spring.datasource.password", "spring.data.redis.password",
        "spring.rabbitmq.password"}) require(!e.getRequiredProperty(k).isBlank(), k);
  }

  private static void require(boolean valid, String name) {
    if (!valid) throw new IllegalStateException("Production configuration rejected: " + name);
  }
}
