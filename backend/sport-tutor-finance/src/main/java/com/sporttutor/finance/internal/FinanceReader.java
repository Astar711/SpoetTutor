package com.sporttutor.finance.internal;

import static com.sporttutor.core.Fault.*;
import static com.sporttutor.finance.api.FinanceQueries.View.*;

import com.sporttutor.core.*;
import com.sporttutor.finance.api.FinanceQueries;
import com.sporttutor.finance.internal.domain.BillState;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 10)
public class FinanceReader implements FinanceQueries {
  private static final String BILL = """
      select t.id,t.coach,t.period,t.base,t.total,t.state,t.note,t.revision,t.line_through,
        a.name teacher from finance_bill t join member_account a on a.id=t.coach where true
      """;
  private static final String LINE = """
      select t.id,t.coach,t.source,t.amount,t.memo,t.period,t.created_at,t.campus,t.operator_id,
        t.category,t.proof,t.reversed_by,t.expense_day,t.pay_mode,t.basis,t.rate
      from finance_line t where true
      """;
  private static final String CHANNELS_SQL = """
      select t.id,t.order_id,t.reference_id,t.amount,t.scenario,t.state,t.due,t.resolution,
        t.created_at,o.title,o.total from trade_mock_channel t join trade_order o on o.id=t.order_id
      where true
      """;

  private final Store db;
  private final Reports reports;

  public FinanceReader(Store db, Reports reports) {
    this.db = db;
    this.reports = reports;
  }

  private static void payroll(Actor actor) {
    actor.require("ADMIN", "FINANCE", "COACH");
    actor.demand("payrollRead");
  }

  private static void finance(Actor actor) {
    actor.require("ADMIN", "FINANCE");
    actor.demand("financeRead");
  }

  @Override
  public Page list(Actor actor, View view, Filter filter) {
    if (view == BILLS || view == EARNINGS || view == RATES) payroll(actor);
    else finance(actor);
    if (view == RATES) actor.require("ADMIN", "FINANCE");
    valid(filter.limit() >= 1 && filter.limit() <= 100, "每页可查 1 至 100 条");
    return page(actor, view, filter);
  }

