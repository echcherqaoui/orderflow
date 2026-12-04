package com.echcherqaoui.orderflow.order.service;

import com.echcherqaoui.orderflow.order.model.Order;
import com.echcherqaoui.orderflow.order.model.OrderItem;
import com.echcherqaoui.orderflow.order.model.enums.CancellationReason;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class OrderExpiryServiceIT implements WithPostgres {

    @Autowired
    private OrderExpiryService orderExpiryService;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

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
        Order order = new Order()
              .setId(UUID.randomUUID())
              .setUserId(userEmail)
              .setCartId(cartId)
              .setStatus(status)
              .setCurrentSagaStep(step)
              .setTotalAmountCents(2500L)
              .setPaymentIntentId("pi_" + UUID.randomUUID())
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

    private int countOutboxRowsForAggregate(String aggregateId) {
        Integer count = jdbcTemplate.queryForObject(
              "SELECT COUNT(*) FROM outbox_events WHERE aggregate_id = ?",
              Integer.class,
              aggregateId
        );
        return count != null ? count : 0;
    }

    @Test
    @DisplayName("no expirable orders returns 0 and writes no outbox events")
    void requestPaymentCancellations_noExpirableOrders_returnsZero() {
        Order recent = persistOrderWithCreatedAt(
              "cart-recent",
              OrderStatus.PENDING,
              SagaStep.PAYMENT_SESSION_ACTIVE,
              Instant.now().minus(2, ChronoUnit.MINUTES),
              null
        );

        Instant now = Instant.now();
        int count = orderExpiryService.requestPaymentCancellations(
              now.minus(10, ChronoUnit.MINUTES),
              now.minus(5, ChronoUnit.MINUTES),
              10
        );

        assertThat(count).isZero();
        Order reloaded = orderRepository.findById(recent.getId()).orElseThrow();
        assertThat(reloaded.getCancelRequestedAt()).isNull();
        assertThat(reloaded.getCancellationReason()).isEqualTo(CancellationReason.NONE);
        assertThat(countOutboxRowsForAggregate(recent.getId().toString())).isZero();
    }

    @Test
    @DisplayName("expirable orders update cancelRequestedAt and PAYMENT_TIMEOUT and persist outbox rows within batchSize")
    void requestPaymentCancellations_expirableOrders_updatesOrdersAndWritesOutbox() {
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

        int processed = orderExpiryService.requestPaymentCancellations(
              now.minus(10, ChronoUnit.MINUTES),
              now.minus(5, ChronoUnit.MINUTES),
              2
        );

        assertThat(processed).isEqualTo(2);

        List<Order> batch = List.of(eligible1, eligible2);
        for (Order exp : batch) {
            Order updated = orderRepository.findById(exp.getId()).orElseThrow();
            assertThat(updated.getCancelRequestedAt())
                  .isNotNull()
                  .isAfter(now.minus(1, ChronoUnit.MINUTES));
            assertThat(updated.getCancellationReason()).isEqualTo(CancellationReason.PAYMENT_TIMEOUT);
            assertThat(countOutboxRowsForAggregate(exp.getId().toString())).isEqualTo(1);
        }

        assertThat(orderRepository.findById(eligible3.getId()).orElseThrow().getCancelRequestedAt()).isNull();
        assertThat(countOutboxRowsForAggregate(eligible3.getId().toString())).isZero();

        assertThat(orderRepository.findById(recentRetry.getId()).orElseThrow().getCancelRequestedAt())
              .isEqualTo(recentCancel);
        assertThat(countOutboxRowsForAggregate(recentRetry.getId().toString())).isZero();

        assertThat(orderRepository.findById(completed.getId()).orElseThrow().getCancelRequestedAt()).isNull();
        assertThat(countOutboxRowsForAggregate(completed.getId().toString())).isZero();
    }
}