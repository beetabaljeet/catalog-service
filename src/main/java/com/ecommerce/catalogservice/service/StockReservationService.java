package com.ecommerce.catalogservice.service;

import com.ecommerce.catalogservice.config.AppProperties;
import com.ecommerce.catalogservice.messaging.CatalogEvents;
import com.ecommerce.catalogservice.messaging.ProcessedEvent;
import com.ecommerce.catalogservice.messaging.ProcessedEventRepository;
import com.ecommerce.catalogservice.model.CatalogItem;
import com.ecommerce.catalogservice.model.ReservationLine;
import com.ecommerce.catalogservice.model.ReservationStatus;
import com.ecommerce.catalogservice.model.StockReservation;
import com.ecommerce.catalogservice.outbox.OutboxWriter;
import com.ecommerce.catalogservice.repository.CatalogItemRepository;
import com.ecommerce.catalogservice.repository.StockReservationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * The real stock check. order.created reserves every line of the order or none of them; order.status-changed to
 * CANCELLED puts the stock back. Each event is handled once (processed_events), and the result, the stock change
 * and the outgoing events are saved in one transaction.
 */
@Service
public class StockReservationService {

    private static final Logger log = LoggerFactory.getLogger(StockReservationService.class);
    private static final Set<String> RELEASING_STATUSES = Set.of("CANCELLED", "REJECTED");

    private final CatalogItemRepository items;
    private final StockReservationRepository reservations;
    private final ProcessedEventRepository processedEvents;
    private final OutboxWriter outbox;
    private final ItemChangePublisher itemChanges;
    private final AppProperties properties;
    private final Clock clock;

    public StockReservationService(CatalogItemRepository items, StockReservationRepository reservations,
                                   ProcessedEventRepository processedEvents, OutboxWriter outbox,
                                   ItemChangePublisher itemChanges, AppProperties properties, Clock clock) {
        this.items = items;
        this.reservations = reservations;
        this.processedEvents = processedEvents;
        this.outbox = outbox;
        this.itemChanges = itemChanges;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional
    public void onOrderCreated(String eventId, CatalogEvents.OrderCreated order, String topic) {
        if (!markProcessed(eventId, topic)) {
            return;
        }
        if (reservations.existsById(order.orderId())) {
            log.info("Order {} was already answered, ignoring order.created {}", order.orderId(), eventId);
            return;
        }
        Instant now = clock.instant();
        Optional<String> invalid = validate(order);
        if (invalid.isPresent()) {
            reject(order, invalid.get(), now);
            return;
        }

        // Same item on two lines counts once; ids in a fixed order so two orders never lock rows in opposite order.
        Map<String, Integer> wanted = new TreeMap<>();
        order.items().forEach(line -> wanted.merge(line.catalogItemId(), line.quantity(), Integer::sum));

        Map<String, Integer> taken = new TreeMap<>();
        for (Map.Entry<String, Integer> line : wanted.entrySet()) {
            if (items.reserve(line.getKey(), line.getValue(), now) == 1) {
                taken.put(line.getKey(), line.getValue());
            } else {
                // All or nothing: give back what this order already took, then say why.
                taken.forEach((id, quantity) -> items.addStock(id, quantity, now));
                reject(order, reasonFor(line.getKey(), line.getValue()), now);
                return;
            }
        }

        List<CatalogItem> changed = items.findAllById(wanted.keySet());
        Map<String, CatalogItem> byId = new TreeMap<>();
        changed.forEach(item -> byId.put(item.getId(), item));
        List<ReservationLine> lines = new ArrayList<>();
        List<CatalogEvents.Line> eventLines = new ArrayList<>();
        wanted.forEach((id, quantity) -> {
            CatalogItem item = byId.get(id);
            lines.add(new ReservationLine(id, quantity, item.getPrice()));
            eventLines.add(new CatalogEvents.Line(id, quantity, item.getPrice()));
        });
        reservations.save(StockReservation.reserved(order.orderId(), order.customerId(), lines, now));
        outbox.add(properties.topics().itemReserved(), CatalogEvents.ITEM_RESERVED, order.orderId().toString(),
                new CatalogEvents.ItemReserved(order.orderId(), order.customerId(), eventLines));
        itemChanges.itemsChanged(changed);
        log.info("Reserved stock for order {}: {}", order.orderId(), wanted);
    }

    @Transactional
    public void onOrderStatusChanged(String eventId, CatalogEvents.OrderStatusChanged change, String topic) {
        if (change.to() == null || !RELEASING_STATUSES.contains(change.to())) {
            return; // PROCESSING, SHIPPED and so on don't touch stock
        }
        if (!markProcessed(eventId, topic)) {
            return;
        }
        Instant now = clock.instant();
        Optional<StockReservation> found = reservations.lockByOrderId(change.orderId());
        if (found.isEmpty()) {
            if ("CANCELLED".equals(change.to())) {
                // The cancel overtook order.created (different topics): remember it so the order is never reserved.
                reservations.save(StockReservation.cancelledBeforeReservation(change.orderId(), change.customerId(), now));
                log.info("Order {} cancelled before its reservation; it won't be reserved", change.orderId());
            }
            return;
        }
        StockReservation reservation = found.get();
        if (reservation.getStatus() != ReservationStatus.RESERVED) {
            return; // nothing held: rejected, or already released
        }
        List<ReservationLine> lines = reservation.getLines();
        reservation.markReleased(now);
        reservations.saveAndFlush(reservation);
        for (ReservationLine line : lines) {
            items.addStock(line.getCatalogItemId(), line.getQuantity(), now);
        }
        itemChanges.itemsChanged(items.findAllById(lines.stream().map(ReservationLine::getCatalogItemId).toList()));
        log.info("Released stock of order {} ({})", change.orderId(), change.to());
    }

    /** Records the event id; false if it was handled before. A twin on another pod fails on the primary key. */
    private boolean markProcessed(String eventId, String topic) {
        if (processedEvents.existsById(eventId)) {
            log.debug("Skipping event {} from {}, already processed", eventId, topic);
            return false;
        }
        processedEvents.saveAndFlush(new ProcessedEvent(eventId, topic, clock.instant()));
        return true;
    }

    private Optional<String> validate(CatalogEvents.OrderCreated order) {
        if (order.items() == null || order.items().isEmpty()) {
            return Optional.of("Order has no items");
        }
        for (CatalogEvents.Line line : order.items()) {
            if (line.catalogItemId() == null || line.catalogItemId().isBlank()) {
                return Optional.of("Order has a line without a catalog item id");
            }
            if (line.quantity() <= 0) {
                return Optional.of(line.catalogItemId() + " has quantity " + line.quantity());
            }
        }
        return Optional.empty();
    }

    private String reasonFor(String id, int wanted) {
        return items.findById(id)
                .map(item -> {
                    if (!item.isActive()) {
                        return id + " is no longer sold";
                    }
                    return item.getAvailableQuantity() == 0 ? id + " out of stock"
                            : id + " has only " + item.getAvailableQuantity() + " left, " + wanted + " asked for";
                })
                .orElse(id + " is not in the catalog");
    }

    private void reject(CatalogEvents.OrderCreated order, String reason, Instant now) {
        reservations.save(StockReservation.rejected(order.orderId(), order.customerId(), reason, now));
        outbox.add(properties.topics().itemRejected(), CatalogEvents.ITEM_REJECTED, order.orderId().toString(),
                new CatalogEvents.ItemRejected(order.orderId(), order.customerId(), reason));
        log.info("Rejected order {}: {}", order.orderId(), reason);
    }
}
