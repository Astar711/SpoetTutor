package com.sporttutor.finance.api;

import com.sporttutor.core.Actor;
import java.util.*;

/** Narrow projections. ID fields and cursors are strings, amounts are decimal numbers. */
public interface FinanceQueries {
  enum View {
    BILLS, EARNINGS, RATES, EXPENSES, CASH, MONTHS, EARNED,
    RECONCILIATION, CHANNELS, PENDING, DIFFERENCES, RECEIPTS
  }
  enum Status { OPEN, DISPUTED, CONFIRMED, PAID }
  record Filter(String cursor, int limit, String period, Long coach, Status state, String q) {}
  record Page(List<Map<String, Object>> items, String nextCursor) {}
  record Summary(Map<String, ?> totals, Map<String, ?> liability, int orderDifferences,
      int channelDifferences) {}
  record Statement(Map<String, Object> bill, Page events) {}

  Page list(Actor actor, View view, Filter filter);
  Statement statement(Actor actor, long id, String cursor, int limit);
  Page lines(Actor actor, long id, Integer revision, String cursor, int limit);
  record Overview(Map<String, ?> totals, Map<String, ?> liability) {}
  Overview overview(Actor actor);
  Summary summary(Actor actor);
  Map<String, Object> snapshot(Actor actor);
  List<Map<String, Object>> export(Actor actor, boolean payroll, long before);
}
