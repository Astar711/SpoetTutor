import com.sporttutor.core.Fault;
import com.sporttutor.trade.internal.order.domain.OrderState;

/** Exercise the compiled guard, including self-loops and exits from terminal states. */
class OrderTransitions {
  public static void main(String[] args) {
    for (OrderState from : OrderState.values()) {
      for (OrderState to : OrderState.values()) {
        try {
          from.requireTransition(to);
          System.out.println(from + " " + to + " allow");
        } catch (Fault expected) {
          if (expected.status != 409) throw expected;
          System.out.println(from + " " + to + " deny");
        }
      }
    }
  }
}
