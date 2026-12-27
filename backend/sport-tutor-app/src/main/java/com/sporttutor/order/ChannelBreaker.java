package com.sporttutor.order;

import java.time.Duration;
import java.util.function.LongSupplier;

/** Per-instance admission. A successful half-open probe is required to resume traffic. */
final class ChannelBreaker {
  private final LongSupplier clock;
  private long reopen, generation;
  private int failures;
  private boolean probing;

  ChannelBreaker(LongSupplier clock) { this.clock = clock; }

  synchronized long acquire() {
    if (failures < 3) return generation;
    if (probing || clock.getAsLong() - reopen < 0) return -1;
    probing = true;
    return generation;
  }

  // Losing a database claim gives no information about channel health.
  synchronized void releaseUnused(long stamp) {
    if (stamp == generation) probing = false;
  }

  synchronized void finish(long stamp, boolean healthy) {
    if (stamp != generation) return;
    if (healthy) {
      failures = 0;
      probing = false;
    } else if (++failures >= 3) {
      probing = false;
      reopen = clock.getAsLong() + Duration.ofSeconds(5).toNanos();
      generation++;
    }
  }
}
