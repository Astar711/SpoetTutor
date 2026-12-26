package com.sporttutor;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class SportTutorApplication {
  public static void main(String[] args) {
    java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Shanghai"));
    var application = new SpringApplication(SportTutorApplication.class);
    application.addInitializers(context -> ProductionSettings.verify(context.getEnvironment()));
    application.run(args);
  }
}
