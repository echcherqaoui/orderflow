package com.echcherqaoui.orderflow.inventory.dto.response;

import java.util.UUID;

public record OrderItemDto(UUID id,
                           String name,
                           Long priceCents) {
}