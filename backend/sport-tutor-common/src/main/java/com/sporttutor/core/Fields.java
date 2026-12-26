package com.sporttutor.core;

import static com.sporttutor.core.Fault.*;

import java.math.*;
import java.time.*;
import java.util.*;

/** Command boundary. All client numbers, dates and enum choices are parsed here. */
public record Fields(Map<String, ?> values) {
  public String s(String key) {
    Object v = values.get(key);
    return v == null ? "" : v.toString().strip();
  }

  public String text(String key, int max) {
    var v = s(key);
    valid(!v.isBlank() && v.length() <= max, "请填写 " + key + "，最多 " + max + " 字");
    return v;
  }

  public String opt(String key, int max) {
    return s(key).isBlank() ? "" : text(key, max);
  }

  public String choice(String key, String... allowed) {
    valid(List.of(allowed).contains(s(key)), "选项无效 " + key);
    return s(key);
  }

  public Long ref(String key) {
    return s(key).isBlank() ? null : id(key);
  }

  public long id(String key) {
    long n = Long.parseLong(s(key));
    valid(n > 0, "无效编号");
    return n;
  }

  public long id() {
    return id("id");
  }

  public int i(String key) {
    return Integer.parseInt(s(key));
  }

  public int range(String key, int min, int max) {
    int n = i(key);
    valid(n >= min && n <= max, key + " 应在 " + min + " 至 " + max + " 之间");
    return n;
  }

  public BigDecimal dec(String key) {
    return new BigDecimal(s(key));
  }

  public BigDecimal money(String key) {
    valid(s(key).matches("[0-9]{1,8}([.][0-9]{1,2})?"), "金额格式错误 " + key);
    return dec(key).setScale(2);
  }

  public boolean yes(String key) {
    return "1".equals(s(key)) || "true".equals(s(key));
  }

  public LocalDateTime time(String key) {
    return LocalDateTime.parse(s(key).replace(' ', 'T'));
  }

  public Object get(String key) {
    return values.get(key);
  }
}
