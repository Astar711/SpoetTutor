package com.sporttutor.member.api;

import com.sporttutor.core.*;
import java.util.*;

public interface FamilyProfiles {
  long apply(Actor actor, String operation, Fields input);
  DirectoryFilter.Page roster(Actor actor, DirectoryFilter filter);
  int childCount(Actor actor);
  List<Map<String, Object>> children(Actor actor);
  Map<String, Object> snapshot(Actor actor);
  Map<String, String> emergency(Actor actor, Fields input);
}
