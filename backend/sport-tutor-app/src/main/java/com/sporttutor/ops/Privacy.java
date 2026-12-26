package com.sporttutor.ops;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.sporttutor.core.*;
import java.security.*;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.*;
import org.springframework.stereotype.Component;

@Component
@org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization
public class Privacy implements FieldProtector {
  private final Store db;
  private final int version;
  private final SecretKeySpec key;
  private final SecretKeySpec previous;
  private final SecureRandom random = new SecureRandom();

  public int version() {
    return version;
  }

  public Privacy(Store db, String hex) {
    this(db, hex, 1, "");
  }

  @org.springframework.beans.factory.annotation.Autowired
  public Privacy(
      Store db,
      @org.springframework.beans.factory.annotation.Value("${sport.privacy.key}") String hex,
      @org.springframework.beans.factory.annotation.Value("${sport.privacy.version:1}") int version,
      @org.springframework.beans.factory.annotation.Value("${sport.privacy.previous:}")
          String prior) {
    if (version < 1 || version > 127)
      throw new IllegalArgumentException("Unsupported data key version");
    this.db = db;
    this.version = version;
    this.key = parse(hex);
    this.previous = prior.isBlank() ? null : parse(prior);
    if (previous != null && (version == 1 || key.equals(previous)))
      throw new IllegalArgumentException("Expected distinct successive data keys");
  }

  private static SecretKeySpec parse(String hex) {
    if (!hex.matches("[a-fA-F0-9]{64}")) throw new IllegalStateException("Missing privacy key");
    return new SecretKeySpec(HexFormat.of().parseHex(hex), "AES");
  }

  private void fence() {
    if (db != null
        && db.one("select active_version from member_key_check where id=1 for share")
                .i("active_version")
            != version) throw new Fault(503, "数据密钥版本已切换，请重新连接服务");
  }

  private byte[] crypt(boolean seal, String purpose, byte[] input) {
    try {
      var cipher = Cipher.getInstance("AES/GCM/NoPadding");
      byte[] iv = new byte[12];
      if (seal) random.nextBytes(iv);
      else {
        if (input == null || input.length < 29 || input[0] < 1)
          throw new IllegalStateException("Invalid protected field");
        System.arraycopy(input, 1, iv, 0, 12);
      }
      int header = seal ? version : input[0];
      var material = header == version ? key : header == version - 1 ? previous : null;
      if (material == null)
        throw new IllegalStateException("Protected data unavailable for key version " + header);
      cipher.init(
          seal ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE,
          material,
          new GCMParameterSpec(128, iv));
      cipher.updateAAD(("st:v" + header + ":" + purpose).getBytes(UTF_8));
      if (!seal) return cipher.doFinal(input, 13, input.length - 13);
      return java.nio.ByteBuffer.allocate(13 + cipher.getOutputSize(input.length))
          .put((byte) version)
          .put(iv)
          .put(cipher.doFinal(input))
          .array();
    } catch (GeneralSecurityException ex) {
      throw new IllegalStateException("Protected data unavailable", ex);
    }
  }

  public String seal(String field, long id, String value) {
    if (field.equals("place")) fence();
    return value.isEmpty()
        ? ""
        : Base64.getEncoder().encodeToString(crypt(true, field + ":" + id, value.getBytes(UTF_8)));
  }

  public String open(String field, long id, String value) {
    return value.isEmpty()
        ? ""
        : new String(crypt(false, field + ":" + id, Base64.getDecoder().decode(value)), UTF_8);
  }

  public byte[] photo(boolean seal, long id, byte[] bytes) {
    return crypt(seal, "photo:" + id, bytes);
  }

  public void save(long id, Fields f) {
    fence();
    db.run(
        "update member_child set protected_data=?,contact=?,caution=?,share_caution=? where id=?",
        version,
        seal("contact", id, f.opt("contact", 70)),
        seal("caution", id, f.opt("caution", 180)),
        f.yes("share_caution"),
        id);
  }

