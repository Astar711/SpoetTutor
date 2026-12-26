package com.sporttutor.core;

import static com.sporttutor.core.Fault.*;

/** Only the legacy command without either field may invert a locked row. */
public final class StateChange {
  private StateChange() {}

  public static int resolve(Fields row, Fields input) {
    int current = row.i("active");
    if (!input.values().containsKey("active") && !input.values().containsKey("revision"))
      return 1 - current;
    int desired = input.range("active", 0, 1);
    check(row.i("revision") == input.range("revision", 0, Integer.MAX_VALUE)
        && desired != current, "状态已变化，请刷新");
    return desired;
  }
}
