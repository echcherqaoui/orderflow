package com.echcherqaoui.orderflow.order.exception.domain;

import com.echcherqaoui.orderflow.exception.core.BaseCustomException;

import java.util.List;
import java.util.UUID;

import static com.echcherqaoui.orderflow.order.exception.code.OrderErrorCode.ITEMS_ALREADY_CLAIMED;

public class ItemsAlreadyClaimedException extends BaseCustomException {
    public ItemsAlreadyClaimedException(List<UUID> itemIds) {
        super(ITEMS_ALREADY_CLAIMED, itemIds);
    }
}