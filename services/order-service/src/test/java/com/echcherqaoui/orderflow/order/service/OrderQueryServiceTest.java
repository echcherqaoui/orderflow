package com.echcherqaoui.orderflow.order.service;

import com.echcherqaoui.orderflow.order.dto.response.OrderDetailResponse;
import com.echcherqaoui.orderflow.order.dto.response.OrderSummaryResponse;
import com.echcherqaoui.orderflow.order.dto.response.SagaHistoryResponse;
import com.echcherqaoui.orderflow.order.exception.code.OrderErrorCode;
import com.echcherqaoui.orderflow.order.exception.domain.ResourceNotFoundException;
import com.echcherqaoui.orderflow.order.model.Order;
import com.echcherqaoui.orderflow.order.model.enums.CancellationReason;
import com.echcherqaoui.orderflow.order.model.enums.OrderStatus;
import com.echcherqaoui.orderflow.order.model.enums.SagaStep;
import com.echcherqaoui.orderflow.order.model.enums.SagaStepStatus;
import com.echcherqaoui.orderflow.order.repository.OrderRepository;
import com.echcherqaoui.orderflow.order.repository.OrderSagaHistoryRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderQueryServiceTest {

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private OrderSagaHistoryRepository historyRepository;

    @InjectMocks
    private OrderQueryService orderQueryService;

    @Test
    @DisplayName("findByUser delegates to repository and returns paged summaries")
    void findByUser_validUserAndPageable_returnsPage() {
        String userId = "user@example.com";
        Pageable pageable = PageRequest.of(0, 20);
        OrderSummaryResponse summary = new OrderSummaryResponse(
              UUID.randomUUID(),
              OrderStatus.PENDING,
              CancellationReason.NONE,
              2500L,
              2,
              Instant.now()
        );
        Page<OrderSummaryResponse> expected = new PageImpl<>(List.of(summary), pageable, 1);

        when(orderRepository.findSummariesByUserId(userId, pageable)).thenReturn(expected);

        Page<OrderSummaryResponse> result = orderQueryService.findByUser(userId, pageable);

        assertThat(result).isSameAs(expected);
        verify(orderRepository).findSummariesByUserId(userId, pageable);
    }

    @Test
    @DisplayName("findByIdAndUser returns mapped detail when order belongs to user")
    void findByIdAndUser_existingOrderForUser_returnsDetail() {
        UUID orderId = UUID.randomUUID();
        String userId = "user@example.com";
        Order order = new Order()
              .setId(orderId)
              .setUserId(userId)
              .setCartId("cart-123")
              .setStatus(OrderStatus.PENDING)
              .setCurrentSagaStep(SagaStep.PAYMENT_SESSION_ACTIVE)
              .setCancellationReason(CancellationReason.NONE)
              .setTotalAmountCents(3000L)
              .setCreatedAt(Instant.now());

        when(orderRepository.findByIdAndUserId(orderId, userId)).thenReturn(Optional.of(order));

        OrderDetailResponse response = orderQueryService.findByIdAndUser(orderId, userId);

        assertThat(response).isNotNull();
        assertThat(response.id()).isEqualTo(orderId);
        verify(orderRepository).findByIdAndUserId(orderId, userId);
    }

    @Test
    @DisplayName("findByIdAndUser throws ResourceNotFoundException when order is missing or owned by another user")
    void findByIdAndUser_missingOrNotOwned_throwsResourceNotFound() {
        UUID orderId = UUID.randomUUID();
        String userId = "user@example.com";

        when(orderRepository.findByIdAndUserId(orderId, userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> orderQueryService.findByIdAndUser(orderId, userId))
              .isInstanceOf(ResourceNotFoundException.class)
              .satisfies(ex -> {
                  ResourceNotFoundException rnf = (ResourceNotFoundException) ex;
                  assertThat(rnf.getErrorCode()).isEqualTo(OrderErrorCode.ORDER_NOT_FOUND);
              });
    }

    @Test
    @DisplayName("findTimeline returns history entries when order exists for user")
    void findTimeline_existingOrderForUser_returnsTimeline() {
        UUID orderId = UUID.randomUUID();
        String userId = "user@example.com";
        List<SagaHistoryResponse> timeline = List.of(
              new SagaHistoryResponse(SagaStep.ORDER_CREATED, SagaStepStatus.COMPLETED, Instant.now())
        );

        when(orderRepository.existsByIdAndUserId(orderId, userId)).thenReturn(true);
        when(historyRepository.findTimeline(orderId)).thenReturn(timeline);

        List<SagaHistoryResponse> result = orderQueryService.findTimeline(orderId, userId);

        assertThat(result).isEqualTo(timeline);
        verify(orderRepository).existsByIdAndUserId(orderId, userId);
        verify(historyRepository).findTimeline(orderId);
    }

    @Test
    @DisplayName("findTimeline throws ResourceNotFoundException and skips history lookup when order is not found for user")
    void findTimeline_missingOrNotOwned_throwsAndSkipsHistory() {
        UUID orderId = UUID.randomUUID();
        String userId = "user@example.com";

        when(orderRepository.existsByIdAndUserId(orderId, userId)).thenReturn(false);

        assertThatThrownBy(() -> orderQueryService.findTimeline(orderId, userId))
              .isInstanceOf(ResourceNotFoundException.class)
              .satisfies(ex -> {
                  ResourceNotFoundException rnf = (ResourceNotFoundException) ex;
                  assertThat(rnf.getErrorCode()).isEqualTo(OrderErrorCode.ORDER_NOT_FOUND);
              });

        verifyNoInteractions(historyRepository);
    }
}