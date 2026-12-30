package com.example.shop.testsupport;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.kafka.test.EmbeddedKafkaKraftBroker;

/**
 * A real Kafka broker inside the test JVM. It starts on demand, so tests can also show what happens without it.
 * The broker picks its own port, so a small relay gives clients an address that is known before it starts.
 */
public final class TestKafka {

    private final int port = freePort();
    private EmbeddedKafkaKraftBroker broker;
    private ServerSocket relay;

    public String address() {
        return "127.0.0.1:" + port;
    }

    public void start() {
        broker = new EmbeddedKafkaKraftBroker(1, 3);
        broker.afterPropertiesSet();
        String[] target = broker.getBrokersAsString().split(":");
        try {
            relay = new ServerSocket(port, 50, InetAddress.getLoopbackAddress());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Thread.ofVirtual().start(() -> relay(target[0], Integer.parseInt(target[1])));
    }

    private void relay(String host, int brokerPort) {
        while (!relay.isClosed()) {
            try {
                var client = relay.accept();
                var upstream = new Socket(host, brokerPort);
                Thread.ofVirtual().start(() -> copy(client, upstream));
                Thread.ofVirtual().start(() -> copy(upstream, client));
            } catch (IOException e) {
                // The relay was closed, or this connection failed and the client will retry.
            }
        }
    }

    private static void copy(Socket from, Socket to) {
        try (from; to) {
            from.getInputStream().transferTo(to.getOutputStream());
        } catch (IOException e) {
            // One side hung up, which ends the connection.
        }
    }

    public void stop() {
        if (broker == null) return;
        try {
            relay.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        broker.destroy();
    }

    public void send(String topic, UUID key, UUID eventId, String type, String json) {
        var settings = Map.<String, Object>of("bootstrap.servers", address());
        try (var producer = new KafkaProducer<>(settings, new StringSerializer(), new StringSerializer())) {
            var record = new ProducerRecord<>(topic, key.toString(), json);
            record.headers().add("event-id", eventId.toString().getBytes(StandardCharsets.UTF_8));
            record.headers().add("event-type", type.getBytes(StandardCharsets.UTF_8));
            producer.send(record);
        }
    }

    /** Reads the topic from the beginning for up to 20 seconds, until {@code count} messages have this key. */
    public List<ConsumerRecord<String, String>> read(String topic, UUID key, int count) {
        var settings = Map.<String, Object>of("bootstrap.servers", address(), "group.id", UUID.randomUUID().toString(),
                "auto.offset.reset", "earliest");
        var found = new ArrayList<ConsumerRecord<String, String>>();
        try (var consumer = new KafkaConsumer<>(settings, new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of(topic));
            long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
            while (found.size() < count && System.nanoTime() < deadline) {
                consumer.poll(Duration.ofMillis(200)).forEach(record -> {
                    if (key.toString().equals(record.key())) found.add(record);
                });
            }
        }
        return found;
    }

    public static String type(ConsumerRecord<String, String> record) {
        return new String(record.headers().lastHeader("event-type").value(), StandardCharsets.UTF_8);
    }

    private static int freePort() {
        try (var socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
