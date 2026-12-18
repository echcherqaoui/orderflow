package com.echcherqaoui.orderflow.order.dto.response;

import com.echcherqaoui.orderflow.order.model.enums.ClaimState;

import java.util.UUID;

public record ClaimedItemResponse(UUID itemId,
                                  ClaimState state,
                                  UUID orderId) {}