package com.echcherqaoui.orderflow.order.controller;

import com.echcherqaoui.orderflow.order.dto.request.CreateOrderRequest;
import com.echcherqaoui.orderflow.order.dto.response.OrderDetailResponse;
import com.echcherqaoui.orderflow.order.dto.response.OrderSummaryResponse;
import com.echcherqaoui.orderflow.order.dto.response.SagaHistoryResponse;
import com.echcherqaoui.orderflow.order.service.OrderQueryService;
import com.echcherqaoui.orderflow.order.service.OrderService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.data.web.PagedModel;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class OrderControllerTest {

    @Mock
    private OrderService orderService;

    @Mock
    private OrderQueryService orderQueryService;

    @InjectMocks
    private OrderController orderController;

    @Captor
    private ArgumentCaptor<CreateOrderRequest> requestCaptor;

    @Captor
    private ArgumentCaptor<Pageable> pageableCaptor;

    private MockMvc mockMvc;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private final String validCartId = "cart-123";
    private final String validUserId = "user@example.com";
    private final List<UUID> validItemIds = List.of(UUID.randomUUID(), UUID.randomUUID());

    @BeforeEach
    void setUp() {
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();

        mockMvc = MockMvcBuilders.standaloneSetup(orderController)
              .addPlaceholderValue("api.base-path", "/api/v1")
              .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
              .setValidator(validator)
              .build();
    }

    @Nested
    @DisplayName("createOrder()")
    class CreateOrder {

        @Test
        @DisplayName("direct method invocation returns 200 OK with SseEmitter body from service")
        void createOrder_directInvocation_returns200OkWithSseEmitter() {
            CreateOrderRequest request = new CreateOrderRequest(validCartId, validUserId, validItemIds);
            SseEmitter expectedEmitter = new SseEmitter();
            given(orderService.createOrder(any(CreateOrderRequest.class))).willReturn(expectedEmitter);

            ResponseEntity<SseEmitter> response = orderController.createOrder(request);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(response.getBody()).isSameAs(expectedEmitter);

            then(orderService).should().createOrder(requestCaptor.capture());
            assertThat(requestCaptor.getValue()).isEqualTo(request);
        }

        @Test
        @DisplayName("valid HTTP payload passes validation, returning 200 OK and text/event-stream media type")
        void createOrder_validPayload_returns200OkAndTextEventStreamMediaType() throws Exception {
            CreateOrderRequest request = new CreateOrderRequest(validCartId, validUserId, validItemIds);
            SseEmitter expectedEmitter = new SseEmitter();
            given(orderService.createOrder(any(CreateOrderRequest.class))).willReturn(expectedEmitter);

            mockMvc.perform(post("/api/v1/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                  .andExpect(status().isOk())
                  .andExpect(content().contentType(MediaType.TEXT_EVENT_STREAM));

            then(orderService).should().createOrder(requestCaptor.capture());
            CreateOrderRequest capturedRequest = requestCaptor.getValue();
            assertThat(capturedRequest.cartId()).isEqualTo(validCartId);
            assertThat(capturedRequest.userId()).isEqualTo(validUserId);
            assertThat(capturedRequest.itemIds()).isEqualTo(validItemIds);
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("invalidRequestProvider")
        @DisplayName("invalid payload violates validation constraints and returns 400 Bad Request")
        void createOrder_invalidPayload_returns400BadRequest(String testName, CreateOrderRequest invalidRequest) throws Exception {
            mockMvc.perform(post("/api/v1/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidRequest)))
                  .andExpect(status().isBadRequest());

            verifyNoInteractions(orderService);
        }

        private static Stream<Arguments> invalidRequestProvider() {
            return Stream.of(
                  Arguments.of("blank cartId", new CreateOrderRequest("", "user@example.com", List.of(UUID.randomUUID()))),
                  Arguments.of("null cartId", new CreateOrderRequest(null, "user@example.com", List.of(UUID.randomUUID()))),
                  Arguments.of("blank userId", new CreateOrderRequest("cart-123", "", List.of(UUID.randomUUID()))),
                  Arguments.of("invalid email structure for userId", new CreateOrderRequest("cart-123", "not-an-email", List.of(UUID.randomUUID()))),
                  Arguments.of("null userId", new CreateOrderRequest("cart-123", null, List.of(UUID.randomUUID()))),
                  Arguments.of("empty itemIds list", new CreateOrderRequest("cart-123", "user@example.com", List.of())),
                  Arguments.of("null itemIds list", new CreateOrderRequest("cart-123", "user@example.com", null)),
                  // List.of rejects nulls, Arrays.asList does not
                  Arguments.of("null element inside itemIds list", new CreateOrderRequest("cart-123", "user@example.com", Arrays.asList(UUID.randomUUID(), null)))
            );
        }

        @Test
        @DisplayName("malformed UUID in itemIds fails deserialization and returns 400 Bad Request")
        void createOrder_malformedItemId_returns400BadRequest() throws Exception {
            String body = """
                  {"cartId":"cart-123","userId":"user@example.com","itemIds":["not-a-uuid"]}
                  """;

            mockMvc.perform(post("/api/v1/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                  .andExpect(status().isBadRequest());

            verifyNoInteractions(orderService);
        }

        @Test
        @DisplayName("service failure propagates exception during execution")
        void createOrder_serviceFails_propagatesException() {
            CreateOrderRequest request = new CreateOrderRequest(validCartId, validUserId, validItemIds);
            RuntimeException serviceException = new RuntimeException("Failed to initialize order creation saga");
            given(orderService.createOrder(any(CreateOrderRequest.class))).willThrow(serviceException);

            assertThatThrownBy(() -> orderController.createOrder(request))
                  .isSameAs(serviceException);

            then(orderService).should().createOrder(any(CreateOrderRequest.class));
        }
    }

    @Nested
    @DisplayName("getMyOrders()")
    class GetMyOrders {

        @Test
        @DisplayName("direct method invocation delegates userId and pageable to OrderQueryService")
        void getMyOrders_directInvocation_returnsPagedModelFromService() {
            Pageable pageable = PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "createdAt"));
            OrderSummaryResponse summary = mock(OrderSummaryResponse.class); // or a real instance
            Page<OrderSummaryResponse> expectedPage = new PageImpl<>(List.of(summary), pageable, 1);
            given(orderQueryService.findByUser(validUserId, pageable)).willReturn(expectedPage);

            PagedModel<OrderSummaryResponse> result = orderController.getMyOrders(validUserId, pageable);

            assertThat(result.getContent()).containsExactly(summary);
            assertThat(result.getMetadata()).isNotNull();
            assertThat(result.getMetadata().totalElements()).isEqualTo(1);
            assertThat(result.getMetadata().size()).isEqualTo(20);
            assertThat(result.getMetadata().number()).isZero();
            then(orderQueryService).should().findByUser(validUserId, pageable);
        }

        @Test
        @DisplayName("GET /api/v1/orders passes X-User-Id and custom pageable params")
        void getMyOrders_validRequest_returns200Ok() throws Exception {
            Pageable expectedPageable = PageRequest.of(1, 5, Sort.by(Sort.Direction.DESC, "createdAt"));
            given(orderQueryService.findByUser(eq(validUserId), any(Pageable.class)))
                  .willReturn(new PageImpl<>(List.of(), expectedPageable, 0));

            mockMvc.perform(get("/api/v1/orders")
                        .header("X-User-Id", validUserId)
                        .param("page", "1")
                        .param("size", "5")
                        .param("sort", "createdAt,desc"))
                  .andExpect(status().isOk());

            then(orderQueryService).should().findByUser(eq(validUserId), pageableCaptor.capture());
            Pageable resolved = pageableCaptor.getValue();
            assertThat(resolved.getPageNumber()).isEqualTo(1);
            assertThat(resolved.getPageSize()).isEqualTo(5);
            assertThat(resolved.getSort().getOrderFor("createdAt"))
                  .isNotNull()
                  .extracting(Sort.Order::getDirection)
                  .isEqualTo(Sort.Direction.DESC);
        }

        @Test
        @DisplayName("GET /api/v1/orders with invalid email X-User-Id returns 400 Bad Request")
        void getMyOrders_invalidEmailHeader_returns400BadRequest() throws Exception {
            mockMvc.perform(get("/api/v1/orders")
                        .header("X-User-Id", "not-an-email"))
                  .andExpect(status().isBadRequest());

            verifyNoInteractions(orderQueryService);
        }
    }

    @Nested
    @DisplayName("get()")
    class GetOrderById {

        @Test
        @DisplayName("direct method invocation delegates id and userId to OrderQueryService")
        void get_directInvocation_returnsOrderDetail() {
            UUID orderId = UUID.randomUUID();
            OrderDetailResponse expected = mock(OrderDetailResponse.class);
            given(orderQueryService.findByIdAndUser(orderId, validUserId)).willReturn(expected);

            OrderDetailResponse result = orderController.get(orderId, validUserId);

            assertThat(result).isSameAs(expected);
            then(orderQueryService).should().findByIdAndUser(orderId, validUserId);
        }

        @Test
        @DisplayName("GET /api/v1/orders/{id} delegates path id and X-User-Id header")
        void get_validRequest_returns200Ok() throws Exception {
            UUID orderId = UUID.randomUUID();
            given(orderQueryService.findByIdAndUser(orderId, validUserId))
                  .willReturn(mock(OrderDetailResponse.class));

            mockMvc.perform(get("/api/v1/orders/{id}", orderId)
                        .header("X-User-Id", validUserId))
                  .andExpect(status().isOk());

            then(orderQueryService).should().findByIdAndUser(orderId, validUserId);
        }

        @Test
        @DisplayName("service failure propagates exception on get()")
        void get_serviceFails_propagatesException() {
            UUID orderId = UUID.randomUUID();
            RuntimeException ex = new RuntimeException("Order not found");
            given(orderQueryService.findByIdAndUser(orderId, validUserId)).willThrow(ex);

            assertThatThrownBy(() -> orderController.get(orderId, validUserId))
                  .isSameAs(ex);
        }
    }

    @Nested
    @DisplayName("history()")
    class GetOrderHistory {

        @Test
        @DisplayName("direct method invocation delegates id and userId to OrderQueryService")
        void history_directInvocation_returnsTimeline() {
            UUID orderId = UUID.randomUUID();
            List<SagaHistoryResponse> expected = List.of(mock(SagaHistoryResponse.class));
            given(orderQueryService.findTimeline(orderId, validUserId)).willReturn(expected);

            List<SagaHistoryResponse> result = orderController.history(orderId, validUserId);

            assertThat(result).isSameAs(expected);
            then(orderQueryService).should().findTimeline(orderId, validUserId);
        }

        @Test
        @DisplayName("GET /api/v1/orders/{id}/history returns 200 OK and delegates to service")
        void history_validRequest_returns200Ok() throws Exception {
            UUID orderId = UUID.randomUUID();
            given(orderQueryService.findTimeline(orderId, validUserId)).willReturn(List.of());

            mockMvc.perform(get("/api/v1/orders/{id}/history", orderId)
                        .header("X-User-Id", validUserId))
                  .andExpect(status().isOk());

            then(orderQueryService).should().findTimeline(orderId, validUserId);
        }

        @Test
        @DisplayName("service failure propagates exception on history()")
        void history_serviceFails_propagatesException() {
            UUID orderId = UUID.randomUUID();
            RuntimeException ex = new RuntimeException("History lookup failed");
            given(orderQueryService.findTimeline(orderId, validUserId)).willThrow(ex);

            assertThatThrownBy(() -> orderController.history(orderId, validUserId))
                  .isSameAs(ex);
        }
    }
}