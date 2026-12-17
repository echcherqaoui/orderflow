package com.echcherqaoui.orderflow.order.service;

import com.echcherqaoui.orderflow.order.client.InventoryServiceClient;
import com.echcherqaoui.orderflow.order.dto.request.CreateOrderRequest;
import com.echcherqaoui.orderflow.order.events.InventoryConfirmationFailedOrderEvent;
import com.echcherqaoui.orderflow.order.events.InventoryConfirmedOrderEvent;
import com.echcherqaoui.orderflow.order.events.OrderConfirmedEvent;
import com.echcherqaoui.orderflow.order.events.OrderPaymentFailedEvent;
import com.echcherqaoui.orderflow.order.events.OrderPaymentSessionActiveEvent;
import com.echcherqaoui.orderflow.order.events.OrderProvisioningFailedEvent;
import com.echcherqaoui.orderflow.order.events.PaymentRefundFailedOrderEvent;
import com.echcherqaoui.orderflow.order.events.PaymentRefundedOrderEvent;
import com.echcherqaoui.orderflow.order.events.ReservationExtendedOrderEvent;
import com.echcherqaoui.orderflow.order.events.ReservationExtensionFailedOrderEvent;
import com.echcherqaoui.orderflow.order.exception.domain.ItemsAlreadyClaimedException;
import com.echcherqaoui.orderflow.order.exception.domain.ResourceNotFoundException;
import com.echcherqaoui.orderflow.order.messaging.outbox.OutboxWriter;
import com.echcherqaoui.orderflow.order.model.Order;
import com.echcherqaoui.orderflow.order.model.OrderItem;
import com.echcherqaoui.orderflow.order.model.enums.CancellationReason;
import com.echcherqaoui.orderflow.order.model.enums.CompensationOutcome;
import com.echcherqaoui.orderflow.order.model.enums.OrderStatus;
import com.echcherqaoui.orderflow.order.model.enums.SagaStep;
import com.echcherqaoui.orderflow.order.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.echcherqaoui.orderflow.order.exception.code.OrderErrorCode.ORDER_NOT_FOUND;
import static com.echcherqaoui.orderflow.order.model.enums.CancellationReason.PAYMENT_FAILED;
import static com.echcherqaoui.orderflow.order.model.enums.CancellationReason.PAYMENT_TIMEOUT;
import static com.echcherqaoui.orderflow.order.model.enums.CancellationReason.RESERVATION_EXPIRED;
import static com.echcherqaoui.orderflow.order.model.enums.OrderStatus.CANCELLED;
import static com.echcherqaoui.orderflow.order.model.enums.OrderStatus.CANCELLING;
import static com.echcherqaoui.orderflow.order.model.enums.SagaStep.CANCEL_AWAITING_PARALLEL_RESPONSE;
import static com.echcherqaoui.orderflow.order.model.enums.SagaStep.CANCEL_IN_PROGRESS;
import static com.echcherqaoui.orderflow.order.model.enums.SagaStep.CONFIRMING_INVENTORY;
import static com.echcherqaoui.orderflow.order.model.enums.SagaStep.EXTENDING_INVENTORY;
import static com.echcherqaoui.orderflow.order.model.enums.SagaStep.GRANTING_ENTITLEMENT;
import static com.echcherqaoui.orderflow.order.model.enums.SagaStep.INITIALIZING_PAYMENT;
import static com.echcherqaoui.orderflow.order.model.enums.SagaStep.INVENTORY_RESERVED;
import static com.echcherqaoui.orderflow.order.model.enums.SagaStep.MANUAL_FINANCE_INTERVENTION;
import static com.echcherqaoui.orderflow.order.model.enums.SagaStep.PAYMENT_SESSION_ACTIVE;
import static com.echcherqaoui.orderflow.order.model.enums.SagaStep.REFUNDED;
import static com.echcherqaoui.orderflow.order.model.enums.SagaStep.REVERSED;
import static com.echcherqaoui.orderflow.order.model.enums.SagaStep.REVERSING_INVENTORY;
import static com.echcherqaoui.orderflow.order.model.enums.SagaStep.REVERSING_PAYMENT;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrderSagaService {

    private final OrderRepository orderRepository;
    private final SagaStepLogger sagaStepLogger;
    private final OutboxWriter outboxWriter;
    private final ApplicationEventPublisher eventPublisher;

    private static final Set<SagaStep> PARALLEL_STEPS =
          EnumSet.of(CANCEL_IN_PROGRESS, CANCEL_AWAITING_PARALLEL_RESPONSE);

    @lombok.NonNull
    private Order getOrder(UUID orderId) {
        return orderRepository.findById(orderId)
              .orElseThrow(() -> new ResourceNotFoundException(ORDER_NOT_FOUND, orderId));
    }

    private boolean isStaleOrDuplicate(@lombok.NonNull Order order,
                                       SagaStep expectedStep,
                                       String eventName) {

        if (order.getCurrentSagaStep() != expectedStep) {
            log.info(
                  "Ignoring duplicate or stale {} for order {}: current step={} (expected step={})",
                  eventName,
                  order.getId(),
                  order.getCurrentSagaStep(),
                  expectedStep
            );

            return true;
        }

        return false;
    }

    private void initiateInventoryCompensation(UUID orderId,
                                               SagaStep expectedStep,
                                               String triggerEventName,
                                               String reason,
                                               String triggerEventId) {
        Order order = getOrder(orderId);
        if (isStaleOrDuplicate(order, expectedStep, triggerEventName)) return;

        order.setStatus(CANCELLING)
              .setCancellationReason(PAYMENT_FAILED)
              .setCurrentSagaStep(REVERSING_INVENTORY);

        orderRepository.save(order);

        sagaStepLogger.logTransition(
              orderId,
              SagaStepLogger.StepLog.failed(expectedStep, Map.of("reason", reason)),
              SagaStepLogger.StepLog.started(REVERSING_INVENTORY, Map.of("reason", reason)),
              triggerEventName,
              triggerEventId
        );

        outboxWriter.publishReleaseInventoryCommand(orderId, triggerEventId, order.getCartId());
        eventPublisher.publishEvent(new OrderPaymentFailedEvent(orderId, reason));
    }

    private boolean isParallelCompensation(@lombok.NonNull Order order) {
        return PARALLEL_STEPS.contains(order.getCurrentSagaStep());
    }

    private enum CompensationLeg { REFUND, INVENTORY }

    private CompensationOutcome outcomeOf(Order order, CompensationLeg leg) {
        return leg == CompensationLeg.REFUND ? order.getRefundStatus() : order.getInventoryReleaseStatus();
    }

    private void applyParallelOutcome(Order order,
                                      CompensationLeg leg,
                                      CompensationOutcome outcome,
                                      String triggerEvent,
                                      String triggerEventId,
                                      Map<String, Object> details) {
        if (outcomeOf(order, leg) != CompensationOutcome.PENDING) {
            log.info(
                  "Ignoring duplicate {} for order {}: {} leg already {}",
                  triggerEvent,
                  order.getId(),
                  leg,
                  outcomeOf(order, leg)
            );
            return;
        }

        if (leg == CompensationLeg.REFUND)
            order.setRefundStatus(outcome);
        else
            order.setInventoryReleaseStatus(outcome);

        SagaStep from = order.getCurrentSagaStep();
        SagaStepLogger.StepLog legLog = outcome == CompensationOutcome.SUCCESS
              ? SagaStepLogger.StepLog.completed(from, details)
              : SagaStepLogger.StepLog.failed(from, details);

        boolean otherLegPending = order.getRefundStatus() == CompensationOutcome.PENDING
              || order.getInventoryReleaseStatus() == CompensationOutcome.PENDING;

        if (otherLegPending)
            awaitOtherLeg(order, legLog, triggerEvent, triggerEventId);
        else
            finalizeParallelCancellation(order, legLog, triggerEvent, triggerEventId);
    }

    private void awaitOtherLeg(@lombok.NonNull Order order,
                               SagaStepLogger.StepLog legLog,
                               String triggerEvent,
                               String triggerEventId) {
        order.setCurrentSagaStep(CANCEL_AWAITING_PARALLEL_RESPONSE);
        orderRepository.save(order);

        sagaStepLogger.logTransition(
              order.getId(),
              legLog,
              SagaStepLogger.StepLog.started(CANCEL_AWAITING_PARALLEL_RESPONSE, Map.of()),
              triggerEvent,
              triggerEventId
        );
    }

    private void finalizeParallelCancellation(@lombok.NonNull Order order,
                                              SagaStepLogger.StepLog legLog,
                                              String triggerEvent,
                                              String triggerEventId) {
        UUID orderId = order.getId();
        String reason = order.getCancellationReason().name();
        boolean refundFailed = order.getRefundStatus() == CompensationOutcome.FAILED;
        SagaStep finalStep = refundFailed ? MANUAL_FINANCE_INTERVENTION : REVERSED;

        order.setStatus(CANCELLED)
              .setCurrentSagaStep(finalStep);
        order.releaseItems();
        orderRepository.save(order);

        sagaStepLogger.logTransition(
              orderId,
              legLog,
              SagaStepLogger.StepLog.completed(finalStep, Map.of("reason", reason)),
              triggerEvent,
              triggerEventId
        );

        outboxWriter.publishOrderCancelledEvent(orderId, triggerEventId, reason);

        eventPublisher.publishEvent(refundFailed
              ? new PaymentRefundFailedOrderEvent(orderId, reason)
              : new PaymentRefundedOrderEvent(orderId, reason));
    }

    // =========================================================================
    // ORDER CREATION & INITIALIZATION (INITIALIZING_PAYMENT)
    // =========================================================================

    @Transactional
    public void handleOrderReserved(@lombok.NonNull UUID orderId,
                                    @lombok.NonNull CreateOrderRequest request,
                                    InventoryServiceClient.@lombok.NonNull ReservationResult reservation) {

        long totalPriceCents = reservation.totalPriceCents();
        String userId = request.userId();

        Order order = new Order()
              .setId(orderId)
              .setUserId(userId)
              .setCartId(request.cartId())
              .setStatus(OrderStatus.PENDING)
              .setCurrentSagaStep(INITIALIZING_PAYMENT)
              .setTotalAmountCents(totalPriceCents);

        for (UUID itemId : reservation.reservedItemIds())
            order.addItem(new OrderItem().setItemId(itemId));

        try {
            orderRepository.saveAndFlush(order);   // saveAndFlush: the violation must surface here, not at commit
        } catch (DataIntegrityViolationException e) {
            throw new ItemsAlreadyClaimedException(request.itemIds());
        }

        sagaStepLogger.logTransition(
              orderId,
              SagaStepLogger.StepLog.completed(INVENTORY_RESERVED, Map.of("userId", userId)),
              SagaStepLogger.StepLog.started(INITIALIZING_PAYMENT, Map.of("totalPriceCents", totalPriceCents)),
              null,
              null
        );

        outboxWriter.publishChargePaymentCommand(orderId, userId, totalPriceCents);
    }

    @Transactional
    public void handlePaymentInitializationFailed(@lombok.NonNull UUID orderId,
                                                  @lombok.NonNull String failureReason,
                                                  @lombok.NonNull String triggerEventId) {
        // Handle failure during intent creation
        initiateInventoryCompensation(
              orderId,
              INITIALIZING_PAYMENT,
              "PaymentInitializationFailedEvent",
              failureReason,
              triggerEventId
        );
    }

    // =========================================================================
    // RESERVATION EXTENSION (EXTENDING_INVENTORY)
    // =========================================================================

    @Transactional
    public void handlePaymentInitiated(@lombok.NonNull UUID orderId,
                                       @lombok.NonNull String paymentIntentId,
                                       @lombok.NonNull String clientSecret,
                                       @lombok.NonNull String triggerEventId) {
        String triggerEvent = "PaymentInitiatedEvent";
        Order order = getOrder(orderId);

        if (isStaleOrDuplicate(order, INITIALIZING_PAYMENT, triggerEvent)) return;

        order.setPaymentIntentId(paymentIntentId)
              .setCurrentSagaStep(EXTENDING_INVENTORY);
        orderRepository.save(order);

        sagaStepLogger.logTransition(
              orderId,
              SagaStepLogger.StepLog.completed(INITIALIZING_PAYMENT, Map.of("paymentIntentId", paymentIntentId)),
              SagaStepLogger.StepLog.started(EXTENDING_INVENTORY, Map.of("paymentIntentId", paymentIntentId)),
              triggerEvent,
              triggerEventId
        );

        outboxWriter.publishExtendReservationCommand(orderId, triggerEventId, order.getCartId());

        eventPublisher.publishEvent(new OrderPaymentSessionActiveEvent(orderId, paymentIntentId, clientSecret));
    }

    @Transactional
    public void handleReservationExtended(@lombok.NonNull UUID orderId,
                                          @lombok.NonNull String cartId,
                                          @lombok.NonNull Instant newExpiresAt,
                                          @lombok.NonNull String triggerEventId) {
        String triggerEvent = "ReservationExtendedEvent";
        Order order = getOrder(orderId);

        if (isStaleOrDuplicate(order, EXTENDING_INVENTORY, triggerEvent)) return;

        order.setCurrentSagaStep(PAYMENT_SESSION_ACTIVE);
        orderRepository.save(order);

        sagaStepLogger.logTransition(
              orderId,
              SagaStepLogger.StepLog.completed(EXTENDING_INVENTORY, Map.of("cartId", cartId, "newExpiresAt", String.valueOf(newExpiresAt.getEpochSecond()))),
              SagaStepLogger.StepLog.started(PAYMENT_SESSION_ACTIVE, Map.of("cartId", cartId)),
              triggerEvent,
              triggerEventId
        );

        eventPublisher.publishEvent(new ReservationExtendedOrderEvent(orderId, newExpiresAt));
    }

    @Transactional
    public void handleReservationExtensionFailed(@lombok.NonNull UUID orderId,
                                                 String messageId,
                                                 @lombok.NonNull String cartId,
                                                 @lombok.NonNull String reason,
                                                 @lombok.NonNull String triggerEventId) {
        String triggerEvent = "ReservationExtensionFailedEvent";
        Order order = getOrder(orderId);

        if (isStaleOrDuplicate(order, EXTENDING_INVENTORY, triggerEvent)) return;

        order.setStatus(CANCELLING)
              .setCancellationReason(RESERVATION_EXPIRED)
              .setCurrentSagaStep(REVERSING_PAYMENT);
        orderRepository.save(order);

        sagaStepLogger.logTransition(
              orderId,
              SagaStepLogger.StepLog.failed(EXTENDING_INVENTORY, Map.of("reason", reason)),
              SagaStepLogger.StepLog.started(REVERSING_PAYMENT, Map.of("cartId", cartId)),
              triggerEvent,
              triggerEventId
        );

        outboxWriter.publishCancelPaymentCommand(orderId, messageId, order.getPaymentIntentId(), reason);
        eventPublisher.publishEvent(new ReservationExtensionFailedOrderEvent(orderId, reason));
    }

    // =========================================================================
    // PAYMENT CAPTURE (PAYMENT_SESSION_ACTIVE)
    // =========================================================================

    @Transactional
    public void handlePaymentCharged(@lombok.NonNull UUID orderId,
                                     @lombok.NonNull String paymentIntentId,
                                     @lombok.NonNull String triggerEventId) {
        String triggerEvent = "PaymentChargedEvent";

        Order order = getOrder(orderId);
        if (isStaleOrDuplicate(order, PAYMENT_SESSION_ACTIVE, triggerEvent)) return;

        order.setCurrentSagaStep(CONFIRMING_INVENTORY);
        orderRepository.save(order);

        sagaStepLogger.logTransition(
              orderId,
              SagaStepLogger.StepLog.completed(PAYMENT_SESSION_ACTIVE, Map.of("paymentIntentId", paymentIntentId)),
              SagaStepLogger.StepLog.started(CONFIRMING_INVENTORY, Map.of("paymentIntentId", paymentIntentId)),
              triggerEvent,
              triggerEventId
        );

        outboxWriter.publishConfirmReservationCommand(orderId, triggerEventId, order.getCartId());
    }

    @Transactional
    public void handlePaymentFailed(@lombok.NonNull UUID orderId,
                                    @lombok.NonNull String reason,
                                    @lombok.NonNull String triggerEventId) {
        // Handle payment charge failure from active payment state
        initiateInventoryCompensation(
              orderId,
              PAYMENT_SESSION_ACTIVE,
              "PaymentFailedEvent",
              reason,
              triggerEventId
        );
    }

    // =========================================================================
    // INVENTORY CONFIRMATION (CONFIRMING_INVENTORY)
    // =========================================================================

    @Transactional
    public void handleInventoryConfirmationFailed(@lombok.NonNull UUID orderId,
                                                  @lombok.NonNull String reason,
                                                  @lombok.NonNull String triggerEventId) {
        String triggerEvent = "InventoryConfirmationFailedEvent";
        Order order = getOrder(orderId);

        if (isStaleOrDuplicate(order, CONFIRMING_INVENTORY, triggerEvent)) return;

        order.setStatus(CANCELLING)
              .setCancellationReason(RESERVATION_EXPIRED)
              .setCurrentSagaStep(REVERSING_PAYMENT);

        orderRepository.save(order);

        sagaStepLogger.logTransition(
              orderId,
              SagaStepLogger.StepLog.failed(CONFIRMING_INVENTORY, Map.of("reason", reason)),
              SagaStepLogger.StepLog.started(REVERSING_PAYMENT, Map.of("reason", reason)),
              triggerEvent,
              triggerEventId
        );

        outboxWriter.publishRefundPaymentCommand(orderId, triggerEventId, order.getPaymentIntentId(), reason);
        eventPublisher.publishEvent(new InventoryConfirmationFailedOrderEvent(orderId, reason));
    }

    @Transactional
    public void handleInventoryConfirmed(@lombok.NonNull UUID orderId,
                                         @lombok.NonNull String cartId,
                                         @lombok.NonNull String triggerEventId) {
        String triggerEvent = "InventoryConfirmedEvent";
        Order order = getOrder(orderId);
        if (isStaleOrDuplicate(order, CONFIRMING_INVENTORY, triggerEvent)) return;

        order.setCurrentSagaStep(GRANTING_ENTITLEMENT);
        orderRepository.save(order);

        sagaStepLogger.logTransition(
              orderId,
              SagaStepLogger.StepLog.completed(CONFIRMING_INVENTORY, Map.of("cartId", cartId)),
              SagaStepLogger.StepLog.started(GRANTING_ENTITLEMENT, Map.of("userId", order.getUserId())),
              triggerEvent,
              triggerEventId
        );

        outboxWriter.publishGrantEntitlementCommand(
              orderId,
              triggerEventId,
              order.getUserId(),
              order.getItems()
        );

        eventPublisher.publishEvent(new InventoryConfirmedOrderEvent(orderId));
    }

    // =========================================================================
    // COMPENSATION TERMINAL BRANCHES (REVERSING_INVENTORY, REVERSING_PAYMENT)
    // =========================================================================

    @Transactional
    public void handleInventoryReleased(@lombok.NonNull UUID orderId,
                                        @lombok.NonNull String cartId,
                                        @lombok.NonNull String triggerEventId) {
        String triggerEvent = "InventoryReleasedEvent";
        Order order = getOrder(orderId);

        if (isStaleOrDuplicate(order, REVERSING_INVENTORY, triggerEvent)) return;

        order.setStatus(CANCELLED)
              .setCurrentSagaStep(REVERSED);
        order.releaseItems();
        orderRepository.save(order);

        sagaStepLogger.logTransition(
              orderId,
              SagaStepLogger.StepLog.completed(REVERSING_INVENTORY, Map.of("cartId", cartId)),
              SagaStepLogger.StepLog.completed(REVERSED, Map.of("cartId", cartId)),
              triggerEvent,
              triggerEventId
        );

        // Outbox: Publish terminal OrderCancelledEvent for downstream analytics/audit
        outboxWriter.publishOrderCancelledEvent(orderId, triggerEventId, order.getCancellationReason().name());
    }

    @Transactional
    public void handlePaymentCancelled(@lombok.NonNull UUID orderId,
                                       String paymentIntentId,
                                       @lombok.NonNull String triggerEventId) {
        String triggerEvent = "PaymentCancelledEvent";
        Order order = getOrder(orderId);

        // Timeout: the scheduler asked for the cancel while the session was still active.
        boolean timeout = order.getCurrentSagaStep() == PAYMENT_SESSION_ACTIVE;
        SagaStep fromStep = timeout ? PAYMENT_SESSION_ACTIVE : REVERSING_PAYMENT;

        if (!timeout && isStaleOrDuplicate(order, REVERSING_PAYMENT, triggerEvent)) return;

        if (timeout)
            order.setCancellationReason(PAYMENT_TIMEOUT);

        order.setStatus(CANCELLED)
              .setCurrentSagaStep(REVERSED);
        order.releaseItems();
        orderRepository.save(order);

        SagaStepLogger.StepLog from = timeout
              ? SagaStepLogger.StepLog.failed(fromStep, Map.of("reason", PAYMENT_TIMEOUT.name()))
              : SagaStepLogger.StepLog.completed(fromStep, Map.of("paymentIntentId", paymentIntentId != null ? paymentIntentId : "N/A"));

        sagaStepLogger.logTransition(
              orderId,
              from,
              SagaStepLogger.StepLog.completed(REVERSED, Map.of("reason", order.getCancellationReason().name())),
              triggerEvent,
              triggerEventId
        );

        outboxWriter.publishOrderCancelledEvent(orderId, triggerEventId, order.getCancellationReason().name());
    }

    @Transactional
    public void handlePaymentRefunded(@lombok.NonNull UUID orderId,
                                      @lombok.NonNull String paymentIntentId,
                                      @lombok.NonNull String triggerEventId) {
        String triggerEvent = "PaymentRefundedEvent";
        Order order = getOrder(orderId);

        // Parallel compensation (entitlement failure): record the refund leg and join
        if (isParallelCompensation(order)) {
            applyParallelOutcome(
                  order,
                  CompensationLeg.REFUND,
                  CompensationOutcome.SUCCESS,
                  triggerEvent,
                  triggerEventId,
                  Map.of("paymentIntentId", paymentIntentId)
            );
            return;
        }

        // Single-leg compensation (out-of-stock)
        if (isStaleOrDuplicate(order, REVERSING_PAYMENT, triggerEvent)) return;

        order.setStatus(CANCELLED)
              .setCurrentSagaStep(REFUNDED);
        order.releaseItems();
        orderRepository.save(order);

        sagaStepLogger.logTransition(
              orderId,
              SagaStepLogger.StepLog.completed(REVERSING_PAYMENT, Map.of("paymentIntentId", paymentIntentId)),
              SagaStepLogger.StepLog.completed(REFUNDED, Map.of("reason", order.getCancellationReason().name())),
              triggerEvent,
              triggerEventId
        );

        outboxWriter.publishOrderCancelledEvent(orderId, triggerEventId, order.getCancellationReason().name());
        eventPublisher.publishEvent(new PaymentRefundedOrderEvent(orderId, order.getCancellationReason().name()));
    }

    @Transactional
    public void handlePaymentRefundFailed(@lombok.NonNull UUID orderId,
                                          @lombok.NonNull String paymentIntentId,
                                          @lombok.NonNull String reason,
                                          @lombok.NonNull String triggerEventId) {
        String triggerEvent = "PaymentRefundFailedEvent";
        Order order = getOrder(orderId);

        // Parallel compensation (entitlement failure)
        if (isParallelCompensation(order)) {
            applyParallelOutcome(
                  order,
                  CompensationLeg.REFUND,
                  CompensationOutcome.FAILED,
                  triggerEvent,
                  triggerEventId,
                  Map.of("paymentIntentId", paymentIntentId, "reason", reason)
            );
            return;
        }

        // Single-leg compensation (out-of-stock)
        if (isStaleOrDuplicate(order, REVERSING_PAYMENT, triggerEvent)) return;

        order.setStatus(OrderStatus.CANCELLED)
              .setCancellationReason(CancellationReason.REFUND_FAILED)
              .setCurrentSagaStep(SagaStep.MANUAL_INTERVENTION_REQUIRED);
        order.releaseItems();
        orderRepository.save(order);

        sagaStepLogger.logTransition(
              orderId,
              SagaStepLogger.StepLog.failed(REVERSING_PAYMENT, Map.of("paymentIntentId", paymentIntentId, "reason", reason)),
              SagaStepLogger.StepLog.completed(SagaStep.MANUAL_INTERVENTION_REQUIRED, Map.of("reason", reason)),
              triggerEvent,
              triggerEventId
        );

        outboxWriter.publishOrderCancelledEvent(orderId, triggerEventId, order.getCancellationReason().name());
        eventPublisher.publishEvent(new PaymentRefundFailedOrderEvent(orderId, reason));
    }

    // =========================================================================
    // ENTITLEMENT GRANT (GRANTING_ENTITLEMENT -> COMPLETED)
    // =========================================================================

    @Transactional
    public void handleEntitlementGranted(@lombok.NonNull UUID orderId,
                                         @lombok.NonNull String triggerEventId) {
        String triggerEvent = "EntitlementGrantedEvent";

        Order order = getOrder(orderId);
        if (isStaleOrDuplicate(order, GRANTING_ENTITLEMENT, triggerEvent)) return;

        order.setStatus(OrderStatus.COMPLETED)
              .setCurrentSagaStep(SagaStep.COMPLETED);
        order.ownItems();
        orderRepository.save(order);

        sagaStepLogger.logTransition(
              orderId,
              SagaStepLogger.StepLog.completed(GRANTING_ENTITLEMENT, Map.of("userId", order.getUserId())),
              SagaStepLogger.StepLog.completed(SagaStep.COMPLETED, Map.of()),
              triggerEvent,
              triggerEventId
        );

        outboxWriter.publishOrderCompletedEvent(orderId, triggerEventId);
        eventPublisher.publishEvent(new OrderConfirmedEvent(orderId));
    }

    // =========================================================================
    // ENTITLEMENT FAILURE COMPENSATION (GRANTING_ENTITLEMENT -> CANCEL_IN_PROGRESS)
    // =========================================================================
    @Transactional
    public void handleEntitlementGrantFailed(@lombok.NonNull UUID orderId,
                                             @lombok.NonNull String reason,
                                             @lombok.NonNull String triggerEventId) {
        String triggerEvent = "EntitlementGrantFailedEvent";
        Order order = getOrder(orderId);

        if (isStaleOrDuplicate(order, GRANTING_ENTITLEMENT, triggerEvent)) return;

        order.setStatus(OrderStatus.CANCELLING)
              .setCancellationReason(CancellationReason.ENTITLEMENT_FAILED)
              .setInventoryReleaseStatus(CompensationOutcome.PENDING)
              .setRefundStatus(CompensationOutcome.PENDING)
              .setCurrentSagaStep(CANCEL_IN_PROGRESS);

        orderRepository.save(order);

        sagaStepLogger.logTransition(
              orderId,
              SagaStepLogger.StepLog.failed(GRANTING_ENTITLEMENT, Map.of("reason", reason)),
              SagaStepLogger.StepLog.started(CANCEL_IN_PROGRESS, Map.of("reason", reason)),
              triggerEvent,
              triggerEventId
        );

        outboxWriter.publishRefundPaymentCommand(orderId, triggerEventId, order.getPaymentIntentId(), reason);
        outboxWriter.publishRestockInventoryCommand(orderId, triggerEventId, order.getCartId());

        eventPublisher.publishEvent(new OrderProvisioningFailedEvent(orderId, reason));
    }

    @Transactional
    public void handleInventoryRestocked(@lombok.NonNull UUID orderId,
                                         @lombok.NonNull String cartId,
                                         @lombok.NonNull String triggerEventId) {
        String triggerEvent = "InventoryRestockedEvent";
        Order order = getOrder(orderId);

        if (!isParallelCompensation(order)) {
            log.info(
                  "Ignoring duplicate or stale {} for order {}: current step={}",
                  triggerEvent,
                  orderId,
                  order.getCurrentSagaStep()
            );
            return;
        }

        applyParallelOutcome(
              order,
              CompensationLeg.INVENTORY,
              CompensationOutcome.SUCCESS,
              triggerEvent,
              triggerEventId,
              Map.of("cartId", cartId)
        );
    }
}