  private Page page(Actor actor, View view, Filter f) {
    var query = new Query(switch (view) {
      case BILLS -> BILL;
      case EARNINGS -> LINE + " and t.coach is not null";
      case EXPENSES -> LINE + " and t.coach is null";
      case RATES -> """
          select t.id,t.coach,t.base,t.rate,t.pay_mode,t.commission,t.starts,t.operator_id,t.reason
          from finance_rate t where true
          """;
      case CASH -> """
          select t.id,t.order_id,t.reference_id,t.amount,t.channel,t.created_at
          from trade_cash t where true
          """;
      case CHANNELS -> CHANNELS_SQL;
      case PENDING -> CHANNELS_SQL + " and t.state in ('CAPTURED','EXCEPTION')";
      case RECEIPTS -> """
          select t.id,t.order_id,t.operator_id,t.action,t.proof,t.note,t.created_at
          from trade_review_log t where true
          """;
      case MONTHS -> wrap(Reports.MONTHS);
      case EARNED -> wrap(Reports.EARNED);
      case RECONCILIATION -> wrap(Reports.ORDER_GAP);
      case DIFFERENCES -> wrap(Reports.CHANNEL_GAP);
    });
    if (f.coach() != null) {
      valid(f.coach() > 0 && (view == BILLS || view == EARNINGS || view == RATES), "教练筛选无效");
      allow(!actor.is("COACH") || actor.uid() == f.coach());
    }
    if (actor.is("COACH")) query.and("t.coach=?", actor.uid());
    else if (f.coach() != null) query.and("t.coach=?", f.coach());
    if (f.state() != null) {
      valid(view == BILLS, "状态只适用于账单");
      query.and("t.state=?", f.state().name());
    }
    if (f.period() != null) {
      var month = BillState.period(f.period());
      switch (view) {
        case BILLS, EARNINGS, EXPENSES, MONTHS, EARNED -> query.and("t.period=?", month.toString());
        case CASH, CHANNELS, PENDING, RECEIPTS, RATES -> {
          var column = view == RATES ? "t.starts" : "t.created_at";
          query.and(column + ">=? and " + column + "<?", month.atDay(1), month.plusMonths(1).atDay(1));
        }
        default -> throw new Fault(400, "该视图不支持月份筛选");
      }
    }
    if (f.q() != null && !f.q().isBlank()) {
      valid(f.q().length() <= 80, "查询词过长");
      String field = switch (view) {
        case BILLS -> "concat_ws(' ',a.name,t.period,t.note)";
        case EARNINGS, EXPENSES -> "concat_ws(' ',t.source,t.memo,t.category,t.proof)";
        case CASH, DIFFERENCES -> "t.reference_id";
        case RECONCILIATION -> "t.code";
        case CHANNELS, PENDING -> "concat_ws(' ',t.reference_id,o.title)";
        case RECEIPTS -> "concat_ws(' ',t.order_id,t.proof,t.note)";
        case RATES -> "t.reason";
        default -> throw new Fault(400, "请按月份筛选");
      };
      query.and("locate(?," + field + ")>0", f.q().strip());
    }
    if (view == DIFFERENCES) {
      if (f.cursor() != null) {
        var parts = f.cursor().split("_", -1);
        valid(parts.length == 2 && parts[1].matches("[01]"), "差异游标无效");
        long key = cursor(parts[0]);
        query.and("(t.id<? or (t.id=? and t.origin<?))", key, key, Integer.parseInt(parts[1]));
      }
      return query.fetch(f.limit(), "t.id desc,t.origin desc", x -> x.s("id") + "_" + x.s("origin"));
    }
    if (view == MONTHS || view == EARNED) {
      boolean campus = view == EARNED;
      if (f.cursor() != null) {
        String[] parts = f.cursor().split("_", -1);
        valid(parts.length == (campus ? 2 : 1), "月份游标无效");
        var period = BillState.period(parts[0]).toString();
        if (campus)
          query.and("(t.period<? or (t.period=? and t.campus<?))", period, period, cursor(parts[1]));
        else query.and("t.period<?", period);
      }
      return query.fetch(f.limit(), campus ? "t.period desc,t.campus desc" : "t.period desc",
          x -> x.s("period") + (campus ? "_" + x.s("campus") : ""));
    }
    return query.byId(f.cursor(), f.limit());
  }

  private static String wrap(String projection) {
    return "select t.* from (" + projection + ") t where true";
  }

  private Map<String,Object> bill(Actor actor, long id) {
    payroll(actor);
    valid(id > 0, "账单编号无效");
    var rows = actor.is("COACH")
        ? db.projection(BILL + " and t.id=? and t.coach=?", id, actor.uid())
        : db.projection(BILL + " and t.id=?", id);
    if (rows.isEmpty()) throw new Fault(404, "账单不存在或不可用");
    return rows.getFirst();
  }

  @Override
  public Statement statement(Actor actor, long id, String cursor, int limit) {
    var bill = bill(actor, id);
    valid(limit >= 1 && limit <= 100, "分页范围无效");
    var query = new Query("""
        select t.id,t.revision,t.action,t.state,t.base,t.total,t.line_through,t.operator_id,t.note,t.created_at
        from finance_bill_event t where true
        """);
    query.and("t.bill=?", id);
    return new Statement(bill, query.byId(cursor, limit));
  }

