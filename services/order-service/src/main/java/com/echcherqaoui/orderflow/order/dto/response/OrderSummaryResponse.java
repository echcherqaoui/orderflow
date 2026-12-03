package com.echcherqaoui.orderflow.order.dto.response;

import com.echcherqaoui.orderflow.order.model.enums.CancellationReason;
import com.echcherqaoui.orderflow.order.model.enums.OrderStatus;

import java.time.Instant;
import java.util.UUID;

public record OrderSummaryResponse(UUID id,
                                   OrderStatus status,
                                   CancellationReason cancellationReason,
                                   long totalAmountCents,
                                   int itemCount,
                                   Instant createdAt) {}