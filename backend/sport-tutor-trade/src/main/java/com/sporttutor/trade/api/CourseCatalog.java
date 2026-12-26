package com.sporttutor.trade.api;

import com.sporttutor.core.*;
import java.util.*;

public interface CourseCatalog {
  long apply(Actor actor, String operation, Fields input);
  DirectoryFilter.Page packs(Actor actor, DirectoryFilter filter);
  DirectoryFilter.Page list(Actor actor, DirectoryFilter filter);
  List<Map<String, Object>> snapshot(Actor actor);
  List<Map<String, Object>> published();
}
