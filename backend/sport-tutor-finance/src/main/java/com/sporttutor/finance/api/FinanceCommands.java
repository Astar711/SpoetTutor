package com.sporttutor.finance.api;

import com.sporttutor.core.Actor;
import com.sporttutor.core.Fields;

/** Invoke inside the application's idempotent command transaction. */
public interface FinanceCommands {
  long apply(Actor actor, String operation, Fields input);
}
