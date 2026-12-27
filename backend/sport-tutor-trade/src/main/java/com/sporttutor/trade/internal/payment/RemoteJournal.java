package com.sporttutor.trade.internal.payment;

import static com.sporttutor.core.Fault.*;
import com.sportpay.wire.Transfer;
import com.sporttutor.core.*;
import com.sporttutor.trade.api.RemoteSettlement;
import com.sporttutor.trade.internal.order.OrderLifecycle;
import com.sporttutor.trade.internal.refund.RefundService;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
@Transactional(isolation=Isolation.READ_COMMITTED, timeout=5)
public class RemoteJournal implements RemoteSettlement {
  private final Store db;
  private final OrderLifecycle orders;
  private final PaymentService payments;
  private final RefundService refunds;
  private final ChannelTasks tasks;

  public RemoteJournal(Store db, OrderLifecycle orders, PaymentService payments, RefundService refunds,
                       ChannelTasks tasks) {
    this.db = db;
    this.orders = orders;
    this.payments = payments;
    this.refunds = refunds;
    this.tasks = tasks;
  }

  public List<String> due() {
    return db.rows("""
        select reference_id from trade_channel_task where state in ('NEW','CHECK') and due<=now(3)
        order by due,reference_id limit 4
        """).stream().map(row -> row.get("reference_id").toString()).toList();
  }

  private boolean payable(Fields o) {
    return o.s("state").equals("PENDING") && o.time("expires").isAfter(LocalDateTime.now());
  }

  private Fields task(String ref) {
    return db.one("select * from trade_channel_task where reference_id=? for update", ref);
  }

  public Optional<Claim> claim(String ref) {
    long order = db.one("select order_id from trade_channel_task where reference_id=?", ref).id("order_id");
    var o = orders.lock(order);
    var row = task(ref);
    if (!Set.of("NEW","CHECK").contains(row.s("state"))) return Optional.empty();
    var t = new Transfer(ref, order, row.id("cents"));
    boolean canSend = !row.yes("query_only") && (!t.debit() || payable(o));
    if (!canSend && row.s("state").equals("NEW")) {
      db.run("update trade_channel_task set state='CANCELLED' where reference_id=?", ref);
      return Optional.empty();
    }
    var token = UUID.randomUUID().toString();
    // Persist uncertainty before leaving the transaction. Even a crashed last attempt has a review path.
    int n = db.run("""
        update trade_channel_task set state=if(attempts>=6,'REVIEW','CHECK'),lease=?,
          due=now(3)+interval 15 second,attempts=attempts+1 where reference_id=? and due<=now(3)
        """, token, ref);
    return n == 1 && row.i("attempts") < 6 ? Optional.of(new Claim(t,token,canSend)) : Optional.empty();
  }

  public void defer(Claim c, boolean conflict) {
    db.run("""
        update trade_channel_task set state=if(? or query_only or attempts>=6,'REVIEW','CHECK'),
          due=timestampadd(second,least(60,1 << attempts),now(3)),lease=null
        where reference_id=? and lease=? and state='CHECK'
        """, conflict,c.transfer().reference(),c.lease());
  }

  public void received(Transfer t, String nonce) {
    if (nonce != null && db.run("insert ignore into trade_channel_nonce(nonce) values(?)",nonce)!=1)
      throw new SecurityException("Replay");
    var o = orders.lock(t.order());
    var row = task(t.reference());
    check(row.id("order_id")==o.id() && row.id("cents")==t.cents(), "回执与支付意图不一致");
    if (row.s("state").equals("DONE")) return;
    check(Set.of("CHECK","REVIEW").contains(row.s("state")), "未发起该笔渠道操作");
    var amount = BigDecimal.valueOf(t.cents(),2);
    if (t.debit()) {
      check(o.dec("total").compareTo(amount)==0, "渠道金额不符");
      if (payable(o)) payments.paid(o,"REMOTE");
      else tasks.enqueue("REV-"+o.id(),o.id(),amount);
    } else if (t.reference().startsWith("REF-")) {
      refunds.confirmed(Long.parseLong(t.reference().substring(4)),o.id(),amount);
    } else {
      db.notifyUser(o.id("buyer"),"独立模拟渠道已冲回逾期扣款，未增加权益");
    }
    db.run("update trade_channel_task set state='DONE',lease=null,source=? where reference_id=?",
        nonce == null ? "QUERY" : "CALLBACK",t.reference());
  }

  public void clean() {
    db.run("delete from trade_channel_nonce where created_at<now()-interval 5 minute limit 500");
  }

  public List<Map<String,Object>> review(Actor actor) {
    allow(actor.root());
    return db.rows("""
        select reference_id,order_id,cents,attempts,updated_at from trade_channel_task
        where state='REVIEW' order by updated_at,reference_id limit 100
        """);
  }

  public void retry(Actor actor, String reference, String reason) {
    allow(actor.root());
    valid(reason!=null && !reason.isBlank() && reason.length()<=160,"请填写核查原因");
    var task = task(reference);
    check(task.s("state").equals("REVIEW"),"无需重查");
    db.run("update trade_channel_task set state='CHECK',query_only=true,attempts=0,lease=null,due=now(3) where reference_id=?",
        reference);
    db.run("insert into trade_channel_review(reference_id,actor_id,reason) values(?,?,?)",
        reference,actor.uid(),reason);
  }

  @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ,timeout=5)
  public List<String> compare(Actor actor,List<Transfer> entries) {
    allow(actor.root());
    var remote = new HashMap<String,Transfer>();
    for (var item : entries)
      check(remote.put(item.reference(),item)==null,"重复渠道流水");
    // A reversed late debit has no business cash. Match its two channel legs separately.
    var local = db.rows("""
        select reference_id,order_id,round(abs(amount)*100) cents,amount<0 negative
          from trade_cash where channel='REMOTE' and amount<>0
        union all
        select t.reference_id,t.order_id,t.cents,t.reference_id like 'REV-%'
          from trade_channel_task t join trade_channel_task rev on rev.reference_id=concat('REV-',t.order_id)
          where t.state='DONE' and (t.reference_id like 'PAY-%' or t.reference_id like 'REV-%')
        limit 1001
        """);
    check(local.size()<=1000,"本地账单超出模拟窗口");
    var gaps = new TreeSet<String>();
    for (var record : local) {
      var row = new Fields(record);
      var ref = row.s("reference_id");
      var item = remote.remove(ref);
      if (item==null || item.order()!=row.id("order_id") ||
          item.cents()!=row.dec("cents").longValueExact() || item.debit()==row.yes("negative")) gaps.add(ref);
    }
    gaps.addAll(remote.keySet());
    return List.copyOf(gaps);
  }
}
