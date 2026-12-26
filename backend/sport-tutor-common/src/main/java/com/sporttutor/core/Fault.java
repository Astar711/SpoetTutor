package com.sporttutor.core;

public class Fault extends RuntimeException {
  public final int status;

  public Fault(int status, String message) {
    super(message);
    this.status = status;
  }

  public static String code(int status) {
    return switch (status) {
      case 400 -> "INVALID_INPUT";
      case 401 -> "AUTH_REQUIRED";
      case 403 -> "ACCESS_DENIED";
      case 404 -> "NOT_AVAILABLE";
      case 409 -> "STATE_CONFLICT";
      case 413 -> "PAYLOAD_TOO_LARGE";
      case 429 -> "QUOTA_EXCEEDED";
      case 503 -> "DEPENDENCY_UNAVAILABLE";
      default -> status >= 500 ? "INTERNAL_ERROR" : "INVALID_REQUEST";
    };
  }

  public static void check(boolean ok, String text) {
    if (!ok) throw new Fault(409, text);
  }

  public static void allow(boolean ok) {
    if (!ok) throw new Fault(403, "无权执行此操作");
  }

  public static void valid(boolean ok, String text) {
    if (!ok) throw new Fault(400, text);
  }
}
