package com.sporttutor.teaching.api;

import com.sporttutor.core.Actor;
import com.sporttutor.core.Fields;

/** Both HTTP adapters must enter through the application's command transaction. */
public interface TeachingCommands {
  long apply(Actor actor, String operation, Fields input);
}
