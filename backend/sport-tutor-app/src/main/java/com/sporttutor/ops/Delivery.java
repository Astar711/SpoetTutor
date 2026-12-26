package com.sporttutor.ops;

import com.rabbitmq.client.Channel;
import io.micrometer.core.instrument.MeterRegistry;
import com.sporttutor.core.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.amqp.autoconfigure.SimpleRabbitListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class Delivery {
  private final Store db;
  private final RabbitTemplate mq;

  private final MeterRegistry registry;

  public Delivery(Store db, RabbitTemplate mq, PlatformTransactionManager manager, MeterRegistry registry) {
    this.registry = registry;
    this.tx = new TransactionTemplate(manager);
    tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    this.db = db;
    this.mq = mq;
  }

  @Bean
  Queue notifications() {
    return QueueBuilder.durable("sport.notice")
        .deadLetterExchange("")
        .deadLetterRoutingKey("sport.failed")
        .build();
  }

  @Bean
  Queue failed() {
    return new Queue("sport.failed", true);
  }

  // Bound in-flight work without increasing the database pool or changing the wire format.
  private static final int BATCH = 64;
  private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(Delivery.class);
  private final TransactionTemplate tx;

  @Bean
  static SimpleRabbitListenerContainerFactory noticeContainer(
      SimpleRabbitListenerContainerFactoryConfigurer defaults, ConnectionFactory connection) {
    var factory = new SimpleRabbitListenerContainerFactory();
    defaults.configure(factory, connection);
    factory.setBatchListener(true);
    factory.setConsumerBatchEnabled(true);
    factory.setBatchSize(BATCH);
    factory.setPrefetchCount(BATCH);
    factory.setReceiveTimeout(100L);
    factory.setBatchReceiveTimeout(100L);
    factory.setAcknowledgeMode(AcknowledgeMode.MANUAL);
    return factory;
  }

  @Scheduled(fixedDelay = 10000)
  public void recoverMissingInbox() {
    int reopened = db.run(
        """
update ops_event e left join ops_notice n on n.id=e.id
 set e.sent=0,e.revision=e.revision+1,e.last_error='NO_INBOX' where e.sent=1 and e.delivered_at is null and e.retry_at<=now() and n.id is null
""");
    count("reopened", reopened);
  }

  private static String marks(int size) {
    return String.join(",", Collections.nCopies(size, "?"));
  }

  // Lock only the rows this publisher will claim. Release the connection before broker I/O.
  private List<Long> claim(String lease) {
    return tx.execute(
        status -> {
          var ids =
              db
                  .rows(
                      "select id from ops_event where sent=0 and retry_at<=now() and attempts<6"
                          + " order by retry_at,id limit ? for update skip locked",
                      BATCH)
                  .stream()
                  .map(row -> new Fields(row).id())
                  .toList();
          if (!ids.isEmpty()) {
            List<Object> args = new ArrayList<>();
            args.add(lease);
            args.addAll(ids);
            db.run(
                "update ops_event set retry_at=now()+interval 30 second,lease=? where id in ("
                    + marks(ids.size())
                    + ")",
                args.toArray());
          }
          return ids;
        });
  }

  @Scheduled(fixedDelay = 300)
  public void publish() {
    String lease = UUID.randomUUID().toString();
    var ids = claim(lease);
    if (ids.isEmpty()) return;
    Map<Long, CorrelationData> receipts = new LinkedHashMap<>();
    String error = null;
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
    for (long id : ids) {
      var receipt = new CorrelationData();
      try {
        mq.convertAndSend("", "sport.notice", Long.toString(id), receipt);
        receipts.put(id, receipt);
      } catch (Exception ex) {
        error = ex.getClass().getSimpleName();
        break;
      }
    }
    List<Long> confirmed = new ArrayList<>();
    for (var entry : receipts.entrySet()) {
      var receipt = entry.getValue();
      try {
        var ack =
            receipt
                .getFuture()
                .get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        if (ack.ack() && receipt.getReturned() == null) confirmed.add(entry.getKey());
        else error = "UNROUTED_OR_NACK";
      } catch (InterruptedException ex) {
        Thread.currentThread().interrupt();
        error = "INTERRUPTED";
        break;
      } catch (Exception ex) {
        error = ex.getClass().getSimpleName();
      }
    }
    // An expired worker can never overwrite the new owner's lease.
    int updated = 0;
    if (!confirmed.isEmpty()) {
      List<Object> args = new ArrayList<>();
      args.add(lease);
      args.addAll(confirmed);
      updated = db.run(
          "update ops_event set revision=revision+1,sent=1,attempts=attempts+1,lease=null,retry_at=now()+interval 3"
              + " minute,last_error=null where lease=? and id in ("
              + marks(confirmed.size())
              + ")",
          args.toArray());
    }
    count("confirmed", updated);
    if (confirmed.size() != ids.size()) {
      List<Object> args = new ArrayList<>();
      args.add(error);
      args.add(lease);
      args.addAll(ids);
      int failed = db.run(
          "update ops_event set revision=revision+1,retry_at=timestampadd(second,least(300,5 <<"
              + " attempts),now()),attempts=attempts+1,lease=null,last_error=? where lease=? and id"
              + " in ("
              + marks(ids.size())
              + ")",
          args.toArray());
      count("retry", failed);
      updated += failed;
      if (failed > 0) log.warn("Outbox retry count={} reason={}", failed, error);
    }
    count("stale", ids.size() - updated);
  }

  private void count(String outcome, int rows) {
    if (rows > 0) registry.counter("sport.delivery.events", "outcome", outcome).increment(rows);
  }

  @RabbitListener(queues = "sport.notice", containerFactory = "noticeContainer")
  public void receive(List<Message> messages, Channel channel) throws java.io.IOException {
    Set<Long> ids = new TreeSet<>();
    List<Long> tags = new ArrayList<>();
    for (Message message : messages) {
      long tag = message.getMessageProperties().getDeliveryTag();
      try {
        long id =
            Long.parseLong(new String(message.getBody(), java.nio.charset.StandardCharsets.UTF_8));
        if (id <= 0) throw new NumberFormatException();
        ids.add(id);
        tags.add(tag);
      } catch (NumberFormatException ex) {
        channel.basicReject(tag, false);
      }
    }
    if (ids.isEmpty()) return;
    try {
      tx.executeWithoutResult(
          status -> {
            // Lock the event before inserting the inbox row, as account erasure uses this order
            // too.
            String clause = " where id in (" + marks(ids.size()) + ")";
            Object[] args = ids.toArray();
            db.run("update ops_event set delivered_at=coalesce(delivered_at,now())" + clause, args);
            db.run(
                "insert into ops_notice(id,recipient,body) select id,recipient,body from ops_event"
                    + clause
                    + " and redacted_at is null on duplicate key update body=ops_notice.body",
                args);
          });
    } catch (RuntimeException ex) {
      // No inbox was committed. The scheduled check reopens the outbox after its grace period.
      log.warn(
          "Inbox transaction failed count={} reason={}", ids.size(), ex.getClass().getSimpleName());
      count("inbox_failure", ids.size());
      for (long tag : tags) channel.basicNack(tag, false, false);
      return;
    }
    count("inbox_commit", ids.size());
    for (long tag : tags) channel.basicAck(tag, false);
  }
}
