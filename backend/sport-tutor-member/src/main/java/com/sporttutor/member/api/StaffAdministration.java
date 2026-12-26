package com.sporttutor.member.api;

import com.sporttutor.core.*;
import java.util.Map;

public interface StaffAdministration {
  long apply(Actor actor, String operation, Fields input);
  DirectoryFilter.Page accounts(Actor actor, DirectoryFilter filter);
  Map<String, Object> snapshot(Actor actor);
}
