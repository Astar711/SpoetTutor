package com.sporttutor;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import com.sporttutor.member.Accounts;
import com.sporttutor.resource.api.Campuses;
import com.sporttutor.teaching.api.TeachingQueries;
import jakarta.servlet.http.*;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1")
public class Api {
  private final Store db;
  private final com.sporttutor.ops.Privacy privacy;
  private final com.sporttutor.trade.api.TradeFacade trade;
  private final Accounts accounts;
  private final java.util.concurrent.Semaphore decoders = new java.util.concurrent.Semaphore(2);
  private final Commands commands;
  private final Dashboard dashboard;
  private final TeachingQueries teaching;
  private final Campuses campuses;

  public Api(
      Store db,
      com.sporttutor.ops.Privacy privacy,
      com.sporttutor.trade.api.TradeFacade trade,
      Accounts accounts,
      Commands commands,
      Dashboard dashboard,
      TeachingQueries teaching,
      Campuses campuses) {
    this.db = db;
    this.privacy = privacy;
    this.trade = trade;
    this.accounts = accounts;
    this.commands = commands;
    this.dashboard = dashboard;
    this.teaching = teaching;
    this.campuses = campuses;
  }

  @GetMapping("/campuses")
  Object campuses() {
    return campuses.list();
  }

  @PostMapping("/register")
  Object register(@RequestBody Map<String, Object> body) {
    return Map.of("id", String.valueOf(accounts.create(new Fields(body), "STUDENT", null)));
  }

  private void cookie(HttpServletResponse res, String token, HttpServletRequest req) {
    res.addHeader(
        "Set-Cookie",
        ResponseCookie.from("st_admin", token)
            .path("/api")
            .httpOnly(true)
            .sameSite("Strict")
            .secure(req.isSecure())
            .maxAge(token.isEmpty() ? 0 : 28800)
            .build()
            .toString());
  }

  @PostMapping("/login")
  Object login(
      @RequestBody Map<String, Object> body, HttpServletRequest req, HttpServletResponse res) {
    Fields fields = new Fields(body);
    String token = accounts.login(fields);
    if (Accounts.web(fields.s("role"))) {
      cookie(res, token, req);
      return Map.of("web", true);
    }
    return Map.of("token", token);
  }

  @PostMapping("/password")
  Object changePassword(
      @AuthenticationPrincipal Actor a,
      @RequestBody Map<String, Object> body,
      HttpServletResponse res,
      HttpServletRequest req) {
    accounts.rotate(a, new Fields(body));
    if (Accounts.web(a.role())) cookie(res, "", req);
    return Map.of("ok", true);
  }

  @PostMapping("/logout")
  Object logout(HttpServletRequest req, HttpServletResponse res, @AuthenticationPrincipal Actor a) {
    accounts.logout((String) req.getAttribute("token"));
    if (Accounts.web(a.role())) cookie(res, "", req);
    return Map.of("ok", true);
  }

  @GetMapping("/dashboard")
  Object data(@AuthenticationPrincipal Actor a,
      @RequestParam(defaultValue = "true") boolean includeTrade,
      @RequestParam(defaultValue = "true") boolean includeBooking,
      @RequestParam(defaultValue = "true") boolean includePasses,
      @RequestParam(defaultValue = "true") boolean includeTeaching,
      @RequestParam(defaultValue = "true") boolean includeFinance,
      @RequestParam(defaultValue = "true") boolean includeResources,
      @RequestParam(defaultValue = "true") boolean includeMarketing,
      @RequestParam(defaultValue = "true") boolean includeSupport) {
    return dashboard.view(a, includeTrade, includeBooking, includePasses, includeTeaching, includeFinance, includeResources, includeMarketing, includeSupport);
  }

  @PostMapping("/bind")
  Object bind(@AuthenticationPrincipal Actor a, @RequestBody Map<String, Object> body) {
    accounts.bind(a, new Fields(body).text("code", 200));
    return Map.of("ok", true);
  }

  @PostMapping("/refund-preview")
  Object quote(@AuthenticationPrincipal Actor a, @RequestBody Map<String, Object> body) {
    a.demand("tradeRead");
    return trade.preview(a, new Fields(body));
  }

  @PostMapping("/commands/{op}")
  Object command(
      @AuthenticationPrincipal Actor a,
      @PathVariable String op,
      @RequestHeader("Idempotency-Key") String nonce,
      @RequestBody Map<String, Object> body) {
    return Map.of("id", commands.execute(a, op, new Fields(body), nonce));
  }

  @PostMapping("/emergency")
  ResponseEntity<?> reveal(
      @AuthenticationPrincipal Actor a, @RequestBody Map<String, Object> body) {
    allow(a.root());
    accounts.limit("emergency:" + a.uid(), 5);
    var f = new Fields(body);
    var c = db.one("select contact,caution from member_child where id=?", f.id());
    String reason = f.choice("reason", "EMERGENCY", "GUARDIAN_REQUEST");
    db.run(
        "insert into ops_audit(uid,kind,action,ref_id,trace,reason) values(?,?,'emergency',?,?,?)",
        a.uid(),
        a.role(),
        f.id(),
        org.slf4j.MDC.get("trace"),
        reason);
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(
            Map.of(
                "contact",
                privacy.open("contact", f.id(), c.s("contact")),
                "caution",
                privacy.open("caution", f.id(), c.s("caution"))));
  }

  @PostMapping("/photos/{id}")
  Object attach(
      @AuthenticationPrincipal Actor a, @PathVariable long id, @RequestParam MultipartFile file)
      throws Exception {
    a.demand("photoWrite");
    accounts.limit("media:" + a.uid(), 8);
    if (!decoders.tryAcquire()) throw new Fault(429, "图片处理繁忙");
    try {
      long child = teaching.photoOwner(a, id);
      try (var stream = file.getInputStream();
          var input = javax.imageio.ImageIO.createImageInputStream(stream)) {
        var readers = javax.imageio.ImageIO.getImageReaders(input);
        valid(readers.hasNext(), "请选择 JPG 或 PNG");
        var reader = readers.next();
        try {
          reader.setInput(input);
          valid(
              Set.of("JPEG", "PNG").contains(reader.getFormatName().toUpperCase())
                  && (long) reader.getWidth(0) * reader.getHeight(0) <= 6000000,
              "图片尺寸或格式不支持");
          var out = new java.io.ByteArrayOutputStream();
          javax.imageio.ImageIO.write(reader.read(0), "png", out);
          valid(out.size() < 8000000, "请压缩图片");
          privacy.attach(a, child, id, privacy.photo(true, id, out.toByteArray()));
        } finally {
          reader.dispose();
        }
      }
      return Map.of("ok", true);
    } catch (javax.imageio.IIOException ex) {
      throw new Fault(400, "图片内容损坏");
    } finally {
      decoders.release();
    }
  }

  @GetMapping("/photos/{id}")
  ResponseEntity<byte[]> photo(@AuthenticationPrincipal Actor a, @PathVariable long id) {
    a.demand("photoRead");
    accounts.limit("photo:" + a.uid(), 50);
    byte[] raw = teaching.photo(a, id);
    if (raw == null) throw new Fault(404, "照片不存在");
    byte[] bytes = privacy.photo(false, id, raw);
    privacy.audit(a, "photoRead", id);
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .contentType(MediaType.IMAGE_PNG)
        .body(bytes);
  }
}
