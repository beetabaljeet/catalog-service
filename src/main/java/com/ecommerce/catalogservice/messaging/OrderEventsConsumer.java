package com.ecommerce.catalogservice.messaging;

import com.ecommerce.catalogservice.service.StockReservationService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Reads order service's events: order.created reserves stock, order.status-changed to CANCELLED releases it. */
@Component
public class OrderEventsConsumer {

    private final StockReservationService reservations;
    private final ObjectMapper objectMapper;

    public OrderEventsConsumer(StockReservationService reservations, ObjectMapper objectMapper) {
        this.reservations = reservations;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = "${app.topics.order-created:order.created}", groupId = "${spring.kafka.consumer.group-id:catalog-service}")
    public void onOrderCreated(ConsumerRecord<String, String> record) {
        JsonNode event = parse(record);
        List<CatalogEvents.Line> lines = new ArrayList<>();
        JsonNode items = event.get("items");
        if (items == null || !items.isArray()) {
            throw new InvalidEventException("order.created has no items array", null);
        }
        for (JsonNode item : items) {
            BigDecimal unitPrice = item.hasNonNull("unitPrice") ? item.get("unitPrice").decimalValue() : null;
            lines.add(new CatalogEvents.Line(item.path("catalogItemId").asText(null), item.path("quantity").asInt(0),
                    unitPrice));
        }
        CatalogEvents.OrderCreated order = new CatalogEvents.OrderCreated(orderId(event, record),
                event.path("customerId").asText(null), lines);
        reservations.onOrderCreated(text(event, "eventId", record), order, record.topic());
    }

    @KafkaListener(topics = "${app.topics.order-status-changed:order.status-changed}", groupId = "${spring.kafka.consumer.group-id:catalog-service}")
    public void onOrderStatusChanged(ConsumerRecord<String, String> record) {
        JsonNode event = parse(record);
        CatalogEvents.OrderStatusChanged change = new CatalogEvents.OrderStatusChanged(orderId(event, record),
                event.path("customerId").asText(null), event.path("from").asText(null), text(event, "to", record));
        reservations.onOrderStatusChanged(text(event, "eventId", record), change, record.topic());
    }

    private JsonNode parse(ConsumerRecord<String, String> record) {
        try {
            JsonNode node = record.value() == null ? null : objectMapper.readTree(record.value());
            if (node == null || !node.isObject()) {
                throw new InvalidEventException("Event on " + record.topic() + " is not a JSON object", null);
            }
            return node;
        } catch (JsonProcessingException e) {
            throw new InvalidEventException("Event on " + record.topic() + " is not valid JSON", e);
        }
    }

    private static String text(JsonNode event, String field, ConsumerRecord<String, String> record) {
        JsonNode value = event.get(field);
        if (value == null || value.isNull() || value.asText().isBlank()) {
            throw new InvalidEventException("Event on " + record.topic() + " has no " + field, null);
        }
        return value.asText();
    }

    private static UUID orderId(JsonNode event, ConsumerRecord<String, String> record) {
        String value = text(event, "orderId", record);
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            throw new InvalidEventException("Event on " + record.topic() + " has an invalid orderId", e);
        }
    }
}
