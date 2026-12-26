package com.sporttutor.trade.internal.passbook.domain;

import static com.sporttutor.core.Fault.check;

/** Disjoint unit buckets. The unallocated remainder is the spendable balance before expiry. */
public record PassBalance(int units, int frozen, int used, int returned, int reserved) {
  public enum Action { FREEZE, UNFREEZE, USE, RESERVE, RESTORE, RETURN }

  public PassBalance {
    check(units > 0 && frozen >= 0 && used >= 0 && returned >= 0 && reserved >= 0
        && (long) frozen + used + returned + reserved <= units, "课时余额不一致");
  }

  public int available() {
    return units - frozen - used - returned - reserved;
  }

  /** A private lesson holds one unit. Only one refund may be pending on the issuing order. */
  public PassBalance apply(Action action, int count) {
    check(count > 0, "变更次数无效");
    switch (action) {
      case FREEZE -> check(count == 1 && available() > 0, "可用次数不足");
      case USE, UNFREEZE -> check(count == 1 && frozen > 0, "预约冻结已失效");
      case RESERVE -> check(reserved == 0 && available() >= count, "可退次数不足");
      case RESTORE, RETURN -> check(reserved == count, "退款预占次数不符");
    }
    return switch (action) {
      case FREEZE -> new PassBalance(units, frozen + 1, used, returned, reserved);
      case UNFREEZE -> new PassBalance(units, frozen - 1, used, returned, reserved);
      case USE -> new PassBalance(units, frozen - 1, used + 1, returned, reserved);
      case RESERVE -> new PassBalance(units, frozen, used, returned, count);
      case RESTORE -> new PassBalance(units, frozen, used, returned, 0);
      case RETURN -> new PassBalance(units, frozen, used, returned + count, 0);
    };
  }
}
