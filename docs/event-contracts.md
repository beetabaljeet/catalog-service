# Catalog service event contracts

All events are JSON strings on Kafka. Every event catalog service publishes has this envelope:

| Field | Type | Meaning |
|---|---|---|
| `eventId` | UUID string | Unique id. Consumers save it and skip events they have already handled. |
| `eventType` | string | `ItemReserved`, `ItemRejected` or `ItemUpdated` (also sent as the `eventType` header) |
| `occurredAt` | ISO-8601 instant | When catalog service wrote the event to its outbox |

Events go out through a transactional outbox, written in the same database transaction as the stock change, so
delivery is at least once and consumers must be idempotent. The `X-Correlation-Id` header carries the id of the
HTTP request that caused the event, where there was one.

## Consumed by catalog service (published by order service)

The full payloads are in order service's `docs/event-contracts.md`. Catalog reads these fields:

### `order.created`

```json
{ "eventId": "0b7c…", "orderId": "6f1e…", "customerId": "cust-42",
  "items": [ { "catalogItemId": "cornflakes", "quantity": 2, "unitPrice": 2.52 } ] }
```

Catalog reserves stock for every line, all or nothing, and answers on `item.reserved` or `item.rejected`.

- **The real stock check.** Each line is one `UPDATE … SET available_quantity = available_quantity - n WHERE
  available_quantity >= n`. Postgres locks the row, so when two orders race for the last unit on different pods,
  the second update matches nothing and that order is rejected.
- **All or nothing.** If any line is short, the lines already taken are given back in the same transaction.
- **Once per order.** The answer is saved in `stock_reservations`, so a repeated `order.created` (same or new
  `eventId`) is not reserved twice.
- **Price.** Catalog reserves at its own current price and sends it in `item.reserved`. Order service takes its
  prices from the cart, which reads them from catalog, so they normally match.

### `order.status-changed`

```json
{ "eventId": "…", "orderId": "6f1e…", "customerId": "cust-42", "from": "CONFIRMED", "to": "CANCELLED" }
```

On `to: CANCELLED` catalog puts back the stock it reserved for the order. Order service sends `CANCELLED` again
(`from` and `to` both CANCELLED) when a reservation arrives after the cancel, and the second release is a no-op if
the first one already ran. If the cancel arrives before `order.created` (they are different topics), catalog
remembers it and never reserves that order. Every other status is ignored.

## Published by catalog service

### `item.reserved` — consumed by order service

Keyed by `orderId`. Order service needs `eventId` and `orderId`; the rest is for anyone who wants it.

```json
{
  "eventId": "res-…", "eventType": "ItemReserved", "occurredAt": "2026-12-21T10:00:01Z",
  "orderId": "6f1e…",
  "customerId": "cust-42",
  "items": [ { "catalogItemId": "cornflakes", "quantity": 2, "unitPrice": 2.52 } ]
}
```

### `item.rejected` — consumed by order service

Keyed by `orderId`. Nothing was reserved.

```json
{
  "eventId": "rej-…", "eventType": "ItemRejected", "occurredAt": "…",
  "orderId": "6f1e…",
  "customerId": "cust-42",
  "reason": "weetabix has only 3 left, 4 asked for"
}
```

Reasons: `<id> out of stock`, `<id> has only N left, M asked for`, `<id> is no longer sold`,
`<id> is not in the catalog`, or a problem with the order itself (no items, a quantity of 0).

### `item.updated` — consumed by cart service and anyone keeping a copy of prices or stock

Keyed by `catalogItemId`, so all updates for one item stay in order. Sent after every change: a new item, a price
or detail change, an admin stock change, a reservation and a release. `version` only goes up, so a consumer keeps
the highest it has seen and drops older ones.

```json
{
  "eventId": "…", "eventType": "ItemUpdated", "occurredAt": "…",
  "catalogItemId": "weetabix",
  "title": "Weetabix",
  "category": "cereal",
  "price": 9.98,
  "availableQuantity": 2,
  "active": true,
  "version": 7
}
```

## Errors

Events that aren't JSON or lack `eventId`, a UUID `orderId`, `items` (for `order.created`) or `to`
(for `order.status-changed`) go straight to `<topic>.DLT`. Other failures are retried 1s, 2s, 4s, 8s, then go to
the DLT.
