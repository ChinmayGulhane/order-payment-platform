package com.example.shop.messaging;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Saves a message in the caller's transaction. {@link OutboxPublisher} sends it after the commit. */
public class Outbox {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    Outbox(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** MANDATORY: without the caller's transaction, the data and the message could diverge. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void add(String topic, UUID key, Object message) {
        jdbc.sql("INSERT INTO outbox_events (topic, message_key, type, payload) VALUES (?, ?, ?, ?)")
                .params(topic, key.toString(), message.getClass().getSimpleName(), json.writeValueAsString(message))
                .update();
    }
}
