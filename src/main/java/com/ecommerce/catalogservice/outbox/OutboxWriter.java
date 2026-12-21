package com.ecommerce.catalogservice.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ecommerce.catalogservice.config.CorrelationIdFilter;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

/**
 * Adds an event to the outbox. Must run inside the caller's transaction, so the event is saved if and only if
 * the stock or item change is. Every event carries eventId, eventType and occurredAt, and consumers dedupe on eventId.
 */
@Component
public class OutboxWriter {

    private final OutboxRepository repository;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public OutboxWriter(OutboxRepository repository, ObjectMapper objectMapper, Clock clock) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public OutboxEvent add(String topic, String eventType, String key, Object payload) {
        UUID eventId = UUID.randomUUID();
        Instant now = clock.instant();
        ObjectNode envelope = objectMapper.createObjectNode();
        envelope.put("eventId", eventId.toString());
        envelope.put("eventType", eventType);
        envelope.put("occurredAt", now.toString());
        envelope.setAll((ObjectNode) objectMapper.valueToTree(payload));
        OutboxEvent event = new OutboxEvent(eventId, topic, key, eventType, envelope.toString(),
                MDC.get(CorrelationIdFilter.MDC_KEY), now);
        return repository.save(event);
    }
}
