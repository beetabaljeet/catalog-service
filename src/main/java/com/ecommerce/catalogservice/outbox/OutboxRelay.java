package com.ecommerce.catalogservice.outbox;

import com.ecommerce.catalogservice.config.CorrelationIdFilter;
import com.ecommerce.catalogservice.config.AppProperties;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Polls the outbox and sends unsent events to Kafka, keyed by order id or catalog item id, then marks them sent.
 * If Kafka is down the transaction rolls back and the same events are sent on the next poll, so delivery is
 * at least once; consumers dedupe on eventId.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxRepository repository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final AppProperties properties;
    private final Clock clock;

    public OutboxRelay(OutboxRepository repository, KafkaTemplate<String, String> kafkaTemplate,
                       AppProperties properties, Clock clock) {
        this.repository = repository;
        this.kafkaTemplate = kafkaTemplate;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${app.outbox.poll-interval-ms:500}")
    @Transactional
    public int publishPending() {
        List<OutboxEvent> events = repository.lockUnpublished(properties.outbox().batchSize());
        for (OutboxEvent event : events) {
            ProducerRecord<String, String> record =
                    new ProducerRecord<>(event.getTopic(), event.getMessageKey(), event.getPayload());
            record.headers().add("eventType", event.getEventType().getBytes(StandardCharsets.UTF_8));
            if (event.getCorrelationId() != null) {
                record.headers().add(CorrelationIdFilter.HEADER, event.getCorrelationId().getBytes(StandardCharsets.UTF_8));
            }
            try {
                kafkaTemplate.send(record).get(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while sending outbox event " + event.getId(), e);
            } catch (Exception e) {
                throw new IllegalStateException("Could not send outbox event " + event.getId() + " to " + event.getTopic(), e);
            }
            event.markPublished(clock.instant());
        }
        if (!events.isEmpty()) {
            log.debug("Sent {} outbox events", events.size());
        }
        return events.size();
    }

    /** Sent events are kept for a while for troubleshooting, then deleted. */
    @Scheduled(cron = "${app.outbox.cleanup-cron:0 0 3 * * *}")
    @Transactional
    public int deleteOldPublished() {
        return repository.deletePublishedBefore(clock.instant().minus(properties.outbox().retention()));
    }
}
