package com.echcherqaoui.orderflow.order.service;

import com.echcherqaoui.orderflow.order.client.InventoryServiceClient;
import com.echcherqaoui.orderflow.order.dto.request.CreateOrderRequest;
import com.echcherqaoui.orderflow.order.dto.response.OrderStatusResponse;
import com.echcherqaoui.orderflow.order.exception.domain.CartAlreadyProcessedException;
import com.echcherqaoui.orderflow.order.exception.domain.ResourceNotFoundException;
import com.echcherqaoui.orderflow.order.model.Order;
import com.echcherqaoui.orderflow.order.repository.OrderRepository;
import com.echcherqaoui.orderflow.order.sse.SseEmitterRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;

import static com.echcherqaoui.orderflow.order.exception.code.OrderErrorCode.ORDER_NOT_FOUND;


/**
 * gRPC reservation happens synchronously OUTSIDE any DB transaction
 */
@Service
@RequiredArgsConstructor
public class OrderService {

    private final OrderRepository orderRepository;
    private final InventoryServiceClient inventoryServiceClient;
    private final OrderSagaService orderSagaService;
    private final ClaimService claimService;
    private final SseEmitterRegistry emitterRegistry;

    public SseEmitter createOrder(@lombok.NonNull CreateOrderRequest request) {
        if (orderRepository.existsByCartId(request.cartId()))
            throw new CartAlreadyProcessedException(request.cartId());

        claimService.assertNoneClaimed(request.userId(), request.itemIds());

        InventoryServiceClient.ReservationResult reservation =
                inventoryServiceClient.reserveInventory(request.cartId(), request.itemIds());

        UUID orderId = UUID.randomUUID();
        SseEmitter emitter = emitterRegistry.register(orderId);

        try {
            orderSagaService.handleOrderReserved(orderId, request, reservation);  // committed here
            emitterRegistry.sendAndKeepOpen(
                  orderId,
                  Map.of("status", "ORDER_CREATED", "orderId", orderId)
            );

            return emitter;
        } catch (DataIntegrityViolationException e) {
            emitterRegistry.remove(orderId);
            throw new CartAlreadyProcessedException(request.cartId());
        } catch (Exception e) {
            emitterRegistry.remove(orderId);
            throw e;
        }
    }

    public SseEmitter attach(UUID orderId) {
        Order order = orderRepository.findWithItemsById(orderId)
              .orElseThrow(() -> new ResourceNotFoundException(ORDER_NOT_FOUND, orderId));

        SseEmitter emitter = emitterRegistry.register(orderId);   // register BEFORE snapshot
        try {
            emitter.send(SseEmitter.event()
                  .name("SNAPSHOT")
                  .data(OrderStatusResponse.from(order)));
            if (order.getStatus().isTerminal())
                emitter.complete();
        } catch (IOException e) {
            emitter.completeWithError(e);
        }
        return emitter;
    }
}