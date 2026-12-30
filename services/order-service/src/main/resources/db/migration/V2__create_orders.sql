CREATE TABLE orders (
    id             uuid        PRIMARY KEY,
    customer_id    uuid        NOT NULL,
    status         text        NOT NULL CHECK (status IN ('PENDING', 'REJECTED', 'AWAITING_PAYMENT', 'CONFIRMED',
                                                          'CANCELLED', 'PARTIALLY_REFUNDED', 'REFUNDED')),
    currency       char(3)     NOT NULL,
    subtotal_minor bigint      NOT NULL CHECK (subtotal_minor >= 0),
    tax_minor      bigint      NOT NULL CHECK (tax_minor >= 0),
    total_minor    bigint      NOT NULL,
    version        bigint      NOT NULL DEFAULT 0,
    created_at     timestamptz NOT NULL,
    updated_at     timestamptz NOT NULL,
    CONSTRAINT orders_total_adds_up CHECK (total_minor = subtotal_minor + tax_minor)
);
CREATE INDEX orders_customer_recent_idx ON orders (customer_id, created_at DESC, id DESC);

-- Name and price are snapshots: later catalogue changes must not alter an old order.
CREATE TABLE order_items (
    order_id         uuid    NOT NULL REFERENCES orders (id),
    line_no          integer NOT NULL,
    product_id       uuid    NOT NULL,
    sku              text    NOT NULL,
    name             text    NOT NULL,
    unit_price_minor bigint  NOT NULL CHECK (unit_price_minor >= 0),
    quantity         integer NOT NULL CHECK (quantity > 0),
    PRIMARY KEY (order_id, line_no),
    UNIQUE (order_id, product_id)
);

CREATE TABLE order_status_history (
    id          uuid        PRIMARY KEY DEFAULT uuidv7(),
    order_id    uuid        NOT NULL REFERENCES orders (id),
    from_status text,
    to_status   text        NOT NULL,
    reason      text        NOT NULL,
    actor       text        NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX order_status_history_order_idx ON order_status_history (order_id, created_at);

-- The key is claimed before the order row is written, so the foreign key is checked at commit.
CREATE TABLE idempotency_keys (
    customer_id  uuid        NOT NULL,
    key          text        NOT NULL,
    request_hash text        NOT NULL,
    order_id     uuid        NOT NULL REFERENCES orders (id) DEFERRABLE INITIALLY DEFERRED,
    expires_at   timestamptz NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (customer_id, key)
);

GRANT SELECT, INSERT ON orders, order_items, order_status_history TO order_app;
GRANT SELECT, INSERT, UPDATE ON idempotency_keys TO order_app;
