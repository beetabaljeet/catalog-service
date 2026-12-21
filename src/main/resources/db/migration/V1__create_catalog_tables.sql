-- Catalog DB is the source of truth for items, prices and stock.
-- available_quantity is what can still be sold; a reservation takes from it with one conditional UPDATE.
CREATE TABLE catalog_items (
    id                 VARCHAR(100)   PRIMARY KEY,
    title              VARCHAR(255)   NOT NULL,
    description        TEXT,
    category           VARCHAR(100)   NOT NULL,
    price              NUMERIC(12, 2) NOT NULL CHECK (price >= 0),
    available_quantity INT            NOT NULL CHECK (available_quantity >= 0),
    active             BOOLEAN        NOT NULL DEFAULT TRUE,
    created_at         TIMESTAMPTZ    NOT NULL,
    updated_at         TIMESTAMPTZ    NOT NULL,
    version            BIGINT         NOT NULL DEFAULT 0
);

CREATE INDEX idx_catalog_items_category ON catalog_items (category) WHERE active;

-- One row per order catalog has answered, so a repeated order.created is answered once
-- and a cancel releases exactly what was reserved.
CREATE TABLE stock_reservations (
    order_id    UUID         PRIMARY KEY,
    customer_id VARCHAR(100),
    status      VARCHAR(20)  NOT NULL,
    reason      VARCHAR(500),
    created_at  TIMESTAMPTZ  NOT NULL,
    updated_at  TIMESTAMPTZ  NOT NULL,
    CONSTRAINT ck_stock_reservations_status CHECK (status IN ('RESERVED', 'REJECTED', 'RELEASED'))
);

CREATE TABLE stock_reservation_lines (
    order_id        UUID           NOT NULL REFERENCES stock_reservations (order_id) ON DELETE CASCADE,
    catalog_item_id VARCHAR(100)   NOT NULL,
    quantity        INT            NOT NULL CHECK (quantity > 0),
    unit_price      NUMERIC(12, 2) NOT NULL,
    PRIMARY KEY (order_id, catalog_item_id)
);

-- Transactional outbox: written with the stock change, sent to Kafka by OutboxRelay.
CREATE TABLE outbox_events (
    id             UUID PRIMARY KEY,
    topic          VARCHAR(100) NOT NULL,
    message_key    VARCHAR(100) NOT NULL,
    event_type     VARCHAR(50)  NOT NULL,
    payload        TEXT         NOT NULL,
    correlation_id VARCHAR(64),
    created_at     TIMESTAMPTZ  NOT NULL,
    published_at   TIMESTAMPTZ
);

CREATE INDEX idx_outbox_unpublished ON outbox_events (created_at, id) WHERE published_at IS NULL;

-- Event ids already handled, for idempotent consumers.
CREATE TABLE processed_events (
    event_id     VARCHAR(100) PRIMARY KEY,
    topic        VARCHAR(100) NOT NULL,
    processed_at TIMESTAMPTZ  NOT NULL
);
