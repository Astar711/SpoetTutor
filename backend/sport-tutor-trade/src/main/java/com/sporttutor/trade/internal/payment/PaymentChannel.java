package com.sporttutor.trade.internal.payment;

import java.util.Map;

/** Read-side projection only. A write must recheck channel availability under the order lock. */
public record PaymentChannel(String legacyState, String channelState, boolean paymentBlocked,
                             String blockReason, String channelMessage) {
  static final String UNRESOLVED = "m.state in ('CAPTURED','EXCEPTION')";

  // One statement per order list. Only pending orders need a search past the latest receipt.
  public static final String COLUMNS = """
      (select t.state from trade_channel_task t
        where t.reference_id=concat('PAY-',o.id)) pay_task,
      (select m.state from trade_mock_channel m
        where m.order_id=o.id order by m.id desc limit 1) last_receipt,
      case when o.state='PENDING' then
        (select m.state from trade_mock_channel m
          where m.order_id=o.id and
      """ + UNRESOLVED + " order by m.id desc limit 1) end open_receipt";

  public static PaymentChannel from(Map<String, ?> row) {
    String task = (String) row.get("pay_task");
    String latest = (String) row.get("last_receipt");
    String open = (String) row.get("open_receipt");
    String active = switch (task) {
      case "NEW", "CHECK" -> "REMOTE_WAIT";
      case "REVIEW" -> "EXCEPTION";
      case null, default -> null;
    };
    String legacy = active == null ? latest : active;
    if (!"PENDING".equals(row.get("state")) || (task == null && open == null)) {
      return new PaymentChannel(legacy, legacy, false, null, null);
    }
    // Any PAY reference reserves the unique payment key, even an unexpected terminal task
    // on a still-pending order. Never invite a second payment in that case.
    if ("REMOTE_WAIT".equals(active)) {
      return confirming(legacy, "REMOTE_WAIT");
    }
    if (task == null && "CAPTURED".equals(open)) return confirming(legacy, "CAPTURED");
    return new PaymentChannel(legacy, "EXCEPTION", true, "PAYMENT_REVIEW", "支付结果待核查");
  }

  private static PaymentChannel confirming(String legacy, String state) {
    return new PaymentChannel(legacy, state, true, "PAYMENT_CONFIRMING", "支付结果确认中");
  }

  /** Replace internal SQL columns before exposing the flat, nullable dashboard contract. */
  public static void projectLegacy(Map<String, Object> row) {
    var channel = from(row);
    row.remove("pay_task");
    row.remove("last_receipt");
    row.remove("open_receipt");
    row.put("channel_state", channel.legacyState());
    row.put("channelState", channel.channelState());
    row.put("paymentBlocked", channel.paymentBlocked());
    row.put("blockReason", channel.blockReason());
    row.put("channelMessage", channel.channelMessage());
  }
}
