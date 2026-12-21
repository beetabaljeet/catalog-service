package com.ecommerce.catalogservice.messaging;

import com.ecommerce.catalogservice.service.StockReservationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class OrderEventsConsumerTest {

    private final StockReservationService service = mock(StockReservationService.class);
    private final OrderEventsConsumer consumer = new OrderEventsConsumer(service, new ObjectMapper());
    private final UUID orderId = UUID.randomUUID();

    @Test
    void readsOrderCreatedAsOrderServiceSendsIt() {
        String json = """
                {"eventId":"e-1","eventType":"OrderCreated","occurredAt":"2026-12-21T10:00:00Z","orderId":"%s",
                 "customerId":"cust-42","items":[{"catalogItemId":"cornflakes","quantity":2,"unitPrice":2.52},
                 {"catalogItemId":"weetabix","quantity":1,"unitPrice":9.98}],"total":16.90}""".formatted(orderId);

        consumer.onOrderCreated(record("order.created", json));

        ArgumentCaptor<CatalogEvents.OrderCreated> order = ArgumentCaptor.forClass(CatalogEvents.OrderCreated.class);
        verify(service).onOrderCreated(eq("e-1"), order.capture(), eq("order.created"));
        assertThat(order.getValue().orderId()).isEqualTo(orderId);
        assertThat(order.getValue().customerId()).isEqualTo("cust-42");
        assertThat(order.getValue().items()).containsExactly(
                new CatalogEvents.Line("cornflakes", 2, new BigDecimal("2.52")),
                new CatalogEvents.Line("weetabix", 1, new BigDecimal("9.98")));
    }

    @Test
    void readsOrderStatusChanged() {
        String json = """
                {"eventId":"e-2","eventType":"OrderStatusChanged","orderId":"%s","customerId":"cust-42",
                 "from":"CONFIRMED","to":"CANCELLED","items":[]}""".formatted(orderId);

        consumer.onOrderStatusChanged(record("order.status-changed", json));

        verify(service).onOrderStatusChanged("e-2",
                new CatalogEvents.OrderStatusChanged(orderId, "cust-42", "CONFIRMED", "CANCELLED"), "order.status-changed");
    }

    @Test
    void badEventsGoStraightToTheDeadLetterTopic() {
        assertThatThrownBy(() -> consumer.onOrderCreated(record("order.created", "not json")))
                .isInstanceOf(InvalidEventException.class);
        assertThatThrownBy(() -> consumer.onOrderCreated(record("order.created",
                "{\"eventId\":\"e\",\"orderId\":\"not-a-uuid\",\"items\":[]}")))
                .isInstanceOf(InvalidEventException.class).hasMessageContaining("orderId");
        assertThatThrownBy(() -> consumer.onOrderCreated(record("order.created",
                "{\"orderId\":\"" + orderId + "\",\"items\":[]}")))
                .isInstanceOf(InvalidEventException.class).hasMessageContaining("eventId");
        assertThatThrownBy(() -> consumer.onOrderCreated(record("order.created",
                "{\"eventId\":\"e\",\"orderId\":\"" + orderId + "\"}")))
                .isInstanceOf(InvalidEventException.class).hasMessageContaining("items");
        verifyNoInteractions(service);
    }

    private static ConsumerRecord<String, String> record(String topic, String value) {
        return new ConsumerRecord<>(topic, 0, 0, "key", value);
    }
}
