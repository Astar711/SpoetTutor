package com.sporttutor.core;

/** Application-owned adapter for protecting private fields before persistence. */
public interface FieldProtector {
  int version();

  String seal(String field, long id, String value);
}
