package com.sporttutor;

import static com.sporttutor.core.Fault.*;

import com.sporttutor.core.*;
import com.sporttutor.member.Accounts;
import com.sporttutor.resource.api.Campuses;
import jakarta.servlet.http.*;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
public class Api {
  private final com.sporttutor.trade.api.TradeFacade trade;
  private final Accounts accounts;
  private final Commands commands;
  private final Dashboard dashboard;
  private final Campuses campuses;

  public Api(
      com.sporttutor.trade.api.TradeFacade trade,
      Accounts accounts,
      Commands commands,
      Dashboard dashboard,
      Campuses campuses) {
    this.trade = trade;
    this.accounts = accounts;
    this.commands = commands;
    this.dashboard = dashboard;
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
}
