package com.example.shop.messaging;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Moves outbox rows to Kafka. A crash after sending but before the delete commits sends a row again:
 * delivery is at least once, and {@link Inbox} removes the duplicates.
 */
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private static final int BATCH = 100;
    /** Any constant works; it only has to be the same in every instance of a service. */
    private static final long LOCK_ID = 7_201_001;

    private final JdbcClient jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final KafkaAdmin admin;
    private final TransactionTemplate transaction;
    private boolean topicsReady;

    OutboxPublisher(JdbcClient jdbc, KafkaTemplate<String, String> kafka, KafkaAdmin admin,
                    TransactionTemplate transaction) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.admin = admin;
        this.transaction = transaction;
    }

    private record Row(long seq, UUID eventId, String topic, String key, String type, String payload) {
    }

    @Scheduled(initialDelayString = "${shop.outbox.delay:PT0.5S}", fixedDelayString = "${shop.outbox.delay:PT0.5S}")
    void run() {
        try {
            // Not done at startup, so a service can start and accept work while Kafka is down.
            if (!topicsReady) topicsReady = admin.initialize();
            if (!topicsReady) return;
            while (transaction.execute(status -> publishBatch()) == BATCH) {
                // Keep going while full batches are waiting.
            }
        } catch (RuntimeException e) {
            log.warn("Outbox not published, will retry: {}", e.toString());
        }
    }

    private int publishBatch() {
        // One publisher at a time across instances keeps the order. The lock ends with the transaction.
        boolean leader = jdbc.sql("SELECT pg_try_advisory_xact_lock(?)").param(LOCK_ID).query(Boolean.class).single();
        if (!leader) return 0;

        List<Row> rows = jdbc.sql("""
                        SELECT seq, event_id, topic, message_key AS key, type, payload
                        FROM outbox_events ORDER BY seq LIMIT ?""")
                .param(BATCH).query(Row.class).list();
        if (rows.isEmpty()) return 0;

        var sends = rows.stream().map(row -> kafka.send(toRecord(row))).toArray(CompletableFuture[]::new);
        kafka.flush();
        CompletableFuture.allOf(sends).join(); // Any failure rolls back, so the whole batch is sent again.

        jdbc.sql("DELETE FROM outbox_events WHERE seq IN (:seqs)")
                .param("seqs", rows.stream().map(Row::seq).toList())
                .update();
        return rows.size();
    }

    private static ProducerRecord<String, String> toRecord(Row row) {
        var record = new ProducerRecord<>(row.topic(), row.key(), row.payload());
        record.headers()
                .add(MessageReader.ID_HEADER, row.eventId().toString().getBytes(StandardCharsets.UTF_8))
                .add(MessageReader.TYPE_HEADER, row.type().getBytes(StandardCharsets.UTF_8));
        return record;
    }
}
