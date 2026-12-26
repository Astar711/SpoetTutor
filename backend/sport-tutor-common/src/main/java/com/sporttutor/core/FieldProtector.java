package com.sporttutor.core;

/** Application-owned adapter for protecting private fields before persistence. */
public interface FieldProtector {
  int version();

  void requireCurrentKey();

  String open(String field, long id, String value);

  String seal(String field, long id, String value);
}
