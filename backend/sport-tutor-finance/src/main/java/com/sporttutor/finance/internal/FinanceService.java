package com.sporttutor.finance.internal;

import com.sporttutor.core.*;
import com.sporttutor.finance.api.FinanceCommands;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class FinanceService implements FinanceCommands {
  private final Expenses expenses;
  private final Payroll payroll;

  public FinanceService(Expenses expenses, Payroll payroll) {
    this.expenses = expenses;
    this.payroll = payroll;
  }

  @Override
  public long apply(Actor actor, String operation, Fields input) {
    actor.demand(operation);
    return switch (operation) {
      case "bill" -> payroll.issue(actor, input);
      case "adjust" -> payroll.adjust(actor, input);
      case "confirmBill" -> payroll.process(actor, input, false);
      case "payBill" -> payroll.process(actor, input, true);
      case "expense" -> expenses.add(actor, input);
      case "reverseExpense" -> expenses.reverse(actor, input);
      default -> throw new Fault(400, "未知财务操作");
    };
  }
}
