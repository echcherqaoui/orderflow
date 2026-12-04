package com.echcherqaoui.orderflow.order.repository;

import com.echcherqaoui.orderflow.order.dto.response.SagaHistoryResponse;
import com.echcherqaoui.orderflow.order.model.OrderSagaHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface OrderSagaHistoryRepository extends JpaRepository<OrderSagaHistory, Long> {

    @Query("""
            SELECT h.step AS step,
                  h.status AS status,
                  h.createdAt AS createdAt
            FROM OrderSagaHistory h
            WHERE h.orderId = :orderId
            ORDER BY h.id
          """)
    List<SagaHistoryResponse> findTimeline(@Param("orderId") UUID orderId);
}