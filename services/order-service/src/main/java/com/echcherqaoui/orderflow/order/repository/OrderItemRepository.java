package com.echcherqaoui.orderflow.order.repository;

import com.echcherqaoui.orderflow.order.dto.response.ClaimedItemResponse;
import com.echcherqaoui.orderflow.order.model.OrderItem;
import com.echcherqaoui.orderflow.order.model.enums.ClaimState;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface OrderItemRepository extends JpaRepository<OrderItem, UUID> {
    @Query("""
        SELECT oi.itemId
        FROM OrderItem oi
        WHERE oi.userId = :userId
            AND oi.itemId IN :itemIds
            AND oi.claimState <> :excluded
    """)
    List<UUID> findClaimedItemIds(@Param("userId") String userId,
                                  @Param("itemIds") List<UUID> itemIds,
                                  @Param("excluded") ClaimState excluded);

    @Query("""
        SELECT oi.itemId AS itemId,
            oi.claimState AS state,
            oi.order.id AS orderId
        FROM OrderItem oi
        WHERE oi.userId = :userId
             AND oi.claimState <> :excluded
    """)
    List<ClaimedItemResponse> findClaims(@Param("userId") String userId, @Param("excluded") ClaimState excluded);
}