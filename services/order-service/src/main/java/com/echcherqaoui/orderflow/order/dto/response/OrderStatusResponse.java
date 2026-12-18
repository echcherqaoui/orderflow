package com.echcherqaoui.orderflow.order.dto.response;

import com.echcherqaoui.orderflow.order.model.Order;
import com.echcherqaoui.orderflow.order.model.enums.ClaimState;
import com.echcherqaoui.orderflow.order.model.enums.OrderStatus;

import java.util.List;
import java.util.UUID;

public record OrderStatusResponse(UUID orderId,
                                  OrderStatus status,
                                  List<ItemState> items) {

    public record ItemState(UUID itemId, ClaimState claimState) {
    }

    public static @lombok.NonNull OrderStatusResponse from(@lombok.NonNull Order o) {
        List<ItemState> itemStates = o.getItems().stream()
              .map(i -> new ItemState(i.getItemId(), i.getClaimState()))
              .toList();

        return new OrderStatusResponse(
              o.getId(),
              o.getStatus(),
              itemStates
        );
    }
}