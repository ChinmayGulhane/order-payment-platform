ALTER TABLE orders ADD COLUMN cancel_requested_at timestamptz;
GRANT UPDATE (cancel_requested_at) ON orders TO order_app;

-- Finished orders are left out, so the index stays small however many orders there are.
CREATE INDEX orders_unpaid_idx ON orders (reserved_until) WHERE status IN ('PENDING', 'AWAITING_PAYMENT');
