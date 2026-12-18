package com.echcherqaoui.orderflow.order.controller;

import com.echcherqaoui.orderflow.inventory.grpc.InventoryServiceGrpc;
import com.echcherqaoui.orderflow.inventory.grpc.ReserveInventoryRequest;
import com.echcherqaoui.orderflow.inventory.grpc.ReserveInventoryResponse;
import com.echcherqaoui.orderflow.order.dto.request.CreateOrderRequest;
import com.echcherqaoui.orderflow.order.model.Order;
import com.echcherqaoui.orderflow.order.model.OrderItem;
import com.echcherqaoui.orderflow.order.model.OrderSagaHistory;
import com.echcherqaoui.orderflow.order.model.enums.OrderStatus;
import com.echcherqaoui.orderflow.order.model.enums.SagaStep;
import com.echcherqaoui.orderflow.order.model.enums.SagaStepStatus;
import com.echcherqaoui.orderflow.order.repository.OrderRepository;
import com.echcherqaoui.orderflow.order.repository.OrderSagaHistoryRepository;
import com.echcherqaoui.orderflow.order.support.WithPostgres;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import jakarta.persistence.EntityManager;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles
class OrderControllerIT implements WithPostgres {

    private static final String IN_PROCESS_SERVER_NAME = "test-inventory-service-controller";

    private static BiConsumer<ReserveInventoryRequest, StreamObserver<ReserveInventoryResponse>> handler;

    private static Server inventoryServer;

    @BeforeAll
    static void startInventoryServer() throws IOException {
        inventoryServer = InProcessServerBuilder.forName(IN_PROCESS_SERVER_NAME)
              .directExecutor()
              .addService(new InventoryServiceGrpc.InventoryServiceImplBase() {
                  @Override
                  public void reserveInventory(ReserveInventoryRequest request,
                                               StreamObserver<ReserveInventoryResponse> responseObserver) {
                      handler.accept(request, responseObserver);
                  }
              }).build()
              .start();
    }

    @AfterAll
    static void stopInventoryServer() {
        inventoryServer.shutdownNow();
    }

    @DynamicPropertySource
    static void overrideInventoryChannel(@NonNull DynamicPropertyRegistry registry) {
        registry.add("spring.grpc.client.channels.inventory-service.address",
              () -> "in-process:" + IN_PROCESS_SERVER_NAME);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OrderSagaHistoryRepository orderSagaHistoryRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private EntityManager entityManager;

    private String userEmail;

    @BeforeEach
    void setUp() {
        // Child tables first: deleteAllInBatch on orders alone can leave order_items behind or violate the FK
        transactionTemplate.executeWithoutResult(status -> {
            entityManager.createNativeQuery("DELETE FROM order_saga_history").executeUpdate();
            entityManager.createNativeQuery("DELETE FROM order_items").executeUpdate();
            entityManager.createNativeQuery("DELETE FROM orders").executeUpdate();
        });
        userEmail = "user-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    }

    private Order persistOrder(String ownerEmail,
                               String cartId,
                               OrderStatus status,
                               SagaStep step,
                               long totalAmountCents,
                               UUID... itemIds) {
        Order order = new Order()
              .setId(UUID.randomUUID())
              .setUserId(ownerEmail)
              .setCartId(cartId)
              .setStatus(status)
              .setCurrentSagaStep(step)
              .setTotalAmountCents(totalAmountCents);

        for (UUID itemId : itemIds) {
            order.addItem(new OrderItem().setItemId(itemId));
        }
        return orderRepository.saveAndFlush(order);
    }

    @Test
    @DisplayName("valid request returns 200 OK with text/event-stream content type")
    void createOrder_validRequest_returns200OkWithEventStream() throws Exception {
        List<UUID> itemIds = List.of(UUID.randomUUID());
        List<String> wireIds = itemIds.stream().map(UUID::toString).toList();
        String cartId = UUID.randomUUID().toString();

        handler = (req, responseObserver) -> {
            responseObserver.onNext(ReserveInventoryResponse.newBuilder()
                  .addAllReservedItemIds(wireIds)
                  .setTotalPriceCents(1999L)
                  .build());
            responseObserver.onCompleted();
        };

        CreateOrderRequest request = new CreateOrderRequest(cartId, userEmail, itemIds);

        mockMvc.perform(post("/api/v1/orders")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(request))
              ).andExpect(request().asyncStarted())
              .andExpect(status().isOk())
              .andExpect(content().contentType(MediaType.TEXT_EVENT_STREAM));
    }

    @Test
    @DisplayName("blank cartId fails DTO validation, returns 400 with validation errors")
    void createOrder_blankCartId_returns400WithValidationErrors() throws Exception {
        CreateOrderRequest invalidRequest =
              new CreateOrderRequest("", userEmail, List.of(UUID.randomUUID()));

        mockMvc.perform(post("/api/v1/orders")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(invalidRequest))
              ).andExpect(status().isBadRequest())
              .andExpect(jsonPath("$.code").isNotEmpty())
              .andExpect(jsonPath("$.validationErrors").isNotEmpty());
    }