  @jakarta.annotation.PostConstruct
  void upgrade() {
    db.run(
        "insert into member_key_check(id,proof,active_version) values(1,?,?) on duplicate key"
            + " update id=id",
        seal("proof", 1, "ready"),
        version);
    var guard = db.one("select * from member_key_check where id=1");
    int current = guard.i("active_version");
    if (current > version || current < version - 1)
      throw new IllegalStateException("Unsupported or stale privacy key");
    verify(guard.s("proof"));
    if (current != version) {
      if (guard.get("retiring_version") != null)
        throw new IllegalStateException("Resume current rotation first");
      if (db.run(
              "update member_key_check set"
                  + " retiring_version=active_version,retiring_proof=proof,active_version=?,proof=?"
                  + " where id=1 and active_version=? and retiring_version is null",
              version,
              seal("proof", 1, "ready"),
              current)
          != 1) throw new IllegalStateException("Concurrent rotation");
    }
    guard = db.one("select * from member_key_check where id=1");
    boolean rotating = guard.get("retiring_version") != null;
    if (rotating) {
      verify(guard.s("retiring_proof"));
      db.run(
          "insert into member_key_history(version_no,previous_no) values(?,?) on duplicate key"
              + " update version_no=version_no",
          version,
          version - 1);
    }
    // Each conditional update commits independently. Re-entering only touches outstanding rows.
    for (; ; ) {
      var batch =
          db.rows(
              "select id,place,protected_place v from booking_slot where place is not null and"
                  + " protected_place<>? limit 128",
              version);
      if (batch.isEmpty()) break;
      for (var row : batch) {
        var f = new Fields(row);
        db.run(
            "update booking_slot set place=?,protected_place=? where id=? and protected_place=? and"
                + " place is not null",
            rewrite(f, "place"),
            version,
            f.id(),
            f.i("v"));
      }
    }
    for (; ; ) {
      var batch =
          db.rows(
              "select id,contact,caution,protected_data v from member_child where protected_data<>?"
                  + " and (contact is not null or caution is not null) limit 128",
              version);
      if (batch.isEmpty()) break;
      for (var row : batch) {
        var f = new Fields(row);
        db.run(
            "update member_child set contact=?,caution=?,protected_data=? where id=? and"
                + " protected_data=? and (contact is not null or caution is not null)",
            rewrite(f, "contact"),
            rewrite(f, "caution"),
            version,
            f.id(),
            f.i("v"));
      }
    }
    for (; ; ) {
      var batch =
          db.rows(
              "select id,photo,protected_photo v from teaching_record where protected_photo<>? and"
                  + " photo is not null limit 1",
              version);
      if (batch.isEmpty()) break;
      var f = new Fields(batch.getFirst());
      byte[] image = (byte[]) f.get("photo");
      if (f.i("v") != 0) image = photo(false, f.id(), image);
      db.run(
          "update teaching_record set photo=?,protected_photo=? where id=? and protected_photo=?"
              + " and photo is not null",
          photo(true, f.id(), image),
          version,
          f.id(),
          f.i("v"));
    }
    if (rotating) {
      db.run(
          "update member_key_history set completed_at=now() where version_no=? and completed_at is"
              + " null",
          version);
      db.run(
          "update member_key_check set retiring_proof=null,retiring_version=null,rotated_at=now()"
              + " where id=1 and active_version=? and retiring_version=?",
          version,
          version - 1);
    }
  }

  private void verify(String proof) {
    if (!"ready".equals(open("proof", 1, proof)))
      throw new IllegalStateException("Key check failed");
  }

  private String rewrite(Fields f, String name) {
    String raw = f.s(name);
    return seal(name, f.id(), f.i("v") == 0 ? raw : open(name, f.id(), raw));
  }

  @org.springframework.transaction.annotation.Transactional
  public void attach(Actor a, long child, long record, byte[] encrypted) {
    fence();
    var c = db.one("select parent,media_blocked from member_child where id=? for update", child);
    db.requireActiveFamily(c.id("parent"));
    Fault.check(!c.yes("media_blocked"), "家庭已停用影像功能");
    Fault.check(
        db.run(
                "update teaching_record set photo=?,protected_photo=? where id=? and child=? and"
                    + " author=?",
                encrypted,
                version,
                record,
                child,
                a.uid())
            == 1,
        "记录已变化");
    audit(a, "photoWrite", record);
  }

  public long mediaConsent(Actor a, Fields f) {
    a.require("STUDENT");
    var c = db.child(a, f.id());
    boolean block = f.range("blocked", 0, 1) == 1;
    Fault.check(c.yes("media_blocked") != block, "影像授权已变化");
    if (block) {
      Fault.valid(f.text("confirm", 40).equals(c.s("name")), "请输入学员姓名确认清除全部照片");
      db.run("update teaching_record set photo=null where child=? and photo is not null", c.id());
      db.run("update member_guardian set allow_media=0 where child=?", c.id());
    }
    db.run("update member_child set media_blocked=?,revision=revision+1 where id=?", block, c.id());
    db.run(
        "insert into member_consent(child,guardian,actor,action,allow_media) values(?,?,?,?,?)",
        c.id(),
        a.uid(),
        a.uid(),
        block ? "mediaBlock" : "mediaResume",
        !block);
    return c.id();
  }

  public static final String ACTIVE =
      " g.state='ACTIVE' and (g.expires is null or g.expires>now()) ";
  public static final String VISIBLE =
      ACTIVE + " and (g.share_scope='ALL' or (g.share_scope='NEW' and t.id>g.after_record)) ";

  public void audit(Actor a, String action, long id) {
    db.run(
        "insert into ops_audit(uid,kind,action,ref_id,trace) values(?,?,?,?,?)",
        a.uid(),
        a.role(),
        action,
        id,
        org.slf4j.MDC.get("trace"));
  }
}
