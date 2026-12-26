package com.sporttutor.finance.api;

/** Called from the coach profile transaction while it holds the profile write lock. */
public interface RateHistory {
  void ensureBaseline(long coach);
  long snapshot(long coach, long operator, String reason);
}
