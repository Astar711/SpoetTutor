package com.sporttutor.teaching;

import static com.sporttutor.core.Fault.valid;

import java.math.BigDecimal;
import java.util.*;

public final class Grading {
  private Grading() {}

  // Bands are explicit and immutable, never infer a missing score.
  public static BigDecimal points(String scale, boolean lower, BigDecimal actual) {
    var bounds = new TreeMap<BigDecimal, BigDecimal>();
    for (String row : scale.split("[,，]", -1)) {
      var pair = row.strip().split("=", -1);
      valid(
          pair.length == 2
              && pair[0].matches("[0-9]{1,8}([.][0-9]{1,2})?")
              && pair[1].matches("[0-9]{1,3}([.][0-9]{1,2})?"),
          "请输入阈值=分数，多档用逗号分隔");
      BigDecimal score = new BigDecimal(pair[1]);
      valid(
          score.compareTo(BigDecimal.valueOf(100)) <= 0
              && bounds.put(new BigDecimal(pair[0]), score) == null,
          "分数超限或阈值重复");
    }
    BigDecimal prev = null;
    for (var value : bounds.values()) {
      valid(
          prev == null || (lower ? value.compareTo(prev) <= 0 : value.compareTo(prev) >= 0),
          "分数与方向矛盾");
      prev = value;
    }
    var band = lower ? bounds.ceilingEntry(actual) : bounds.floorEntry(actual);
    return band == null ? null : band.getValue();
  }
}
