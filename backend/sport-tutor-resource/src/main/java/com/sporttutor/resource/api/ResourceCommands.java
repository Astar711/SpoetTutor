package com.sporttutor.resource.api;

import com.sporttutor.core.*;

public interface ResourceCommands {
  void onboard(Actor actor, long uid, long campus, Fields input);
  long apply(Actor actor, String operation, Fields input);
}
