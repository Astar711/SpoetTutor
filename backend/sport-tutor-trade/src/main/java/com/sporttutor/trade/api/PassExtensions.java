package com.sporttutor.trade.api;

import com.sporttutor.core.Actor;
import com.sporttutor.core.Fields;

/** All extension commands require an existing transaction. */
public interface PassExtensions {
  long apply(Actor actor, Fields input, boolean decision);

  /** Used only while executing a verified account closure. */
  void redact(long owner);
}
