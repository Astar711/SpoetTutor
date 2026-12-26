package com.sporttutor.core;

import java.util.*;

public record Actor(long uid, String role, Long campus, Set<String> grants) {
  public Actor(long uid, String role, Long campus) {
    this(uid, role, campus, null);
  }

  public boolean can(String key) {
    return grants == null || grants.contains(key);
  }

  public void demand(String key) {
    Fault.allow(can(key));
  }

  public boolean root() {
    return is("ADMIN") && grants == null;
  }

  public boolean is(String kind) {
    return role.equals(kind);
  }

  public void require(String... kinds) {
    Fault.allow(Arrays.asList(kinds).contains(role));
  }

  public void scope(long id) {
    Fault.allow(is("ADMIN") || (campus != null && campus == id));
  }
}
