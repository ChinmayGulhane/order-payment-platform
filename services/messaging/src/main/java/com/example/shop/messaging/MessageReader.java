package com.example.shop.messaging;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import tools.jackson.databind.json.JsonMapper;

/** Reads our headers and JSON. Malformed input fails with an exception that is never retried. */
public class MessageReader {

    public static final String ID_HEADER = "event-id";
    public static final String TYPE_HEADER = "event-type";

    private final JsonMapper json;

    MessageReader(JsonMapper json) {
        this.json = json;
    }

    public UUID id(ConsumerRecord<String, String> record) {
        return UUID.fromString(header(record, ID_HEADER));
    }

    public String type(ConsumerRecord<String, String> record) {
        return header(record, TYPE_HEADER);
    }

    public <T> T read(ConsumerRecord<String, String> record, Class<T> type) {
        return json.readValue(record.value(), type);
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        var header = record.headers().lastHeader(name);
        if (header == null) throw new IllegalArgumentException("Missing header " + name);
        return new String(header.value(), StandardCharsets.UTF_8);
    }
}
