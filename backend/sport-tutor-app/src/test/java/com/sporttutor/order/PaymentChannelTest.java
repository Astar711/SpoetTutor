package com.sporttutor.order;

import static org.junit.jupiter.api.Assertions.*;
import com.sporttutor.trade.internal.payment.PaymentChannel;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PaymentChannelTest {
  private static Map<String, Object> row(String order, String task, String latest, String open) {
    var result = new HashMap<String, Object>();
    result.put("state", order);
    result.put("pay_task", task);
    result.put("last_receipt", latest);
    result.put("open_receipt", open);
    return result;
  }

  @Test
  void laterAttemptCannotMaskAnUnresolvedDebit() {
    for (String state : List.of("CAPTURED", "EXCEPTION")) {
      var data = row("PENDING", null, "FAIL", state);
      PaymentChannel.projectLegacy(data);
      assertEquals("FAIL", data.get("channel_state"));
      assertEquals(state, data.get("channelState"));
      assertEquals(true, data.get("paymentBlocked"));
      assertEquals(state.equals("EXCEPTION") ? "PAYMENT_REVIEW" : "PAYMENT_CONFIRMING",
          data.get("blockReason"));
      assertFalse(data.containsKey("pay_task") || data.containsKey("open_receipt")
          || data.containsKey("last_receipt"));
    }
  }

  @Test
  void outstandingRemotePaymentTakesPriorityOverLocalAttempts() {
    for (String state : List.of("NEW", "CHECK", "REVIEW")) {
      var channel = PaymentChannel.from(row("PENDING", state, "FAIL", null));
      assertEquals(state.equals("REVIEW") ? "EXCEPTION" : "REMOTE_WAIT", channel.channelState());
      assertEquals(channel.channelState(), channel.legacyState());
      assertTrue(channel.paymentBlocked());
      assertFalse(channel.channelMessage().contains("金额差异"));
    }
  }

  @Test
  void reservedPaymentKeyBlocksAnUnexpectedPendingOrderOnly() {
    for (String task : List.of("DONE", "CANCELLED", "UNKNOWN")) {
      var pending = PaymentChannel.from(row("PENDING", task, null, null));
      assertNull(pending.legacyState());
      assertEquals("PAYMENT_REVIEW", pending.blockReason());
      assertTrue(pending.paymentBlocked());
      var paid = PaymentChannel.from(row("PAID", task, "POSTED", null));
      assertEquals("POSTED", paid.channelState());
      assertFalse(paid.paymentBlocked());
      assertNull(paid.blockReason());
    }
  }
}
