package com.sporttutor.ops;

import com.sporttutor.core.*;
import com.sporttutor.finance.api.FinanceQueries;
import com.sporttutor.member.Accounts;
import jakarta.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/export")
public class CashExport {
  private final Store db;
  private final Accounts accounts;
  private final FinanceQueries finance;
  private final ExecutorService pool =
      new ThreadPoolExecutor(
          1,
          2,
          20,
          TimeUnit.SECONDS,
          new ArrayBlockingQueue<>(4),
          new ThreadPoolExecutor.AbortPolicy());

  public CashExport(Store db, Accounts accounts, FinanceQueries finance) {
    this.finance = finance;
    this.db = db;
    this.accounts = accounts;
  }

  @PreDestroy
  void close() {
    pool.shutdownNow();
  }

  private record Report(String title, String columns, String sql) {}

  @GetMapping
  public CompletableFuture<ResponseEntity<byte[]>> cash(
      @AuthenticationPrincipal Actor actor,
      @RequestParam(defaultValue = "cash") String type,
      @RequestParam(required = false) Long before) {
    actor.demand(type + "Export");
    // Only fixed projections of numeric values, timestamps and internal codes enter CSV.
    if (type.equals("schedule")) actor.require("ADMIN", "CAMPUS");
    else actor.require("ADMIN", "FINANCE");
    if (actor.is("CAMPUS")) Fault.allow(actor.campus() != null);
    Report report =
        switch (type) {
          case "cash" ->
              new Report(
                  "流水,交易号,渠道,金额,登记时间", "id,reference_id,channel,amount,created_at", null);
          case "payroll" ->
              new Report("账单,教练编号,月份,底薪,合计,状态", "id,coach,period,base,total,state", null);
          case "orders" ->
              new Report(
                  "编号,订单号,产品编号,实付应付,已退,状态,创建时间",
                  "id,code,product,total,refunded,state,created_at",
                  "trade_order");
          case "schedule" ->
              new Report(
                  "课次,校区编号,教练编号,产品编号,开始,结束,容量,状态",
                  "id,campus,coach,product,starts,ends,capacity,status",
                  "booking_slot");
          default -> throw new Fault(400, "未知报表");
        };
    Fault.valid(before == null || before > 0, "游标无效");
    accounts.limit("export:" + actor.uid(), 3);
    try {
      return CompletableFuture.supplyAsync(
          () -> {
            String scope = actor.is("CAMPUS") ? " and campus=" + actor.campus() : "";
            var rows = report.sql() == null
                ? finance.export(actor, type.equals("payroll"), before == null ? Long.MAX_VALUE : before)
                : db.rows(
                    "select "
                        + report.columns()
                        + " from "
                        + report.sql()
                        + " where id<?"
                        + scope
                        + " order by id desc limit 5001",
                    before == null ? Long.MAX_VALUE : before);
            var response = ResponseEntity.ok();
            if (rows.size() > 5000) {
              rows = rows.subList(0, 5000);
              response.header("X-Next-Before", rows.getLast().get("id").toString());
            }
            var csv = new StringBuilder("\uFEFF" + report.title() + "\r\n");
            for (var row : rows) {
              var join = new StringJoiner(",");
              for (String key : report.columns().split(","))
                join.add(Objects.toString(row.get(key), ""));
              csv.append(join).append("\r\n");
            }
            db.run(
                "insert into ops_audit(uid,kind,action,ref_id) values(?,?,?,?)",
                actor.uid(),
                actor.role(),
                type + "Export",
                rows.size());
            return response
                .header("Content-Disposition", "attachment; filename=sporttutor-" + type + ".csv")
                .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
                .cacheControl(CacheControl.noStore())
                .body(csv.toString().getBytes(StandardCharsets.UTF_8));
          },
          pool);
    } catch (RejectedExecutionException ex) {
      throw new Fault(429, "导出繁忙，请稍后再试");
    }
  }
}
