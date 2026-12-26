package com.sporttutor;

import com.sporttutor.core.*;
import com.sporttutor.member.Accounts;
import java.util.*;
import org.springframework.boot.*;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile("local")
public class LocalExamples implements ApplicationRunner {
  private final Store db;
  private final Accounts accounts;

  LocalExamples(Store db, Accounts accounts) {
    this.db = db;
    this.accounts = accounts;
  }

  private long account(String login, String name, String role) {
    return accounts.create(
        new Fields(Map.of("login", login, "name", name, "password", "Sprint2026!")), role, null);
  }

  @Transactional
  public void run(ApplicationArguments args) {
    if (db.count("select count(*) from member_account") > 0) return;
    account("admin", "平台运营", "ADMIN");
    long family = account("parent", "林女士", "STUDENT");
    long coach = account("coach", "陈远", "COACH");
    account("finance", "财务复核", "FINANCE");
    db.run("insert into resource_campus(name,address) values('滨河校区','滨河路 18 号'),('城南校区','南湖体育公园')");
    db.run(
        "insert into resource_coach(id,campus,grade,specialty,base,rate,premium,commission,active)"
            + " values(?,1,'专业','中考专项、体能训练',4000,80,0,5,1)",
        coach);
    db.run(
        "insert into member_child(parent,name,goal,age) values(?,'小林','中考体育 · 耐力与跳远',14)", family);
    db.run(
        "insert into resource_venue(campus,name,fee,capacity)"
            + " values(1,'滨河田径场',0,30),(2,'城南训练馆',30,12)");
    db.run(
        """
insert into course_product(name,sport,kind,price,duration,units,valid_days,free_venue,cancel_hours,hold_minutes) values
('中考体能 · 一对一','体能','SINGLE',150,60,1,null,0,2,15),
('耐力进阶 · 十次卡','体能','PACK',1300,60,10,180,1,2,15),
('跳远技术 · 周末班','跳远','CLASS',560,60,4,null,0,12,15),
('敏捷训练 · 双人拼课','体能','GROUP',80,60,1,null,0,2,15)
""");
    for (int i = 0; i < 9; i++) {
      int product = i < 4 ? 1 : i < 8 ? 3 : 4;
      int day = i < 4 ? i + 1 : i < 8 ? (i - 4) * 7 + 2 : 3;
      int hour = i < 4 ? 10 : i < 8 ? 15 : 17;
      long id =
          db.add(
              "insert into"
                  + " booking_slot(product,series_id,coach,venue,campus,starts,ends,capacity,minimum,deadline)"
                  + " values(?,?,?,?,?,timestampadd(hour,?,curdate()),timestampadd(hour,?,curdate()),?,?,if(?=4,timestampadd(day,2,curdate()),null))",
              product,
              i < 4 ? i + 1 : i < 8 ? 5 : 9,
              coach,
              i == 1 ? 2 : 1,
              i == 1 ? 2 : 1,
              day * 24 + hour,
              day * 24 + hour + 1,
              i < 4 ? 1 : i < 8 ? 12 : 2,
              i == 8 ? 2 : 1,
              product);
    }
    db.run(
        "insert into marketing_campaign(name,discount,threshold,remaining,expires)"
            + " values('新学员体验券',20,100,100,date_add(now(),interval 30 day))");
    db.notifyUser(0, "欢迎来到体育家教。选择学员后可约课、购卡或提交个性化需求。");
  }
}
