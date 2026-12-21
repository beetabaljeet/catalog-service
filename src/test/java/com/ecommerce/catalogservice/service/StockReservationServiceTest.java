package com.ecommerce.catalogservice.service;

import com.ecommerce.catalogservice.TestData;
import com.ecommerce.catalogservice.messaging.CatalogEvents;
import com.ecommerce.catalogservice.messaging.ProcessedEventRepository;
import com.ecommerce.catalogservice.model.CatalogItem;
import com.ecommerce.catalogservice.model.ReservationLine;
import com.ecommerce.catalogservice.model.ReservationStatus;
import com.ecommerce.catalogservice.model.StockReservation;
import com.ecommerce.catalogservice.outbox.OutboxWriter;
import com.ecommerce.catalogservice.repository.CatalogItemRepository;
import com.ecommerce.catalogservice.repository.StockReservationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.ecommerce.catalogservice.TestData.NOW;
import static com.ecommerce.catalogservice.TestData.line;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StockReservationServiceTest {

    @Mock
    private CatalogItemRepository items;
    @Mock
    private StockReservationRepository reservations;
    @Mock
    private ProcessedEventRepository processedEvents;
    @Mock
    private OutboxWriter outbox;
    @Mock
    private ItemChangePublisher itemChanges;

    private StockReservationService service;
    private final UUID orderId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new StockReservationService(items, reservations, processedEvents, outbox, itemChanges,
                TestData.properties(), TestData.CLOCK);
    }

    @Test
    void reservesEveryLineAtCatalogPriceAndAnswersItemReserved() {
        when(items.reserve(anyString(), anyInt(), eq(NOW))).thenReturn(1);
        List<CatalogItem> changed = List.of(TestData.item("cornflakes", "2.52", 98), TestData.item("weetabix", "9.98", 4));
        when(items.findAllById(anyCollection())).thenReturn(changed);

        service.onOrderCreated("evt-1", TestData.order(orderId, line("weetabix", 1, "9.98"), line("cornflakes", 2, "2.50")),
                "order.created");

        // Sorted by id, so concurrent orders lock rows in the same order.
        InOrder order = inOrder(items);
        order.verify(items).reserve("cornflakes", 2, NOW);
        order.verify(items).reserve("weetabix", 1, NOW);

        ArgumentCaptor<StockReservation> saved = ArgumentCaptor.forClass(StockReservation.class);
        verify(reservations).save(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo(ReservationStatus.RESERVED);
        assertThat(saved.getValue().getLines()).extracting(ReservationLine::getUnitPrice)
                .containsExactly(new BigDecimal("2.52"), new BigDecimal("9.98"));

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outbox).add(eq("item.reserved"), eq("ItemReserved"), eq(orderId.toString()), payload.capture());
        CatalogEvents.ItemReserved reserved = (CatalogEvents.ItemReserved) payload.getValue();
        assertThat(reserved.items()).extracting(CatalogEvents.Line::catalogItemId).containsExactly("cornflakes", "weetabix");
        verify(itemChanges).itemsChanged(changed);
    }

    @Test
    void sameItemOnTwoLinesIsReservedOnce() {
        when(items.reserve("cornflakes", 5, NOW)).thenReturn(1);
        when(items.findAllById(anyCollection())).thenReturn(List.of(TestData.item("cornflakes", "2.52", 95)));

        service.onOrderCreated("evt-1", TestData.order(orderId, line("cornflakes", 2, "2.52"), line("cornflakes", 3, "2.52")),
                "order.created");

        verify(items).reserve("cornflakes", 5, NOW);
    }

    @Test
    void shortLineRejectsTheWholeOrderAndGivesBackWhatWasTaken() {
        when(items.reserve("cornflakes", 2, NOW)).thenReturn(1);
        when(items.reserve("weetabix", 4, NOW)).thenReturn(0);
        when(items.findById("weetabix")).thenReturn(Optional.of(TestData.item("weetabix", "9.98", 3)));

        service.onOrderCreated("evt-1", TestData.order(orderId, line("cornflakes", 2, "2.52"), line("weetabix", 4, "9.98")),
                "order.created");

        verify(items).addStock("cornflakes", 2, NOW);
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outbox).add(eq("item.rejected"), eq("ItemRejected"), eq(orderId.toString()), payload.capture());
        assertThat(((CatalogEvents.ItemRejected) payload.getValue()).reason())
                .isEqualTo("weetabix has only 3 left, 4 asked for");
        ArgumentCaptor<StockReservation> saved = ArgumentCaptor.forClass(StockReservation.class);
        verify(reservations).save(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo(ReservationStatus.REJECTED);
        verifyNoInteractions(itemChanges);
    }

    @Test
    void reasonSaysOutOfStockOrUnknownItem() {
        when(items.reserve(anyString(), anyInt(), eq(NOW))).thenReturn(0);
        when(items.findById("weetabix")).thenReturn(Optional.of(TestData.item("weetabix", "9.98", 0)));
        when(items.findById("granola")).thenReturn(Optional.empty());

        service.onOrderCreated("evt-1", TestData.order(orderId, line("weetabix", 1, "9.98")), "order.created");
        service.onOrderCreated("evt-2", TestData.order(UUID.randomUUID(), line("granola", 1, "3.00")), "order.created");

        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outbox, org.mockito.Mockito.times(2)).add(eq("item.rejected"), any(), any(), payload.capture());
        assertThat(payload.getAllValues()).extracting(p -> ((CatalogEvents.ItemRejected) p).reason())
                .containsExactly("weetabix out of stock", "granola is not in the catalog");
    }

    @Test
    void orderWithoutItemsOrWithBadQuantityIsRejectedWithoutTouchingStock() {
        service.onOrderCreated("evt-1", TestData.order(orderId), "order.created");
        service.onOrderCreated("evt-2", TestData.order(UUID.randomUUID(), line("weetabix", 0, "9.98")), "order.created");

        verify(items, never()).reserve(anyString(), anyInt(), any());
        verify(outbox, org.mockito.Mockito.times(2)).add(eq("item.rejected"), any(), any(), any());
    }

    @Test
    void redeliveredEventChangesNothing() {
        when(processedEvents.existsById("evt-1")).thenReturn(true);

        service.onOrderCreated("evt-1", TestData.order(orderId, line("weetabix", 1, "9.98")), "order.created");

        verifyNoInteractions(items, reservations, outbox, itemChanges);
    }

    @Test
    void orderThatWasAlreadyAnsweredIsNotReservedAgain() {
        when(reservations.existsById(orderId)).thenReturn(true);

        service.onOrderCreated("evt-other", TestData.order(orderId, line("weetabix", 1, "9.98")), "order.created");

        verify(items, never()).reserve(anyString(), anyInt(), any());
        verifyNoInteractions(outbox);
    }

    @Test
    void cancelReleasesReservedStock() {
        StockReservation reservation = StockReservation.reserved(orderId, "cust-42",
                List.of(new ReservationLine("weetabix", 2, new BigDecimal("9.98"))), NOW);
        when(reservations.lockByOrderId(orderId)).thenReturn(Optional.of(reservation));
        List<CatalogItem> changed = List.of(TestData.item("weetabix", "9.98", 5));
        when(items.findAllById(anyCollection())).thenReturn(changed);

        service.onOrderStatusChanged("evt-c", new CatalogEvents.OrderStatusChanged(orderId, "cust-42", "CONFIRMED", "CANCELLED"),
                "order.status-changed");

        verify(items).addStock("weetabix", 2, NOW);
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.RELEASED);
        verify(reservations).saveAndFlush(reservation);
        verify(itemChanges).itemsChanged(changed);
    }

    @Test
    void secondCancelReleasesNothing() {
        StockReservation reservation = StockReservation.reserved(orderId, "cust-42",
                List.of(new ReservationLine("weetabix", 2, new BigDecimal("9.98"))), NOW);
        reservation.markReleased(NOW);
        when(reservations.lockByOrderId(orderId)).thenReturn(Optional.of(reservation));

        service.onOrderStatusChanged("evt-c2", new CatalogEvents.OrderStatusChanged(orderId, "cust-42", "CANCELLED", "CANCELLED"),
                "order.status-changed");

        verify(items, never()).addStock(anyString(), anyInt(), any());
    }

    @Test
    void cancelBeforeOrderCreatedIsRememberedSoTheOrderIsNeverReserved() {
        when(reservations.lockByOrderId(orderId)).thenReturn(Optional.empty());

        service.onOrderStatusChanged("evt-c", new CatalogEvents.OrderStatusChanged(orderId, "cust-42", "PENDING", "CANCELLED"),
                "order.status-changed");

        ArgumentCaptor<StockReservation> saved = ArgumentCaptor.forClass(StockReservation.class);
        verify(reservations).save(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo(ReservationStatus.RELEASED);
        assertThat(saved.getValue().getLines()).isEmpty();
    }

    @Test
    void otherStatusChangesAreIgnored() {
        service.onOrderStatusChanged("evt-s", new CatalogEvents.OrderStatusChanged(orderId, "cust-42", "CONFIRMED", "SHIPPED"),
                "order.status-changed");

        verifyNoInteractions(processedEvents, reservations, items);
    }
}
