package com.sporttutor.ops;

import static org.junit.jupiter.api.Assertions.*;

import com.sporttutor.core.*;
import com.sporttutor.trade.internal.passbook.domain.VenueAllowance;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;

class ControlTest {
  @Test
  void fieldAndIdAreBoundToCiphertext() {
    var crypto = new Privacy(null, "87".repeat(32));
    String sealed = crypto.seal("contact", 8, "测试 123");
    assertNotEquals(sealed, crypto.seal("contact", 8, "测试 123"));
    assertEquals("测试 123", crypto.open("contact", 8, sealed));
    assertThrows(IllegalStateException.class, () -> crypto.open("contact", 9, sealed));
    assertThrows(IllegalStateException.class, () -> crypto.open("caution", 8, sealed));
  }

  @Test
  void protectedMediaRoundTrip() {
    var crypto = new Privacy(null, "43".repeat(32));
    byte[] plain = {1, 2, 3, 4}, value = crypto.photo(true, 9, plain);
    assertArrayEquals(plain, crypto.photo(false, 9, value));
    value[value.length - 1] ^= 1;
    assertThrows(IllegalStateException.class, () -> crypto.photo(false, 9, value));
  }

  @Test
  void dualReadSingleWriteAndRetirement() {
    String prior = "27".repeat(32), next = "71".repeat(32);
    var old = new Privacy(null, prior);
    var dual = new Privacy(null, next, 2, prior);
    var current = new Privacy(null, next, 2, "");
    var text = old.seal("place", 7, "训练场");
    assertEquals("训练场", dual.open("place", 7, text));
    var changed = dual.seal("place", 7, dual.open("place", 7, text));
    assertEquals("训练场", current.open("place", 7, changed));
    assertThrows(IllegalStateException.class, () -> current.open("place", 7, text));
    assertThrows(IllegalStateException.class, () -> old.open("place", 7, changed));
    byte[] image = {1, 2, 3};
    assertArrayEquals(image, dual.photo(false, 9, old.photo(true, 9, image)));
    assertArrayEquals(image, current.photo(false, 9, dual.photo(true, 9, image)));
  }

  @Test
  void invalidKeyRingFailsClosed() {
    String key = "75".repeat(32), previous = "77".repeat(32);
    assertThrows(IllegalArgumentException.class, () -> new Privacy(null, key, 0, ""));
    assertThrows(IllegalArgumentException.class, () -> new Privacy(null, key, 128, ""));
    assertThrows(IllegalArgumentException.class, () -> new Privacy(null, key, 2, key));
    assertThrows(IllegalArgumentException.class, () -> new Privacy(null, key, 1, previous));
    assertThrows(IllegalStateException.class, () -> new Privacy(null, key, 2, "bad"));
  }

  @Test
  void boundedCapabilities() {
    for (String kind : List.of("CAMPUS", "ADMIN", "COACH", "FINANCE")) {
      var actor = new Actor(1, kind, 2L, Set.copyOf(com.sporttutor.member.api.StaffRights.catalog(kind).keySet()));
      assertFalse(actor.root());
      for (String op :
          List.of("account", "authorize", "unknown", "policy", "accountState", "threshold"))
        assertThrows(Fault.class, () -> actor.demand(op));
    }
  }

  @Test
  void venueAllowanceHasNoCashValue() {
    var terms = new VenueAllowance("1,10", "A,B", false, BigDecimal.valueOf(50));
    assertEquals(BigDecimal.ZERO, terms.fee("10", "B", BigDecimal.TEN));
    assertThrows(Fault.class, () -> terms.fee("2", "B", BigDecimal.TEN));
    assertThrows(Fault.class, () -> terms.fee("1", "C", BigDecimal.TEN));
    assertEquals(BigDecimal.TEN, terms.fee("1", "B", BigDecimal.valueOf(60)));
  }
}
