package com.echcherqaoui.orderflow.order.model.enums;

public enum OrderStatus {
    PENDING,
    CANCELLING,
    CANCELLED,
    FAILED,
    COMPLETED;

    public boolean isTerminal() {
        return this == CANCELLED || this == FAILED || this == COMPLETED;
    }
}
