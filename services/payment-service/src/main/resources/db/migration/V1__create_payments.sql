-- One row per order, whatever happens: the unique order_id is what rules out a second payment.
CREATE TABLE payments (
    id            uuid        PRIMARY KEY DEFAULT uuidv7(),
    order_id      uuid        NOT NULL UNIQUE,
    customer_id   uuid        NOT NULL,
    amount_minor  bigint      NOT NULL CHECK (amount_minor > 0),
    currency      char(3)     NOT NULL,
    status        text        NOT NULL CHECK (status IN ('CREATED', 'AWAITING_CUSTOMER', 'SUCCEEDED', 'CANCELLED')),
    provider_ref  text        UNIQUE,
    client_secret text, -- Lets the customer's browser pay this one payment. Cleared once it is over.
    last_error    text,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE webhook_events (
    provider_event_id text        PRIMARY KEY,
    type              text        NOT NULL,
    payload           text        NOT NULL,
    received_at       timestamptz NOT NULL DEFAULT now()
);

GRANT SELECT, INSERT, UPDATE ON payments TO payment_app;
GRANT SELECT, INSERT ON webhook_events TO payment_app;

CREATE TABLE audit_log (
    id          uuid        PRIMARY KEY DEFAULT uuidv7(),
    actor       text        NOT NULL,
    action      text        NOT NULL,
    target_type text        NOT NULL,
    target_id   text        NOT NULL,
    result      text        NOT NULL CHECK (result IN ('SUCCESS', 'DENIED', 'FAILED')),
    trace_id    text,
    created_at  timestamptz NOT NULL DEFAULT now()
);

CREATE INDEX audit_log_target_idx ON audit_log (target_type, target_id, created_at);

-- Append-only for the application: no UPDATE, DELETE or TRUNCATE.
GRANT SELECT, INSERT ON audit_log TO payment_app;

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

GRANT SELECT, INSERT, DELETE ON outbox_events, processed_messages TO payment_app;
