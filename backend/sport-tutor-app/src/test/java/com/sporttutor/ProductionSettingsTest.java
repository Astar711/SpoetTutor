package com.sporttutor;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class ProductionSettingsTest {
  private MockEnvironment production() {
    var e = new MockEnvironment()
        .withProperty("spring.flyway.enabled", "false")
        .withProperty("spring.datasource.username", "st_app")
        .withProperty("spring.datasource.url", "jdbc:mysql://db/store?sslMode=VERIFY_IDENTITY")
        .withProperty("spring.data.redis.ssl.enabled", "true")
        .withProperty("spring.rabbitmq.ssl.enabled", "true")
        .withProperty("sport.metrics.token", "t".repeat(40))
        .withProperty("sport.privacy.key", "a".repeat(64));
    for (var k : new String[]{"spring.datasource.password", "spring.data.redis.password",
        "spring.rabbitmq.password"}) e.setProperty(k, "fixture");
    e.setActiveProfiles("prod");
    return e;
  }

  @Test void secureSettings() {
    assertDoesNotThrow(() -> ProductionSettings.verify(production()));
  }

  @Test void cannotEnableSimulatedDebitsInProduction() {
    assertThrows(IllegalStateException.class, () -> ProductionSettings.verify(
        production().withProperty("sport.remote.enabled","true")));
  }

  @Test void rejectsUnsafeCombinations() {
    var e = production();
    e.addActiveProfile("local");
    assertThrows(IllegalStateException.class, () -> ProductionSettings.verify(e));
    for (String key : new String[]{"spring.flyway.enabled", "spring.datasource.username",
        "spring.datasource.url", "spring.data.redis.ssl.enabled", "spring.rabbitmq.ssl.enabled",
        "sport.metrics.token", "spring.rabbitmq.password"})
      assertThrows(IllegalStateException.class, () -> ProductionSettings.verify(production().withProperty(key, "")), key);
    assertThrows(IllegalStateException.class, () -> ProductionSettings.verify(
        production().withProperty("sport.metrics.token", "a".repeat(64))));
  }
}
