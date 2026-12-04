package com.echcherqaoui.orderflow.order.service;

import com.echcherqaoui.orderflow.order.messaging.outbox.OutboxWriter;
import com.echcherqaoui.orderflow.order.model.Order;
import com.echcherqaoui.orderflow.order.model.enums.CancellationReason;
import com.echcherqaoui.orderflow.order.model.enums.OrderStatus;
import com.echcherqaoui.orderflow.order.model.enums.SagaStep;
import com.echcherqaoui.orderflow.order.repository.OrderRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderExpiryServiceTest {

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private OutboxWriter outboxWriter;

    @InjectMocks
    private OrderExpiryService orderExpiryService;

    @Test
    @DisplayName("no expirable orders returns 0 and does not publish outbox commands")
    void requestPaymentCancellations_noExpirableOrders_returnsZero() {
        Instant createdBefore = Instant.now().minus(10, ChronoUnit.MINUTES);
        Instant retryBefore = Instant.now().minus(5, ChronoUnit.MINUTES);
        int batchSize = 50;

        when(orderRepository.findExpirableForUpdate(
              OrderStatus.PENDING,
              SagaStep.PAYMENT_SESSION_ACTIVE,
              createdBefore,
              retryBefore,
              PageRequest.ofSize(batchSize)
        )).thenReturn(List.of());

        int count = orderExpiryService.requestPaymentCancellations(createdBefore, retryBefore, batchSize);

        assertThat(count).isZero();
        verifyNoInteractions(outboxWriter);
    }

    @Test
    @DisplayName("expirable orders set cancelRequestedAt and PAYMENT_TIMEOUT and publish cancel commands")
    void requestPaymentCancellations_expirableOrders_updatesOrdersAndPublishesCommands() {
        Instant createdBefore = Instant.now().minus(10, ChronoUnit.MINUTES);
        Instant retryBefore = Instant.now().minus(5, ChronoUnit.MINUTES);
        Instant beforeCall = Instant.now();

        Order order1 = new Order()
              .setId(UUID.randomUUID())
              .setStatus(OrderStatus.PENDING)
              .setCurrentSagaStep(SagaStep.PAYMENT_SESSION_ACTIVE)
              .setPaymentIntentId("pi_111");

        Order order2 = new Order()
              .setId(UUID.randomUUID())
              .setStatus(OrderStatus.PENDING)
              .setCurrentSagaStep(SagaStep.PAYMENT_SESSION_ACTIVE)
              .setPaymentIntentId("pi_222");

        when(orderRepository.findExpirableForUpdate(
              OrderStatus.PENDING,
              SagaStep.PAYMENT_SESSION_ACTIVE,
              createdBefore,
              retryBefore,
              PageRequest.ofSize(2)
        )).thenReturn(List.of(order1, order2));

        int count = orderExpiryService.requestPaymentCancellations(createdBefore, retryBefore, 2);

        assertThat(count).isEqualTo(2);

        assertThat(order1.getCancelRequestedAt()).isNotNull().isAfterOrEqualTo(beforeCall);
        assertThat(order1.getCancellationReason()).isEqualTo(CancellationReason.PAYMENT_TIMEOUT);

        assertThat(order2.getCancelRequestedAt()).isNotNull().isAfterOrEqualTo(beforeCall);
        assertThat(order2.getCancellationReason()).isEqualTo(CancellationReason.PAYMENT_TIMEOUT);

        verify(outboxWriter).publishCancelPaymentCommand(
              eq(order1.getId()),
              eq(null),
              eq("pi_111"),
              eq(CancellationReason.PAYMENT_TIMEOUT.name())
        );
        verify(outboxWriter).publishCancelPaymentCommand(
              eq(order2.getId()),
              eq(null),
              eq("pi_222"),
              eq(CancellationReason.PAYMENT_TIMEOUT.name())
        );
    }
}