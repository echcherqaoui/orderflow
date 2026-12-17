package com.echcherqaoui.orderflow.order.client;

import java.util.List;
import java.util.UUID;

public interface InventoryServiceClient {
    record ReservationResult(List<UUID> reservedItemIds, long totalPriceCents) {}

    ReservationResult reserveInventory(String cartId, List<UUID> itemIds);
}