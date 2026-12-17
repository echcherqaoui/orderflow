package com.echcherqaoui.orderflow.order.service;

import com.echcherqaoui.orderflow.order.messaging.outbox.OutboxWriter;
import com.echcherqaoui.orderflow.order.model.Order;
import com.echcherqaoui.orderflow.order.model.enums.CancellationReason;
import com.echcherqaoui.orderflow.order.model.enums.OrderStatus;
import com.echcherqaoui.orderflow.order.model.enums.SagaStep;
import com.echcherqaoui.orderflow.order.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

import static com.echcherqaoui.orderflow.order.model.enums.CancellationReason.PAYMENT_TIMEOUT;

@Service
@RequiredArgsConstructor
public class OrderExpiryService {

    private final OrderRepository orderRepository;
    private final OutboxWriter outboxWriter;

    @Transactional
    public int requestPaymentCancellations(Instant createdBefore,
                                           Instant retryBefore,
                                           int batchSize) {
        List<Order> orders = orderRepository.findExpirableForUpdate(
              OrderStatus.PENDING,
              SagaStep.PAYMENT_SESSION_ACTIVE,
              createdBefore,
              retryBefore,
              PageRequest.ofSize(batchSize)
        );

        Instant now = Instant.now();

        for (Order order : orders) {
            order.setCancelRequestedAt(now)
                  .setCancellationReason(PAYMENT_TIMEOUT);

            // paymentIntentId is always set at PAYMENT_SESSION_ACTIVE
            outboxWriter.publishCancelPaymentCommand(
                  order.getId(),
                  null,
                  order.getPaymentIntentId(),
                  CancellationReason.PAYMENT_TIMEOUT.name()
            );
        }

        return orders.size(); // dirty checking flushes cancelRequestedAt
    }
}