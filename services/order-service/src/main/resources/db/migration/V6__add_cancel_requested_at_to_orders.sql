ALTER TABLE orders ADD COLUMN cancel_requested_at TIMESTAMP WITH TIME ZONE;

CREATE INDEX idx_orders_payment_expiry ON orders (created_at)
    WHERE status = 'PENDING' AND current_saga_step = 'PAYMENT_SESSION_ACTIVE';