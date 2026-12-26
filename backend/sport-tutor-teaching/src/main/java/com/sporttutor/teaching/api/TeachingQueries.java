package com.sporttutor.teaching.api;

import com.sporttutor.core.Actor;
import java.math.BigDecimal;
import java.util.*;

public interface TeachingQueries {
  enum Kind { PLAN, TEST, TRAIN, REPORT }
  enum State { OPEN, SUBMITTED, REVIEWED }

  record Page<T>(List<T> items, String nextCursor) {}
  record Filter(Long cursor, int limit, String q, Long child) {}
  record Growth(String id, String child, String student, String author, String writer,
      String kind, String title, String body, BigDecimal result, String unit, String standard_id,
      BigDecimal points, String created_at, int has_photo, String region, Integer season,
      String direction, BigDecimal target, BigDecimal previous_result) {}
  record Assignment(String id, String child, String student, String teacher, String slot,
      String title, String details, String due, String state, String submission, String answer,
      String submitted_at, String feedback, String created_at) {}
  record Standard(String id, String region, int season, String title, String unit, String direction,
      BigDecimal target, String scale, String created_at) {}
  record Learner(String id, String name) {}

  Page<Growth> records(Actor actor, Filter filter, Kind kind);
  Growth record(Actor actor, long id);
  Page<Assignment> assignments(Actor actor, Filter filter, State state);
  Assignment assignment(Actor actor, long id);
  Page<Standard> standards(Actor actor, String cursor, int limit, String q);
  Page<Learner> learners(Actor actor, Long cursor, int limit, String q);
  long photoOwner(Actor actor, long id);
  byte[] photo(Actor actor, long id);
  Map<String, Object> snapshot(Actor actor);
}
