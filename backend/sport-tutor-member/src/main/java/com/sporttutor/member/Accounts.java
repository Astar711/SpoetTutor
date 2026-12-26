package com.sporttutor.member;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import java.time.Duration;
import java.util.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Accounts {
  private final Store db;
  private final StringRedisTemplate cache;
  private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(11);
  private final Wechat wechat;

  public Accounts(Store db, StringRedisTemplate cache, Wechat wechat) {
    this.db = db;
    this.cache = cache;
    this.wechat = wechat;
  }

  public void bind(Actor a, String code) {
    wechat.bind(a, code);
  }

  public String password(Fields f) {
    String p = f.text("password", 60);
    valid(
        p.length() >= 10 && p.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 72,
        "密码至少 10 位，最多 72 字节");
    return encoder.encode(p);
  }

  @Transactional
  public long create(Fields f, String role, Long campus) {
    String login = f.text("login", 40);
    valid(login.matches("[A-Za-z0-9_.-]{3,40}"), "账号需 3 至 40 位英文、数字或 . _ -");
    Long invite = f.ref("inviter");
    if (invite != null) db.one("select id from resource_coach where active=1 and id=?", invite);
    long uid =
        db.add(
            "insert into member_account(login,hash,name,inviter) values(?,?,?,?)",
            login,
            password(f),
            f.text("name", 40),
            invite);
    db.run("insert into member_role(uid,kind,campus) values(?,?,?)", uid, role, campus);
    if (role.equals("STUDENT")) {
      for (var item :
          db.rows(
              "select id from marketing_campaign where mode='NEW' and active=1 and (begins is null"
                  + " or begins<=now()) and (target is null or target=?) and expires>now() and"
                  + " remaining>0 order by id limit 20",
              uid)) {
        long id = new Fields(item).id();
        if (db.run(
                "update marketing_campaign set remaining=remaining-1 where id=? and active=1 and"
                    + " remaining>0 and expires>now()",
                id)
            == 1) {
          db.run("insert into marketing_coupon(owner,campaign) values(?,?)", uid, id);
          db.notifyUser(uid, "已获得新家庭优惠券，请在优惠页查看");
        }
      }
    }
    return uid;
  }

  private static final org.springframework.data.redis.core.script.DefaultRedisScript<Long> QUOTA =
      new org.springframework.data.redis.core.script.DefaultRedisScript<>(
          """
          local n=redis.call('INCR',KEYS[1])
          if n==1 then redis.call('EXPIRE',KEYS[1],120) end
          return n
          """,
          Long.class);

  public void confirmClosure(Actor a, Fields f) {
    limit("close:" + a.uid(), 5);
    var account =
        db.one(
            "select login,hash,lifecycle from member_account where id=? and enabled=1 for update",
            a.uid());
    check(account.s("lifecycle").equals("ACTIVE"), "已有待处理申请");
    valid(f.text("confirm", 40).equals(account.s("login")), "请准确输入当前登录账号");
    allow(encoder.matches(f.text("password", 72), account.s("hash")));
  }

  @Transactional
  public void rotate(Actor a, Fields f) {
    limit("rotate:" + a.uid(), 5);
    var row =
        db.one("select hash from member_account where id=? and enabled=1 for update", a.uid());
    String old = f.text("old", 72);
    allow(encoder.matches(old, row.s("hash")));
    valid(!old.equals(f.s("password")), "请使用与原密码不同的新密码");
    db.run("update member_account set hash=?,revision=revision+1 where id=?", password(f), a.uid());
    db.run(
        "insert into ops_audit(uid,kind,action,trace) values(?,?,'password',?)",
        a.uid(),
        a.role(),
        org.slf4j.MDC.get("trace"));
  }

  public void limit(String key, int max) {
    String bucket = "st:quota:" + key + ":" + System.currentTimeMillis() / 60000;
    Long n = cache.execute(QUOTA, List.of(bucket));
    if (n == null || n > max) throw new Fault(429, "操作过快，请稍后再试");
  }

  private static final String ACTIVE =
      " and (r.valid_from is null or r.valid_from<=now()) and (r.valid_until is null or"
          + " r.valid_until>now())";

  public String login(Fields f) {
    String role = f.choice("role", "ADMIN", "STUDENT", "COACH", "CAMPUS", "FINANCE");
    if (!f.s("code").isBlank()) {
      long uid = wechat.resolve(role, f.text("code", 200));
      return issue(
          db.one(
              "select a.id,a.revision,r.revision role_revision from member_account a join"
                  + " member_role r on r.uid=a.id where a.id=? and r.kind=? and a.enabled=1 and"
                  + " r.granted=1"
                  + ACTIVE,
              uid,
              role),
          role);
    }
    String login = f.text("login", 40);
    valid(login.matches("[A-Za-z0-9_.-]{3,40}"), "账号格式不正确");
    limit("account:" + login.toLowerCase(Locale.ROOT), 12);
    var rows =
        db.rows(
            "select a.id,a.hash,a.revision,r.revision role_revision from member_account a join"
                + " member_role r on a.id=r.uid where login=? and kind=? and enabled=1 and"
                + " r.granted=1"
                + ACTIVE,
            f.text("login", 40),
            role);
    if (rows.isEmpty()
        || !encoder.matches(f.text("password", 72), rows.getFirst().get("hash").toString()))
      throw new Fault(401, "账号、密码或身份错误");
    return issue(new Fields(rows.getFirst()), role);
  }

  private String issue(Fields account, String role) {
    long id = account.id();
    String token = UUID.randomUUID().toString() + UUID.randomUUID();
    cache
        .opsForValue()
        .set(
            "st:session:" + token,
            id + ":" + role + ":" + account.s("revision") + ":" + account.s("role_revision"),
            Duration.ofHours(8));
    db.run(
        "insert into ops_audit(uid,kind,action,trace) values(?,?,'login',?)",
        id,
        role,
        org.slf4j.MDC.get("trace"));
    return token;
  }

  public static boolean web(String role) {
    return !Set.of("STUDENT", "COACH").contains(role);
  }

  public Actor resolve(String token, boolean cookie) {
    if (token == null || token.length() != 72) return null;
    String value = cache.opsForValue().get("st:session:" + token);
    if (value == null) return null;
    var parts = value.split(":");
    if (parts.length != 4 || web(parts[1]) != cookie) return null;
    var roles =
        db.rows(
            "select r.campus,r.policy_id,p.rights_csv from member_role r join member_account a on"
                + " a.id=r.uid left join member_policy p on p.id=r.policy_id and p.kind=r.kind"
                + " where uid=? and r.kind=? and enabled=1 and granted=1 and a.revision=? and"
                + " r.revision=?"
                + ACTIVE,
            parts[0],
            parts[1],
            parts[2],
            parts[3]);
    if (roles.isEmpty()) return null;
    var r = new Fields(roles.getFirst());
    if (r.ref("policy_id") != null && r.s("rights_csv").isEmpty()) return null;
    return new Actor(
        Long.parseLong(parts[0]),
        parts[1],
        r.ref("campus"),
        r.ref("policy_id") == null
            ? null
            : Set.copyOf(Arrays.asList(r.s("rights_csv").split(","))));
  }

  public void logout(String token) {
    cache.delete("st:session:" + token);
  }
}
