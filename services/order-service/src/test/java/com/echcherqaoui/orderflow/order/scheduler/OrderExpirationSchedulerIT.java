package com.echcherqaoui.orderflow.order.scheduler;

import com.echcherqaoui.orderflow.order.model.Order;
import com.echcherqaoui.orderflow.order.model.OrderItem;
import com.echcherqaoui.orderflow.order.model.enums.OrderStatus;
import com.echcherqaoui.orderflow.order.model.enums.SagaStep;
import com.echcherqaoui.orderflow.order.repository.OrderRepository;
import com.echcherqaoui.orderflow.order.support.WithPostgres;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {
      "orderflow.expiration.checkout-window=PT10M",
      "orderflow.expiration.retry-interval=PT5M",
      "orderflow.expiration.batch-size=2"
})
class OrderExpirationSchedulerIT implements WithPostgres {

    @Autowired
    private OrderExpirationScheduler scheduler;

    @Autowired
    private OrderRepository orderRepository;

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

    private Order persistOrderWithCreatedAt(String cartId,
                                            OrderStatus status,
                                            SagaStep step,
                                            Instant createdAt,
                                            Instant cancelRequestedAt) {
        return persistOrderWithCreatedAt(
              cartId,
              status,
              step,
              createdAt,
              cancelRequestedAt,
              "pi_" + UUID.randomUUID()
        );
    }

    private Order persistOrderWithCreatedAt(String cartId,
                                            OrderStatus status,
                                            SagaStep step,
                                            Instant createdAt,
                                            Instant cancelRequestedAt,
                                            String paymentIntentId) {
        Order order = new Order()
              .setId(UUID.randomUUID())
              .setUserId(userEmail)
              .setCartId(cartId)
              .setStatus(status)
              .setCurrentSagaStep(step)
              .setTotalAmountCents(2000L)
              .setPaymentIntentId(paymentIntentId)
              .setCancelRequestedAt(cancelRequestedAt);
        order.addItem(new OrderItem().setItemId(UUID.randomUUID()));

        Order saved = orderRepository.saveAndFlush(order);

        transactionTemplate.executeWithoutResult(statusTx ->
              entityManager.createNativeQuery("UPDATE orders SET created_at = :createdAt WHERE id = :id")
                    .setParameter("createdAt", createdAt)
                    .setParameter("id", saved.getId())
                    .executeUpdate()
        );

        return orderRepository.findById(saved.getId()).orElseThrow();
    }

    @Test
    @DisplayName("no expirable orders leaves cancelRequestedAt untouched")
    void requestExpiredPaymentCancellations_noExpirableOrders_noChange() {
        Order recentPending = persistOrderWithCreatedAt(
              "cart-recent",
              OrderStatus.PENDING,
              SagaStep.PAYMENT_SESSION_ACTIVE,
              Instant.now().minus(2, ChronoUnit.MINUTES),
              null
        );

        scheduler.requestExpiredPaymentCancellations();

        Order reloaded = orderRepository.findById(recentPending.getId()).orElseThrow();
        assertThat(reloaded.getCancelRequestedAt()).isNull();
        assertThat(reloaded.getStatus()).isEqualTo(OrderStatus.PENDING);
    }

    @Test
    @DisplayName("expired pending orders get cancelRequestedAt set across batches while non-eligible orders are skipped")
    void requestExpiredPaymentCancellations_expiredOrders_updatesCancelRequestedAtAcrossBatches() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Instant oldCreatedAt = now.minus(20, ChronoUnit.MINUTES);
        Instant staleCancel = now.minus(10, ChronoUnit.MINUTES);
        Instant recentCancel = now.minus(1, ChronoUnit.MINUTES);

        Order eligible1 = persistOrderWithCreatedAt(
              "cart-elig-1", OrderStatus.PENDING, SagaStep.PAYMENT_SESSION_ACTIVE, oldCreatedAt, null
        );
        Order eligible2 = persistOrderWithCreatedAt(
              "cart-elig-2", OrderStatus.PENDING, SagaStep.PAYMENT_SESSION_ACTIVE, oldCreatedAt, staleCancel
        );
        Order eligible3 = persistOrderWithCreatedAt(
              "cart-elig-3", OrderStatus.PENDING, SagaStep.PAYMENT_SESSION_ACTIVE, oldCreatedAt, null
        );
        Order recentRetry = persistOrderWithCreatedAt(
              "cart-recent-retry", OrderStatus.PENDING, SagaStep.PAYMENT_SESSION_ACTIVE, oldCreatedAt, recentCancel
        );
        Order completed = persistOrderWithCreatedAt(
              "cart-completed", OrderStatus.COMPLETED, SagaStep.COMPLETED, oldCreatedAt, null
        );

        scheduler.requestExpiredPaymentCancellations();

        List<UUID> updatedIds = List.of(eligible1.getId(), eligible2.getId(), eligible3.getId());
        for (UUID id : updatedIds) {
            Order updated = orderRepository.findById(id).orElseThrow();
            assertThat(updated.getCancelRequestedAt())
                  .isNotNull()
                  .isAfter(now.minus(1, ChronoUnit.MINUTES));
        }

        assertThat(orderRepository.findById(recentRetry.getId()).orElseThrow().getCancelRequestedAt())
              .isEqualTo(recentCancel);
        assertThat(orderRepository.findById(completed.getId()).orElseThrow().getCancelRequestedAt())
              .isNull();
    }
}