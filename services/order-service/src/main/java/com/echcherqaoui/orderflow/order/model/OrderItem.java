package com.echcherqaoui.orderflow.order.model;

import com.echcherqaoui.orderflow.order.model.enums.ClaimState;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import lombok.experimental.Accessors;

import java.util.UUID;

import static com.echcherqaoui.orderflow.order.model.enums.ClaimState.PENDING;

/**
 * The duplicate-purchase guarantee is a partial unique index in the migration:
 * UNIQUE (user_id, item_id) WHERE claim_state <> 'RELEASED'.
 */
@Entity
@Table(
      name = "order_items",
      indexes = {
            @Index(name = "idx_order_items_order_id", columnList = "order_id")
      }
)
@Getter
@Setter
@Accessors(chain = true)
public class OrderItem {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false, updatable = false)
    private Order order;

    @Column(nullable = false, updatable = false)
    private UUID itemId;

    // Normalized buyer id, same value as Order.userId. Immutable.
    @Column(nullable = false, updatable = false)
    private String userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ClaimState claimState = PENDING;

    public void markOwned() {
        this.claimState = ClaimState.OWNED;
    }

    public void release() {
        this.claimState = ClaimState.RELEASED;
    }
}