package com.echcherqaoui.orderflow.order.repository;

import com.echcherqaoui.orderflow.order.dto.response.OrderSummaryResponse;
import com.echcherqaoui.orderflow.order.model.Order;
import com.echcherqaoui.orderflow.order.model.enums.OrderStatus;
import com.echcherqaoui.orderflow.order.model.enums.SagaStep;
import jakarta.persistence.QueryHint;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static jakarta.persistence.LockModeType.PESSIMISTIC_WRITE;

public interface OrderRepository extends JpaRepository<Order, UUID> {
    boolean existsByCartId(String cartId);

    boolean existsByIdAndUserId(UUID id, String userId);

    @EntityGraph(attributePaths = "items")
    Optional<Order> findWithItemsById(UUID orderId);

    @Query("""
        SELECT o.id AS id,
              o.status AS status,
              o.cancellationReason AS cancellationReason,
              o.totalAmountCents AS totalAmountCents,
              SIZE(o.items) AS itemCount,
              o.createdAt AS createdAt
        FROM Order o
        WHERE o.userId = :userId
      """)
    Page<OrderSummaryResponse> findSummariesByUserId(@Param("userId") String userId, Pageable pageable);

    @EntityGraph(attributePaths = "items")
    Optional<Order> findByIdAndUserId(UUID id, String userId);

    @Lock(PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2")) // SKIP LOCKED
    @Query("""
        FROM Order o
        WHERE o.status = :status
          AND o.currentSagaStep = :step
          AND o.createdAt < :createdBefore
          AND (o.cancelRequestedAt IS NULL OR o.cancelRequestedAt < :retryBefore)
        ORDER BY o.createdAt
    """)
    List<Order> findExpirableForUpdate(@Param("status") OrderStatus status,
                                       @Param("step") SagaStep step,
                                       @Param("createdBefore") Instant createdBefore,
                                       @Param("retryBefore") Instant retryBefore,
                                       Pageable pageable);
}