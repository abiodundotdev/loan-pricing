package io.github.abiodundotdev.pricing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.Instant;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;

/**
 * Publishes quotes to Kafka so pricing decisions are recorded (for audit, and for consumer-protection reviews that
 * compare what was advertised with what was charged). Idempotent producer, acks=all, keyed by offer name.
 */
public final class QuotePublisher implements AutoCloseable {
    private final Producer<String, String> producer;
    private final String topic;
    private final ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule()).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    public QuotePublisher(Producer<String, String> producer, String topic) {
        this.producer = producer;
        this.topic = topic;
    }

    public static QuotePublisher connect(String bootstrap, String topic) {
        var p = new Properties();
        p.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap);
        p.put(ProducerConfig.ACKS_CONFIG, "all");
        p.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        p.put(ProducerConfig.CLIENT_ID_CONFIG, "loan-pricing-cli");
        p.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 15_000);
        p.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 10_000);
        return new QuotePublisher(new KafkaProducer<>(p, new StringSerializer(), new StringSerializer()), topic);
    }

    public int publish(List<Pricing.Quote> quotes) throws Exception {
        for (var q : quotes) {
            var event = java.util.Map.of("eventId", UUID.randomUUID().toString(), "type", "QuoteCalculated", "calculatedAt", Instant.now(), "quote", q);
            producer.send(new ProducerRecord<>(topic, q.name(), json.writeValueAsString(event))).get(15, TimeUnit.SECONDS);
        }
        producer.flush();
        return quotes.size();
    }

    @Override
    public void close() { producer.close(); }
}
