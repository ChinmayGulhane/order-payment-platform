package com.example.shop.messaging;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Remembers handled messages, because Kafka and the outbox may both deliver one more than once. */
public class Inbox {

    private final JdbcClient jdbc;

    Inbox(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Commits or rolls back with the handler's own changes, so a failed message can be retried. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean isNew(UUID eventId) {
        return jdbc.sql("INSERT INTO processed_messages (event_id) VALUES (?) ON CONFLICT DO NOTHING")
                .param(eventId)
                .update() == 1;
    }

    /** Must stay longer than Kafka keeps messages (7 days by default), or an old replay would look new. */
    @Scheduled(initialDelayString = "PT1H", fixedDelayString = "PT24H")
    @Transactional
    public void forgetOldMessages() {
        jdbc.sql("DELETE FROM processed_messages WHERE processed_at < now() - interval '30 days'").update();
    }
}
