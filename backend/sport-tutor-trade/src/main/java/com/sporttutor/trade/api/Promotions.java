package com.sporttutor.trade.api;

import com.sporttutor.core.*;
import java.util.Map;

public interface Promotions {
  enum View { CAMPAIGNS, COUPONS, OFFERS }
  long apply(Actor actor, String operation, Fields input);
  DirectoryFilter.Page choices(Actor actor, View view, long product, Long campus, DirectoryFilter filter);
  DirectoryFilter.Page list(Actor actor, View view, DirectoryFilter filter);
  Map<String, Object> snapshot(Actor actor, boolean details);
}
