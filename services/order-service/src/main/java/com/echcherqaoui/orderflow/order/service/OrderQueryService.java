package com.echcherqaoui.orderflow.order.service;

import com.echcherqaoui.orderflow.order.dto.response.OrderDetailResponse;
import com.echcherqaoui.orderflow.order.dto.response.OrderSummaryResponse;
import com.echcherqaoui.orderflow.order.dto.response.SagaHistoryResponse;
import com.echcherqaoui.orderflow.order.exception.domain.ResourceNotFoundException;
import com.echcherqaoui.orderflow.order.repository.OrderRepository;
import com.echcherqaoui.orderflow.order.repository.OrderSagaHistoryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static com.echcherqaoui.orderflow.order.exception.code.OrderErrorCode.ORDER_NOT_FOUND;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class OrderQueryService {

    private final OrderRepository orderRepository;
    private final OrderSagaHistoryRepository historyRepository;

    public Page<OrderSummaryResponse> findByUser(String userId, Pageable pageable) {
        return orderRepository.findSummariesByUserId(userId, pageable);
    }

    public OrderDetailResponse findByIdAndUser(UUID orderId,
                                               @lombok.NonNull String userId) {
        return orderRepository.findByIdAndUserId(orderId, userId)
              .map(OrderDetailResponse::fromEntity)
              .orElseThrow(() -> new ResourceNotFoundException(ORDER_NOT_FOUND, orderId));
    }

    public List<SagaHistoryResponse> findTimeline(UUID orderId, String userId) {
        if (!orderRepository.existsByIdAndUserId(orderId, userId))
            throw new ResourceNotFoundException(ORDER_NOT_FOUND, orderId);

        return historyRepository.findTimeline(orderId);
    }
}