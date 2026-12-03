package com.echcherqaoui.orderflow.order.service;

import com.echcherqaoui.orderflow.order.dto.response.OrderDetailResponse;
import com.echcherqaoui.orderflow.order.dto.response.OrderSummaryResponse;
import com.echcherqaoui.orderflow.order.dto.response.SagaHistoryResponse;
import com.echcherqaoui.orderflow.order.exception.domain.ResourceNotFoundException;
import com.echcherqaoui.orderflow.order.model.Order;
import com.echcherqaoui.orderflow.order.model.OrderItem;
import com.echcherqaoui.orderflow.order.model.OrderSagaHistory;
import com.echcherqaoui.orderflow.order.model.enums.CancellationReason;
import com.echcherqaoui.orderflow.order.model.enums.OrderStatus;
import com.echcherqaoui.orderflow.order.model.enums.SagaStep;
import com.echcherqaoui.orderflow.order.model.enums.SagaStepStatus;
import com.echcherqaoui.orderflow.order.repository.OrderRepository;
import com.echcherqaoui.orderflow.order.repository.OrderSagaHistoryRepository;
import com.echcherqaoui.orderflow.order.support.WithPostgres;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class OrderQueryServiceIT implements WithPostgres {

    @Autowired
    private OrderQueryService orderQueryService;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OrderSagaHistoryRepository historyRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private EntityManager entityManager;

    private String userEmail;

    @BeforeEach
    void setUp() {
        transactionTemplate.executeWithoutResult(status -> {
            entityManager.createNativeQuery("DELETE FROM order_saga_history").executeUpdate();
            entityManager.createNativeQuery("DELETE FROM order_items").executeUpdate();
            entityManager.createNativeQuery("DELETE FROM orders").executeUpdate();
        });
        userEmail = "user-" + UUID.randomUUID() + "@example.com";
    }

    private Order persistOrder(String ownerId,
                               String cartId,
                               OrderStatus status,
                               SagaStep step,
                               CancellationReason reason,
                               long totalAmountCents,
                               int itemCount) {
        Order order = new Order()
              .setId(UUID.randomUUID())
              .setUserId(ownerId)
              .setCartId(cartId)
              .setStatus(status)
              .setCurrentSagaStep(step)
              .setCancellationReason(reason)
              .setTotalAmountCents(totalAmountCents);

        for (int i = 0; i < itemCount; i++) {
            order.addItem(new OrderItem().setItemId(UUID.randomUUID()));
        }
        return orderRepository.saveAndFlush(order);
    }

    @Test
    @DisplayName("findByUser returns paged summaries filtered by userId with item counts")
    void findByUser_matchingUser_returnsPagedSummaries() {
        Order order1 = persistOrder(
              userEmail, "cart-1", OrderStatus.COMPLETED, SagaStep.COMPLETED, CancellationReason.NONE, 3000L, 2
        );
        Order order2 = persistOrder(
              userEmail, "cart-2", OrderStatus.CANCELLED, SagaStep.REVERSED, CancellationReason.PAYMENT_TIMEOUT, 1500L, 1
        );
        persistOrder(
              "other-" + userEmail, "cart-3", OrderStatus.PENDING, SagaStep.PAYMENT_SESSION_ACTIVE, CancellationReason.NONE, 9000L, 3
        );

        Page<OrderSummaryResponse> page = orderQueryService.findByUser(
              userEmail,
              PageRequest.of(0, 1, Sort.by("totalAmountCents").descending())
        );

        assertThat(page.getTotalElements()).isEqualTo(2);
        assertThat(page.getContent()).hasSize(1);
        assertThat(page.getContent().get(0).id()).isEqualTo(order1.getId());
        assertThat(page.getContent().get(0).itemCount()).isEqualTo(2);

        Page<OrderSummaryResponse> secondPage = orderQueryService.findByUser(
              userEmail,
              PageRequest.of(1, 1, Sort.by("totalAmountCents").descending())
        );
        assertThat(secondPage.getContent()).hasSize(1);
        assertThat(secondPage.getContent().get(0).id()).isEqualTo(order2.getId());
    }

    @Test
    @DisplayName("findByIdAndUser returns detail for owner and throws ResourceNotFoundException for other user or missing id")
    void findByIdAndUser_ownerVsNonOwnerOrMissing_behavesAsExpected() {
        Order saved = persistOrder(
              userEmail, "cart-detail", OrderStatus.PENDING, SagaStep.PAYMENT_SESSION_ACTIVE, CancellationReason.NONE, 4200L, 2
        );

        OrderDetailResponse detail = orderQueryService.findByIdAndUser(saved.getId(), userEmail);
        assertThat(detail).isNotNull();
        assertThat(detail.id()).isEqualTo(saved.getId());

        assertThatThrownBy(() -> orderQueryService.findByIdAndUser(saved.getId(), "other@example.com"))
              .isInstanceOf(ResourceNotFoundException.class);

        assertThatThrownBy(() -> orderQueryService.findByIdAndUser(UUID.randomUUID(), userEmail))
              .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("findTimeline returns ordered history entries for owner and throws ResourceNotFoundException otherwise")
    void findTimeline_ownerVsNonOwnerOrMissing_behavesAsExpected() {
        Order saved = persistOrder(
              userEmail, "cart-timeline", OrderStatus.COMPLETED, SagaStep.COMPLETED, CancellationReason.NONE, 5000L, 1
        );

        historyRepository.saveAndFlush(
              new OrderSagaHistory()
                    .setOrderId(saved.getId())
                    .setStep(SagaStep.ORDER_CREATED)
                    .setStatus(SagaStepStatus.COMPLETED)
                    .setTriggerEvent("OrderCreated")
                    .setTriggerEventId(UUID.randomUUID().toString())
                    .setMetadata(Map.of("cartId", "cart-timeline"))
        );
        historyRepository.saveAndFlush(
              new OrderSagaHistory()
                    .setOrderId(saved.getId())
                    .setStep(SagaStep.COMPLETED)
                    .setStatus(SagaStepStatus.COMPLETED)
                    .setTriggerEvent("EntitlementGranted")
                    .setTriggerEventId(UUID.randomUUID().toString())
        );

        List<SagaHistoryResponse> timeline = orderQueryService.findTimeline(saved.getId(), userEmail);
        assertThat(timeline).hasSize(2);
        assertThat(timeline.get(0).step()).isEqualTo(SagaStep.ORDER_CREATED);
        assertThat(timeline.get(1).step()).isEqualTo(SagaStep.COMPLETED);

        assertThatThrownBy(() -> orderQueryService.findTimeline(saved.getId(), "other@example.com"))
              .isInstanceOf(ResourceNotFoundException.class);

        assertThatThrownBy(() -> orderQueryService.findTimeline(UUID.randomUUID(), userEmail))
              .isInstanceOf(ResourceNotFoundException.class);
    }
}