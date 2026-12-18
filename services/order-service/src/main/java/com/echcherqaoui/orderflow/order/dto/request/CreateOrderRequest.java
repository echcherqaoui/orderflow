package com.echcherqaoui.orderflow.order.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.UUID;

/**
 * userId is the email-shaped identifier (see Order.userId doc comment on the userEmail -> userId rename).
 */
public record CreateOrderRequest(@NotBlank String cartId,
                                 @NotBlank @Email String userId,
                                 @NotEmpty List<@NotNull UUID> itemIds) {
}