    @Test
    @DisplayName("malformed item ID in the request body returns 400 before reaching the service")
    void createOrder_malformedItemId_returns400() throws Exception {
        String body = """
              {"cartId":"%s","userId":"%s","itemIds":["not-a-uuid"]}
              """.formatted(UUID.randomUUID(), userEmail);

        mockMvc.perform(post("/api/v1/orders")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body))
              .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("cartId already processed returns 409 with CART_409 error code")
    void createOrder_cartAlreadyProcessed_returns409() throws Exception {
        List<UUID> itemIds = List.of(UUID.randomUUID());
        List<String> wireIds = itemIds.stream().map(UUID::toString).toList();
        String cartId = UUID.randomUUID().toString();

        handler = (req, responseObserver) -> {
            responseObserver.onNext(ReserveInventoryResponse.newBuilder()
                  .addAllReservedItemIds(wireIds)
                  .setTotalPriceCents(1500L)
                  .build());
            responseObserver.onCompleted();
        };

        CreateOrderRequest request = new CreateOrderRequest(cartId, userEmail, itemIds);

        mockMvc.perform(post("/api/v1/orders")
              .contentType(MediaType.APPLICATION_JSON)
              .content(objectMapper.writeValueAsString(request))
        ).andExpect(request().asyncStarted());

        mockMvc.perform(post("/api/v1/orders")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(request))
              ).andExpect(status().isConflict())
              .andExpect(jsonPath("$.code").value("CART_409"))
              .andExpect(jsonPath("$.message").value("An order has already been processed for cart ID: " + cartId));
    }

    @Test
    @DisplayName("inventory FAILED_PRECONDITION returns 409 with STOCK_409 error code")
    void createOrder_insufficientStock_returns409() throws Exception {
        String cartId = UUID.randomUUID().toString();

        handler = (req, responseObserver) ->
              responseObserver.onError(Status.FAILED_PRECONDITION
                    .withDescription("Out of stock")
                    .asRuntimeException());

        CreateOrderRequest request = new CreateOrderRequest(cartId, userEmail,
              List.of(UUID.randomUUID()));

        mockMvc.perform(post("/api/v1/orders")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(request))
              ).andExpect(status().isConflict())
              .andExpect(jsonPath("$.code").value("STOCK_409"));
    }

    @Test
    @DisplayName("GET /api/v1/orders returns paged summaries for X-User-Id and respects page/size params")
    void getMyOrders_validUserIdAndPageable_returnsPagedSummaries() throws Exception {
        persistOrder(userEmail, "cart-1", OrderStatus.COMPLETED, SagaStep.COMPLETED, 2500L, UUID.randomUUID());
        Order order2 = persistOrder(userEmail, "cart-2", OrderStatus.PENDING, SagaStep.PAYMENT_SESSION_ACTIVE, 4000L, UUID.randomUUID(), UUID.randomUUID());
        persistOrder("other@example.com", "cart-3", OrderStatus.COMPLETED, SagaStep.COMPLETED, 9000L, UUID.randomUUID());

        mockMvc.perform(get("/api/v1/orders")
                    .header("X-User-Id", userEmail)
                    .param("page", "0")
                    .param("size", "1")
                    .param("sort", "totalAmountCents,desc"))
              .andExpect(status().isOk())
              .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
              .andExpect(jsonPath("$.content.length()").value(1))
              .andExpect(jsonPath("$.content[0].id").value(order2.getId().toString()))
              .andExpect(jsonPath("$.content[0].totalAmountCents").value(4000))
              .andExpect(jsonPath("$.content[0].itemCount").value(2))
              .andExpect(jsonPath("$.totalElements").value(2));
    }

    @Test
    @DisplayName("GET /api/v1/orders with invalid email X-User-Id returns 400 Bad Request")
    void getMyOrders_invalidEmailHeader_returns400() throws Exception {
        mockMvc.perform(get("/api/v1/orders")
                    .header("X-User-Id", "invalid-email"))
              .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("GET /api/v1/orders/{id} returns order details for matching X-User-Id")
    void getOrderById_matchingOwner_returns200Ok() throws Exception {
        UUID itemId = UUID.randomUUID();
        Order saved = persistOrder(userEmail, "cart-detail", OrderStatus.PENDING, SagaStep.PAYMENT_SESSION_ACTIVE, 3200L, itemId);

        mockMvc.perform(get("/api/v1/orders/{id}", saved.getId())
                    .header("X-User-Id", userEmail))
              .andExpect(status().isOk())
              .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
              .andExpect(jsonPath("$.id").value(saved.getId().toString()))
              .andExpect(jsonPath("$.totalAmountCents").value(3200));
    }

    @Test
    @DisplayName("GET /api/v1/orders/{id}/history returns saga history entries for matching X-User-Id")
    void getOrderHistory_matchingOwner_returnsHistoryEntries() throws Exception {
        Order saved = persistOrder(userEmail, "cart-history", OrderStatus.COMPLETED, SagaStep.COMPLETED, 5000L, UUID.randomUUID());

        orderSagaHistoryRepository.saveAndFlush(
              new OrderSagaHistory()
                    .setOrderId(saved.getId())
                    .setStep(SagaStep.ORDER_CREATED)
                    .setStatus(SagaStepStatus.COMPLETED)
                    .setTriggerEvent("OrderCreated")
                    .setTriggerEventId(UUID.randomUUID().toString())
                    .setMetadata(Map.of("cartId", "cart-history"))
        );
        orderSagaHistoryRepository.saveAndFlush(
              new OrderSagaHistory()
                    .setOrderId(saved.getId())
                    .setStep(SagaStep.COMPLETED)
                    .setStatus(SagaStepStatus.COMPLETED)
                    .setTriggerEvent("EntitlementGranted")
                    .setTriggerEventId(UUID.randomUUID().toString())
        );

        mockMvc.perform(get("/api/v1/orders/{id}/history", saved.getId())
                    .header("X-User-Id", userEmail))
              .andExpect(status().isOk())
              .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
              .andExpect(jsonPath("$.length()").value(2))
              .andExpect(jsonPath("$[0].step").value("ORDER_CREATED"))
              .andExpect(jsonPath("$[0].status").value("COMPLETED"))
              .andExpect(jsonPath("$[1].step").value("COMPLETED"))
              .andExpect(jsonPath("$[1].status").value("COMPLETED"));
    }
}