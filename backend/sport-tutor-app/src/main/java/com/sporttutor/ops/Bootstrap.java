package com.sporttutor.ops;

import com.sporttutor.core.*;
import com.sporttutor.member.Accounts;
import java.util.Map;
import org.springframework.boot.*;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
@Profile("!local")
public class Bootstrap implements ApplicationRunner {
  private final Accounts accounts;
  private final Store db;
  private final Environment env;

  public Bootstrap(Accounts accounts, Store db, Environment env) {
    this.accounts = accounts;
    this.db = db;
    this.env = env;
  }

  public void run(ApplicationArguments args) {
    if (db.count("select count(*) from member_account") == 0) {
      accounts.create(
          new Fields(
              Map.of(
                  "name",
                  "平台运营",
                  "login",
                  env.getRequiredProperty("sport.admin.login"),
                  "password",
                  env.getRequiredProperty("sport.admin.password"))),
          "ADMIN",
          null);
    }
  }
}
