package com.ecommerce.catalogservice.integration;

import com.ecommerce.catalogservice.TestData;
import com.ecommerce.catalogservice.messaging.CatalogEvents;
import com.ecommerce.catalogservice.model.ReservationStatus;
import com.ecommerce.catalogservice.repository.CatalogItemRepository;
import com.ecommerce.catalogservice.repository.StockReservationRepository;
import com.ecommerce.catalogservice.security.SecurityConfig;
import com.ecommerce.catalogservice.service.StockReservationService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Whole flow against real Postgres, Kafka and Redis: order service's events go in through Kafka and catalog's
 * answers come out of the outbox. OpenSearch is turned off here, so browsing reads Catalog DB.
 */
@SpringBootTest(properties = {"app.outbox.poll-interval-ms=100", "app.search.enabled=false"})
@AutoConfigureMockMvc
@Testcontainers
class CatalogFlowIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    @ServiceConnection
    static KafkaContainer kafka = new KafkaContainer("apache/kafka:3.8.1");

    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;
    @Autowired
    private CatalogItemRepository items;
    @Autowired
    private StockReservationRepository reservations;
    @Autowired
    private StockReservationService reservationService;
    @Autowired
    private StringRedisTemplate redisTemplate;

    private KafkaConsumer<String, String> consumer;
    private final List<ConsumerRecord<String, String>> received = new ArrayList<>();

    @BeforeEach
    void setUp() {
        consumer = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class));
        consumer.subscribe(List.of("item.reserved", "item.rejected", "item.updated"));
    }

    @AfterEach
    void tearDown() {
        consumer.close();
    }

    @Test
    void orderIsReservedThroughKafkaAndReleasedWhenCancelled() throws Exception {
        String sku = createProduct(10);

        UUID orderId = UUID.randomUUID();
        send("order.created", orderId, orderCreated(orderId, sku, 3));

        JsonNode reserved = awaitEvent("item.reserved", orderId.toString());
        assertThat(reserved.get("eventType").asText()).isEqualTo("ItemReserved");
        assertThat(reserved.get("eventId").asText()).isNotBlank();
        assertThat(reserved.get("items").get(0).get("unitPrice").decimalValue()).isEqualByComparingTo("4.99");
        assertThat(items.findById(sku)).get().extracting(i -> i.getAvailableQuantity()).isEqualTo(7);

        JsonNode updated = awaitEvent("item.updated", sku, e -> e.get("availableQuantity").asInt() == 7);
        assertThat(updated.get("price").decimalValue()).isEqualByComparingTo("4.99");

        // Stock hint for guests, from the Redis cache the reservation refreshed.
        await().atMost(Duration.ofSeconds(5)).until(() -> "7".equals(redisTemplate.opsForValue().get("stock:" + sku)));
        mvc.perform(get("/stock").param("ids", sku))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].availableQuantity").value(7));

        // Redelivery of the same event changes nothing.
        kafkaTemplate.send("order.created", orderId.toString(), lastOrderCreated).get();

        send("order.status-changed", orderId, statusChanged(orderId, "CONFIRMED", "CANCELLED"));
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                assertThat(reservations.findById(orderId)).get().extracting(r -> r.getStatus())
                        .isEqualTo(ReservationStatus.RELEASED));
        assertThat(items.findById(sku)).get().extracting(i -> i.getAvailableQuantity()).isEqualTo(10);
        awaitEvent("item.updated", sku, e -> e.get("availableQuantity").asInt() == 10);
        assertThat(received.stream().filter(r -> r.topic().equals("item.reserved")
                && r.key().equals(orderId.toString()))).hasSize(1);
    }

    @Test
    void orderForMoreThanIsLeftIsRejectedAndTakesNothing() throws Exception {
        String sku = createProduct(2);
        String other = createProduct(50);

        UUID orderId = UUID.randomUUID();
        String event = objectMapper.writeValueAsString(Map.of("eventId", UUID.randomUUID().toString(),
                "eventType", "OrderCreated", "orderId", orderId.toString(), "customerId", "cust-42",
                "items", List.of(Map.of("catalogItemId", other, "quantity", 5, "unitPrice", 4.99),
                        Map.of("catalogItemId", sku, "quantity", 3, "unitPrice", 4.99))));
        send("order.created", orderId, event);

        JsonNode rejected = awaitEvent("item.rejected", orderId.toString());
        assertThat(rejected.get("reason").asText()).isEqualTo(sku + " has only 2 left, 3 asked for");
        assertThat(items.findById(sku)).get().extracting(i -> i.getAvailableQuantity()).isEqualTo(2);
        assertThat(items.findById(other)).get().extracting(i -> i.getAvailableQuantity()).isEqualTo(50);
    }

    @Test
    void twoBuyersRacingForTheLastUnitGetOneYesAndOneNo() throws Exception {
        String sku = createProduct(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        List<UUID> orderIds = List.of(UUID.randomUUID(), UUID.randomUUID());
        List<Future<?>> results = new ArrayList<>();
        for (UUID orderId : orderIds) {
            Callable<Void> buy = () -> {
                start.await();
                reservationService.onOrderCreated(UUID.randomUUID().toString(),
                        TestData.order(orderId, TestData.line(sku, 1, "4.99")), "order.created");
                return null;
            };
            results.add(pool.submit(buy));
        }
        start.countDown();
        for (Future<?> result : results) {
            result.get();
        }
        pool.shutdown();

        List<ReservationStatus> statuses = orderIds.stream()
                .map(id -> reservations.findById(id).orElseThrow().getStatus()).toList();
        assertThat(statuses).containsExactlyInAnyOrder(ReservationStatus.RESERVED, ReservationStatus.REJECTED);
        assertThat(items.findById(sku)).get().extracting(i -> i.getAvailableQuantity()).isEqualTo(0);
    }

    @Test
    void cancelThatArrivesBeforeTheOrderMeansTheOrderIsNeverReserved() throws Exception {
        String sku = createProduct(5);
        UUID orderId = UUID.randomUUID();

        send("order.status-changed", orderId, statusChanged(orderId, "PENDING", "CANCELLED"));
        await().atMost(Duration.ofSeconds(20)).until(() -> reservations.existsById(orderId));
        send("order.created", orderId, orderCreated(orderId, sku, 2));

        Thread.sleep(1500);
        assertThat(items.findById(sku)).get().extracting(i -> i.getAvailableQuantity()).isEqualTo(5);
    }

    @Test
    void adminChangesStockAndGuestsBrowseWithoutAToken() throws Exception {
        String sku = createProduct(3);

        mvc.perform(get("/products/" + sku))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stockStatus").value("LOW_STOCK"));
        mvc.perform(patch("/products/" + sku + "/stock").with(admin()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adjustBy\":20}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableQuantity").value(23));
        mvc.perform(get("/products/" + sku))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stockStatus").value("IN_STOCK"))
                .andExpect(jsonPath("$.availableQuantity").value(23));
        mvc.perform(get("/search").param("q", "granola").param("category", "cereal"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").isNumber());
        mvc.perform(patch("/products/" + sku + "/stock").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adjustBy\":1}"))
                .andExpect(status().isUnauthorized());
        awaitEvent("item.updated", sku, e -> e.get("availableQuantity").asInt() == 23);
    }

    private String lastOrderCreated;

    private String createProduct(int stock) throws Exception {
        String sku = "granola-" + UUID.randomUUID().toString().substring(0, 8);
        mvc.perform(post("/products").with(admin()).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"id":"%s","title":"Granola","description":"Oat clusters","category":"cereal",
                                 "price":4.99,"availableQuantity":%d}""".formatted(sku, stock)))
                .andExpect(status().isCreated());
        return sku;
    }

    private String orderCreated(UUID orderId, String sku, int quantity) throws Exception {
        lastOrderCreated = objectMapper.writeValueAsString(Map.of("eventId", UUID.randomUUID().toString(),
                "eventType", "OrderCreated", "occurredAt", "2026-12-21T10:00:00Z", "orderId", orderId.toString(),
                "customerId", "cust-42", "items", List.of(Map.of("catalogItemId", sku, "quantity", quantity,
                        "unitPrice", 4.99)), "total", 4.99 * quantity));
        return lastOrderCreated;
    }

    private String statusChanged(UUID orderId, String from, String to) throws Exception {
        return objectMapper.writeValueAsString(Map.of("eventId", UUID.randomUUID().toString(),
                "eventType", "OrderStatusChanged", "orderId", orderId.toString(), "customerId", "cust-42",
                "from", from, "to", to, "items", List.of()));
    }

    private void send(String topic, UUID orderId, String json) throws Exception {
        kafkaTemplate.send(topic, orderId.toString(), json).get();
    }

    private JsonNode awaitEvent(String topic, String key) {
        return awaitEvent(topic, key, e -> true);
    }

    private JsonNode awaitEvent(String topic, String key, java.util.function.Predicate<JsonNode> match) {
        JsonNode[] found = new JsonNode[1];
        await().atMost(Duration.ofSeconds(30)).until(() -> {
            consumer.poll(Duration.ofMillis(200)).forEach(received::add);
            for (ConsumerRecord<String, String> record : received) {
                if (record.topic().equals(topic) && key.equals(record.key())) {
                    JsonNode event = objectMapper.readTree(record.value());
                    if (match.test(event)) {
                        found[0] = event;
                        return true;
                    }
                }
            }
            return false;
        });
        return found[0];
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor admin() {
        return jwt().authorities(new SimpleGrantedAuthority(SecurityConfig.ADMIN_AUTHORITY));
    }
}