  @Override
  public Page lines(Actor actor, long id, Integer revision, String cursor, int limit) {
    var bill = new Fields(bill(actor, id));
    valid(limit >= 1 && limit <= 100 && (revision == null || revision >= 0), "版本或分页范围无效");
    var snapshot = db.one("select line_through from finance_bill_event where bill=? and revision=?",
        id, revision == null ? bill.i("revision") : revision);
    check(snapshot.get("line_through") != null, "旧账单没有明细快照，请按教练和月份查询");
    var query = new Query(LINE);
    query.and("t.coach=? and t.period=? and t.id<=?", bill.id("coach"), bill.s("period"),
        Long.parseLong(snapshot.s("line_through")));
    return query.byId(cursor, limit);
  }

  @Override
  public Overview overview(Actor actor) {
    finance(actor);
    return new Overview(reports.totals(), reports.liability());
  }

  @Override
  public Summary summary(Actor actor) {
    finance(actor);
    return reports.summary();
  }

  @Override
  public Map<String,Object> snapshot(Actor actor) {
    actor.require("ADMIN", "FINANCE", "COACH");
    var data = new LinkedHashMap<String,Object>();
    boolean payroll = actor.can("payrollRead");
    boolean finance = !actor.is("COACH") && actor.can("financeRead");
    if (payroll) {
      data.put("bills", legacy(actor, BILLS, 300));
      if (!actor.is("COACH")) data.put("rates", legacy(actor, RATES, 100));
    }
    if (payroll && finance) data.put("lines", db.rows(LINE + " order by t.id desc limit 500"));
    else if (payroll || finance) data.put("lines", legacy(actor, payroll ? EARNINGS : EXPENSES, 500));
    if (finance) {
      // The legacy client already receives the gap lists. Avoid scanning both ledgers twice.
      data.put("totals", reports.totals());
      data.put("liability", reports.liability());
      data.put("cash", legacy(actor, CASH, 500));
      data.put("months", legacy(actor, MONTHS, 36));
      data.put("earned", legacy(actor, EARNED, 200));
      data.put("reconciliation", db.rows(Reports.ORDER_GAP));
      data.put("channels", db.rows(CHANNELS_SQL
          + " order by (t.state in ('CAPTURED','EXCEPTION')) desc,t.id desc limit 300"));
      data.put("receipts", legacy(actor, RECEIPTS, 200));
      data.put("differences", legacy(actor, DIFFERENCES, 200));
    }
    return data;
  }

  private List<Map<String, Object>> legacy(Actor actor, View view, int size) {
    return page(actor, view, new Filter(null, size, null, null, null, null)).items();
  }

  @Override
  public List<Map<String,Object>> export(Actor actor, boolean payroll, long before) {
    actor.require("ADMIN", "FINANCE");
    actor.demand(payroll ? "payrollExport" : "cashExport");
    valid(before > 0, "游标无效");
    String sql = payroll
        ? "select id,coach,period,base,total,state from finance_bill"
        : "select id,reference_id,channel,amount,created_at from trade_cash";
    return db.rows(sql + " where id<? order by id desc limit 5001", before);
  }

  private static long cursor(String value) {
    valid(value.matches("[1-9][0-9]{0,18}"), "游标无效");
    try {
      return Long.parseLong(value);
    } catch (NumberFormatException e) {
      throw new Fault(400, "游标无效");
    }
  }

  private final class Query {
    private final StringBuilder sql;
    private final List<Object> params = new ArrayList<>();

    Query(String sql) {
      this.sql = new StringBuilder(sql);
    }

    void and(String condition, Object... values) {
      sql.append(" and ").append(condition);
      Collections.addAll(params, values);
    }

    Page byId(String before, int limit) {
      if (before != null) and("t.id<?", cursor(before));
      return fetch(limit, "t.id desc", row -> row.s("id"));
    }

    Page fetch(int limit, String order, java.util.function.Function<Fields,String> next) {
      sql.append(" order by ").append(order).append(" limit ?");
      params.add(limit + 1);
      var rows = db.projection(sql.toString(), params.toArray());
      if (rows.size() <= limit) return new Page(rows, null);
      rows.removeLast();
      return new Page(rows, next.apply(new Fields(rows.getLast())));
    }
  }
}
