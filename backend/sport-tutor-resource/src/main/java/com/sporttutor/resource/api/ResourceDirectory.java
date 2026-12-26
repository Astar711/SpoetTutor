package com.sporttutor.resource.api;

import com.sporttutor.core.*;
import java.util.Map;

public interface ResourceDirectory {
  enum View { CAMPUSES, VENUES, COACHES }
  java.util.List<Map<String, Object>> campusChoices(Actor actor);
  DirectoryFilter.Page list(Actor actor, View view, Long campus, DirectoryFilter filter);
  Map<String, Object> snapshot(Actor actor, boolean details);
}
