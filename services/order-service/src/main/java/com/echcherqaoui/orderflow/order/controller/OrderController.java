package com.echcherqaoui.orderflow.order.controller;

import com.echcherqaoui.orderflow.order.dto.request.CreateOrderRequest;
import com.echcherqaoui.orderflow.order.dto.response.OrderDetailResponse;
import com.echcherqaoui.orderflow.order.dto.response.OrderSummaryResponse;
import com.echcherqaoui.orderflow.order.dto.response.SagaHistoryResponse;
import com.echcherqaoui.orderflow.order.service.OrderQueryService;
import com.echcherqaoui.orderflow.order.service.OrderService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.data.web.PagedModel;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.UUID;

import static org.springframework.data.domain.Sort.Direction.DESC;
import static org.springframework.http.HttpStatus.OK;
import static org.springframework.http.MediaType.TEXT_EVENT_STREAM_VALUE;

@RestController
@RequestMapping("${api.base-path}/orders")
@RequiredArgsConstructor
@Validated
public class OrderController {

    private final OrderService orderService;
    private final OrderQueryService orderQueryService;

    @PostMapping(produces = TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> createOrder(@Valid @RequestBody CreateOrderRequest request) {
        return ResponseEntity
              .status(OK)
              .body(orderService.createOrder(request));
    }

    @GetMapping
    public PagedModel<OrderSummaryResponse> getMyOrders(@RequestHeader("X-User-Id") @Email String userId,
                                                        @PageableDefault(size = 20, sort = "createdAt", direction = DESC) Pageable pageable) {
        return new PagedModel<>(orderQueryService.findByUser(userId, pageable));
    }

    @GetMapping("/{id}")
    public OrderDetailResponse get(@PathVariable("id") UUID id,
                                   @RequestHeader("X-User-Id")
                                   @Email String userId) {
        return orderQueryService.findByIdAndUser(id, userId);
    }

    @GetMapping("/{id}/history")
    public List<SagaHistoryResponse> history(@PathVariable("id")  UUID id,
                                             @RequestHeader("X-User-Id") @Email String userId) {
        return orderQueryService.findTimeline(id, userId);
    }

    @GetMapping(value = "/{orderId}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@PathVariable("orderId") UUID orderId) {
        return orderService.attach(orderId);
    }
}
