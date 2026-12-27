package com.sporttutor.trade.api;

import com.sportpay.wire.Transfer;
import com.sporttutor.core.Actor;
import java.util.*;

public interface RemoteSettlement {
  record Claim(Transfer transfer, String lease, boolean canSend) {}
  List<String> due();
  Optional<Claim> claim(String reference);
  void defer(Claim claim, boolean conflict);
  void received(Transfer transfer, String callbackNonce);
  void clean();
  List<Map<String,Object>> review(Actor actor);
  void retry(Actor actor, String reference, String reason);
  List<String> compare(Actor actor, List<Transfer> entries);
}
