ALTER TABLE order_items
    ADD COLUMN user_id     VARCHAR(255) NOT NULL,
    ADD COLUMN claim_state VARCHAR(16)  NOT NULL;

CREATE UNIQUE INDEX uk_order_items_active_claim
    ON order_items (user_id, item_id)
    WHERE claim_state <> 'RELEASED';

ALTER TABLE order_items
	ADD CONSTRAINT chk_order_items_claim_state CHECK (claim_state IN ('PENDING', 'OWNED', 'RELEASED'));