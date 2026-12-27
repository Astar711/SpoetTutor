package com.sporttutor.order;

import com.sportpay.wire.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChannelTest {
  @Test
  void singleProbeAndStaleSuccessCannotBypassCooldown() {
    var now = new AtomicLong();
    var breaker = new ChannelBreaker(now::get);
    long old = breaker.acquire();
    for (int i=0;i<3;i++) breaker.finish(breaker.acquire(),false);
    breaker.finish(old,true);
    assertEquals(-1,breaker.acquire());
    now.addAndGet(5_000_000_000L);
    var probe = breaker.acquire();
    assertTrue(probe>=0);
    assertEquals(-1,breaker.acquire());
    breaker.finish(probe,true);
    assertTrue(breaker.acquire()>=0);
  }

  @Test
  void skippedClaimNeitherClearsFailuresNorClosesHalfOpenCircuit() {
    var now = new AtomicLong();
    var breaker = new ChannelBreaker(now::get);
    for (int i=0;i<2;i++) breaker.finish(breaker.acquire(),false);
    breaker.releaseUnused(breaker.acquire());
    breaker.finish(breaker.acquire(),false);
    assertEquals(-1,breaker.acquire());
    now.addAndGet(5_000_000_000L);
    breaker.releaseUnused(breaker.acquire());
    var probe = breaker.acquire();
    assertTrue(probe>=0);
    assertEquals(-1,breaker.acquire());
    breaker.finish(probe,false);
    assertEquals(-1,breaker.acquire());
  }

  @Test
  void canonicalTransferAndSignedContext() {
    try (var wire = new ChannelWire("http://127.0.0.1:19091","1a".repeat(32))) {
      var line = new Transfer("PAY-1",1,123).line();
      var sign = wire.sign("/channel/find",line);
      assertNotNull(wire.verify("/channel/find",line,sign));
      assertThrows(SecurityException.class,() -> wire.verify("/channel/submit",line,sign));
      assertThrows(SecurityException.class,() -> wire.verify("/channel/find",line+"0",sign));
      assertThrows(SecurityException.class,() -> wire.verify("/channel/find",line,null));
      assertThrows(IllegalArgumentException.class,() -> Transfer.parse("PAY-1,01,123"));
      assertThrows(IllegalArgumentException.class,() -> Transfer.parse("PAY-1,2,123"));
      assertThrows(IllegalArgumentException.class,() -> Transfer.parse("REV-1,1,-1"));
    }
  }
}
