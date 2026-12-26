package com.sporttutor.core;

import java.util.List;

/** Every owner is required. The account is anonymized only after dependent records are handled. */
public interface FamilyClosureStep {
  enum Owner { TEACHING, BOOKING, TRADE, OPERATIONS, MEMBER }
  Owner owner();
  void inspect(long uid, List<String> blockers);
  void erase(long uid);
}
