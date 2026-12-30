CREATE TABLE products (
    id          uuid        PRIMARY KEY DEFAULT uuidv7(),
    sku         text        NOT NULL UNIQUE,
    name        text        NOT NULL,
    price_minor bigint      NOT NULL CHECK (price_minor >= 0),
    currency    char(3)     NOT NULL,
    active      boolean     NOT NULL DEFAULT true,
    created_at  timestamptz NOT NULL DEFAULT now()
);

-- The CHECK is the last line of defence against overselling, whatever the application does.
CREATE TABLE stock (
    product_id uuid    PRIMARY KEY REFERENCES products (id),
    on_hand    integer NOT NULL CHECK (on_hand >= 0),
    reserved   integer NOT NULL DEFAULT 0,
    CONSTRAINT stock_never_oversold CHECK (reserved BETWEEN 0 AND on_hand)
);

CREATE TABLE reservations (
    id         uuid        PRIMARY KEY DEFAULT uuidv7(),
    order_id   uuid        NOT NULL UNIQUE,
    status     text        NOT NULL CHECK (status IN ('HELD', 'COMMITTED', 'RELEASED')),
    expires_at timestamptz NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE reservation_items (
    reservation_id uuid    NOT NULL REFERENCES reservations (id),
    product_id     uuid    NOT NULL REFERENCES products (id),
    quantity       integer NOT NULL CHECK (quantity > 0),
    PRIMARY KEY (reservation_id, product_id)
);

GRANT SELECT ON products TO inventory_app;
GRANT SELECT, UPDATE (reserved) ON stock TO inventory_app;
GRANT SELECT, INSERT ON reservations, reservation_items TO inventory_app;

CREATE TABLE outbox_events (
    seq         bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id    uuid        NOT NULL DEFAULT uuidv7(),
    topic       text        NOT NULL,
    message_key text        NOT NULL,
    type        text        NOT NULL,
    payload     text        NOT NULL,
    created_at  timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE processed_messages (
    event_id     uuid        PRIMARY KEY,
    processed_at timestamptz NOT NULL DEFAULT now()
);

GRANT SELECT, INSERT, DELETE ON outbox_events, processed_messages TO inventory_app;
