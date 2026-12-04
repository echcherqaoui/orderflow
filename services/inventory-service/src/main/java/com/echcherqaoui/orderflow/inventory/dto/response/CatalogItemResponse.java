package com.echcherqaoui.orderflow.inventory.dto.response;

import com.echcherqaoui.orderflow.inventory.model.Item;

import java.util.UUID;

public record CatalogItemResponse(UUID id,
                                  String name,
                                  long priceCents,
                                  boolean available) {
    @lombok.NonNull
    public static CatalogItemResponse fromEntity(@lombok.NonNull Item item) {
        return new CatalogItemResponse(
              item.getId(),
              item.getName(),
              item.getPriceCents(),
              item.getRemainingUnits() > 0
        );
    }
}