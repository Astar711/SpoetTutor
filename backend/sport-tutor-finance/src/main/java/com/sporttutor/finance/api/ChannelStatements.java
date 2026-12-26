package com.sporttutor.finance.api;

import com.sporttutor.core.Actor;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** Input is a complete, normalized posting window, never a collection of payment instructions. */
public interface ChannelStatements {
  record Entry(String reference, long orderId, BigDecimal amount) {}
  record Difference(String reference, String reason, BigDecimal channelAmount, BigDecimal platformAmount) {}
  record Comparison(int received, int recorded, List<Difference> differences) {}

  Comparison compare(Actor actor, LocalDateTime from, LocalDateTime until, List<Entry> entries);
}
