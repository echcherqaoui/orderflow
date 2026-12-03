package com.echcherqaoui.orderflow.order.dto.response;

import com.echcherqaoui.orderflow.order.model.Order;
import com.echcherqaoui.orderflow.order.model.OrderItem;
import com.echcherqaoui.orderflow.order.model.enums.CancellationReason;
import com.echcherqaoui.orderflow.order.model.enums.CompensationOutcome;
import com.echcherqaoui.orderflow.order.model.enums.OrderStatus;
import com.echcherqaoui.orderflow.order.model.enums.SagaStep;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OrderDetailResponse(UUID id,
                                  OrderStatus status,
                                  SagaStep currentSagaStep,
                                  CancellationReason cancellationReason,
                                  CompensationOutcome refundStatus,
                                  CompensationOutcome inventoryReleaseStatus,
                                  long totalAmountCents,
                                  List<UUID> itemIds,
                                  Instant createdAt,
                                  Instant updatedAt) {

    @lombok.NonNull
    public static OrderDetailResponse fromEntity(@lombok.NonNull Order order) {
        List<UUID> itemsId = order.getItems().stream()
              .map(OrderItem::getItemId)
              .toList();

        return new OrderDetailResponse(
              order.getId(),
              order.getStatus(),
              order.getCurrentSagaStep(),
              order.getCancellationReason(),
              order.getRefundStatus(),
              order.getInventoryReleaseStatus(),
              order.getTotalAmountCents(),
              itemsId,
              order.getCreatedAt(),
              order.getUpdatedAt()
        );
    }
}