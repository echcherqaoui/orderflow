package com.echcherqaoui.orderflow.inventory.messaging.outbox;

import com.echcherqaoui.orderflow.common.outbox.model.OutboxEvent;
import com.echcherqaoui.orderflow.common.outbox.repository.OutboxEventRepository;
import com.echcherqaoui.orderflow.common.outbox.tracing.TraceContextProvider;
import com.echcherqaoui.orderflow.contracts.inventory.events.v1.InventoryConfirmationFailedEvent;
import com.echcherqaoui.orderflow.contracts.inventory.events.v1.InventoryConfirmedEvent;
import com.echcherqaoui.orderflow.contracts.inventory.events.v1.InventoryReleasedEvent;
import com.echcherqaoui.orderflow.contracts.inventory.events.v1.InventoryRestockedEvent;
import com.echcherqaoui.orderflow.contracts.inventory.events.v1.ReservationExtendedEvent;
import com.echcherqaoui.orderflow.contracts.inventory.events.v1.ReservationExtensionFailedEvent;
import com.echcherqaoui.orderflow.contracts.inventory.events.v1.StockProvisionRejectedEvent;
import com.echcherqaoui.orderflow.contracts.inventory.events.v1.StockProvisionedEvent;
import com.echcherqaoui.orderflow.security.service.SignatureService;
import com.echcherqaoui.orderflow.util.InstantConverter;
import com.google.protobuf.Message;
import io.confluent.kafka.serializers.protobuf.KafkaProtobufSerializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class OutboxWriterTest {

    private static final String EXPECTED_TOPIC = "orderflow.inventory.events";
    private static final String AGGREGATE_TYPE = "inventory.events";

    private static final String ITEM_EVENTS_TOPIC = "orderflow.inventory.item-events";
    private static final String ITEM_EVENTS_AGGREGATE_TYPE = "inventory.item-events";

    @Mock
    private OutboxEventRepository outboxEventRepository;

    @Mock
    private SignatureService signatureService;

    @Mock
    private KafkaProtobufSerializer<Message> serializer;

    @Mock
    private TraceContextProvider traceContextProvider;

    @InjectMocks
    private OutboxWriter outboxWriter;

    @Captor
    private ArgumentCaptor<OutboxEvent> outboxEventCaptor;

    @Captor
    private ArgumentCaptor<Message> messageCaptor;

    @Captor
    private ArgumentCaptor<String> messageIdCaptor;

    @Captor
    private ArgumentCaptor<String> secondsCaptor;

    private final UUID orderId = UUID.randomUUID();
    private final String causationId = "msg-causation-123";
    private final String cartId = "cart-456";
    private final Instant newExpiresAt = Instant.now().plus(30, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);

    private final String dummyTraceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

    private final String dummySignature = "hmac-signature-67890";
    private final byte[] serializedPayload = new byte[]{0x4, 0x5, 0x6, 0x7};

    @Nested
    @DisplayName("publishReservationExtendedEvent()")
    class PublishReservationExtendedEvent {

        @Test
        @DisplayName("successful invocation creates event, signs metadata with expiration timestamp, and persists outbox event")
        void publishReservationExtendedEvent_success_buildsProtobufSignsAndSavesEvent() {
            given(traceContextProvider.currentTraceparent()).willReturn(dummyTraceparent);
            given(signatureService.sign(any(String[].class))).willReturn(dummySignature);
            given(serializer.serialize(eq(EXPECTED_TOPIC), any(Message.class))).willReturn(serializedPayload);

            outboxWriter.publishReservationExtendedEvent(orderId, causationId, cartId, newExpiresAt);

            long expectedExpiresAtSeconds = InstantConverter.toTimestamp(newExpiresAt).getSeconds();

            then(signatureService).should().sign(
                  messageIdCaptor.capture(),
                  eq(orderId.toString()),
                  secondsCaptor.capture(),
                  eq(cartId),
                  eq(String.valueOf(expectedExpiresAtSeconds))
            );

            String capturedMessageId = messageIdCaptor.getValue();
            long capturedSeconds = Long.parseLong(secondsCaptor.getValue());

            assertThat(capturedMessageId).isNotNull();
            assertThat(UUID.fromString(capturedMessageId)).isNotNull();
            assertThat(capturedSeconds).isGreaterThan(0L);

            then(serializer).should().serialize(eq(EXPECTED_TOPIC), messageCaptor.capture());
            Message capturedMessage = messageCaptor.getValue();
            assertThat(capturedMessage).isInstanceOf(ReservationExtendedEvent.class);

            ReservationExtendedEvent event = (ReservationExtendedEvent) capturedMessage;
            assertThat(event.getCartId()).isEqualTo(cartId);
            assertThat(event.getNewExpiresAt().getSeconds()).isEqualTo(expectedExpiresAtSeconds);
            assertThat(event.getMetadata().getMessageId()).isEqualTo(capturedMessageId);
            assertThat(event.getMetadata().getCorrelationId()).isEqualTo(orderId.toString());
            assertThat(event.getMetadata().getCausationId()).isEqualTo(causationId);
            assertThat(event.getMetadata().getSignature()).isEqualTo(dummySignature);

            then(outboxEventRepository).should().save(outboxEventCaptor.capture());
            OutboxEvent savedEvent = outboxEventCaptor.getValue();

            assertThat(savedEvent.getId()).isNotNull();
            assertThat(savedEvent.getAggregateType()).isEqualTo(AGGREGATE_TYPE);
            assertThat(savedEvent.getAggregateId()).isEqualTo(orderId.toString());
            assertThat(savedEvent.getEventType()).isEqualTo("ReservationExtendedEvent");
            assertThat(savedEvent.getPayload()).isEqualTo(serializedPayload);
            assertThat(savedEvent.getCreatedAt()).isNotNull();
        }

        @Test
        @DisplayName("signature service failure propagates exception and halts serialization and persistence")
        void publishReservationExtendedEvent_signatureFails_propagatesException() {
            RuntimeException signatureException = new RuntimeException("HMAC signing error");
            given(signatureService.sign(any(String[].class))).willThrow(signatureException);

            assertThatThrownBy(() -> outboxWriter.publishReservationExtendedEvent(orderId, causationId, cartId, newExpiresAt))
                  .isSameAs(signatureException);

            verifyNoInteractions(serializer, outboxEventRepository);
        }
    }

    @Nested
    @DisplayName("publishReservationExtensionFailedEvent()")
    class PublishReservationExtensionFailedEvent {

        @Test
        @DisplayName("successful invocation signs command with reason, serializes event, and saves to outbox")
        void publishReservationExtensionFailedEvent_success_buildsProtobufSignsAndSavesEvent() {
            given(traceContextProvider.currentTraceparent()).willReturn(dummyTraceparent);
            given(signatureService.sign(any(String[].class))).willReturn(dummySignature);
            given(serializer.serialize(eq(EXPECTED_TOPIC), any(Message.class))).willReturn(serializedPayload);

            String failureReason = "RESERVATION_NOT_FOUND";
            outboxWriter.publishReservationExtensionFailedEvent(orderId, causationId, cartId, failureReason);

            then(signatureService).should().sign(
                  messageIdCaptor.capture(),
                  eq(orderId.toString()),
                  secondsCaptor.capture(),
                  eq(cartId),
                  eq(failureReason)
            );

            String capturedMessageId = messageIdCaptor.getValue();

            then(serializer).should().serialize(eq(EXPECTED_TOPIC), messageCaptor.capture());
            ReservationExtensionFailedEvent event = (ReservationExtensionFailedEvent) messageCaptor.getValue();

            assertThat(event.getCartId()).isEqualTo(cartId);
            assertThat(event.getReason()).isEqualTo(failureReason);
            assertThat(event.getMetadata().getMessageId()).isEqualTo(capturedMessageId);
            assertThat(event.getMetadata().getCorrelationId()).isEqualTo(orderId.toString());
            assertThat(event.getMetadata().getCausationId()).isEqualTo(causationId);
            assertThat(event.getMetadata().getSignature()).isEqualTo(dummySignature);

            then(outboxEventRepository).should().save(outboxEventCaptor.capture());
            OutboxEvent savedEvent = outboxEventCaptor.getValue();

            assertThat(savedEvent.getAggregateType()).isEqualTo(AGGREGATE_TYPE);
            assertThat(savedEvent.getAggregateId()).isEqualTo(orderId.toString());
            assertThat(savedEvent.getEventType()).isEqualTo("ReservationExtensionFailedEvent");
            assertThat(savedEvent.getPayload()).isEqualTo(serializedPayload);
        }
    }

    @Nested
    @DisplayName("publishInventoryReleasedEvent()")
    class PublishInventoryReleasedEvent {

        @Test
        @DisplayName("successful invocation creates InventoryReleasedEvent, signs metadata, and saves outbox event")
        void publishInventoryReleasedEvent_success_buildsProtobufSignsAndSavesEvent() {
            given(traceContextProvider.currentTraceparent()).willReturn(dummyTraceparent);
            given(signatureService.sign(any(String[].class))).willReturn(dummySignature);
            given(serializer.serialize(eq(EXPECTED_TOPIC), any(Message.class))).willReturn(serializedPayload);

            outboxWriter.publishInventoryReleasedEvent(orderId, causationId, cartId);

            then(signatureService).should().sign(
                  messageIdCaptor.capture(),
                  eq(orderId.toString()),
                  secondsCaptor.capture(),
                  eq(cartId)
            );

            String capturedMessageId = messageIdCaptor.getValue();

            then(serializer).should().serialize(eq(EXPECTED_TOPIC), messageCaptor.capture());
            InventoryReleasedEvent event = (InventoryReleasedEvent) messageCaptor.getValue();

            assertThat(event.getCartId()).isEqualTo(cartId);
            assertThat(event.getMetadata().getMessageId()).isEqualTo(capturedMessageId);
            assertThat(event.getMetadata().getCorrelationId()).isEqualTo(orderId.toString());
            assertThat(event.getMetadata().getCausationId()).isEqualTo(causationId);
            assertThat(event.getMetadata().getSignature()).isEqualTo(dummySignature);

            then(outboxEventRepository).should().save(outboxEventCaptor.capture());
            OutboxEvent savedEvent = outboxEventCaptor.getValue();

            assertThat(savedEvent.getAggregateType()).isEqualTo(AGGREGATE_TYPE);
            assertThat(savedEvent.getAggregateId()).isEqualTo(orderId.toString());
            assertThat(savedEvent.getEventType()).isEqualTo("InventoryReleasedEvent");
            assertThat(savedEvent.getPayload()).isEqualTo(serializedPayload);
        }
    }

    @Nested
    @DisplayName("publishInventoryConfirmedEvent()")
    class PublishInventoryConfirmedEvent {

        @Test
        @DisplayName("successful invocation creates InventoryConfirmedEvent, signs metadata, and saves outbox event")
        void publishInventoryConfirmedEvent_success_buildsProtobufSignsAndSavesEvent() {
            given(traceContextProvider.currentTraceparent()).willReturn(dummyTraceparent);
            given(signatureService.sign(any(String[].class))).willReturn(dummySignature);
            given(serializer.serialize(eq(EXPECTED_TOPIC), any(Message.class))).willReturn(serializedPayload);

            outboxWriter.publishInventoryConfirmedEvent(orderId, cartId, causationId);

            then(signatureService).should().sign(
                  messageIdCaptor.capture(),
                  eq(orderId.toString()),
                  secondsCaptor.capture(),
                  eq(cartId)
            );

            String capturedMessageId = messageIdCaptor.getValue();
            long capturedSeconds = Long.parseLong(secondsCaptor.getValue());

            assertThat(capturedMessageId).isNotNull();
            assertThat(UUID.fromString(capturedMessageId)).isNotNull();
            assertThat(capturedSeconds).isGreaterThan(0L);

            then(serializer).should().serialize(eq(EXPECTED_TOPIC), messageCaptor.capture());
            Message capturedMessage = messageCaptor.getValue();
            assertThat(capturedMessage).isInstanceOf(InventoryConfirmedEvent.class);

            InventoryConfirmedEvent event = (InventoryConfirmedEvent) capturedMessage;
            assertThat(event.getCartId()).isEqualTo(cartId);
            assertThat(event.getOrderId()).isEqualTo(orderId.toString());
            assertThat(event.getMetadata().getMessageId()).isEqualTo(capturedMessageId);
            assertThat(event.getMetadata().getCorrelationId()).isEqualTo(orderId.toString());
            assertThat(event.getMetadata().getCausationId()).isEqualTo(causationId);
            assertThat(event.getMetadata().getSignature()).isEqualTo(dummySignature);

            then(outboxEventRepository).should().save(outboxEventCaptor.capture());
            OutboxEvent savedEvent = outboxEventCaptor.getValue();

            assertThat(savedEvent.getId()).isNotNull();
            assertThat(savedEvent.getAggregateType()).isEqualTo(AGGREGATE_TYPE);
            assertThat(savedEvent.getAggregateId()).isEqualTo(orderId.toString());
            assertThat(savedEvent.getEventType()).isEqualTo("InventoryConfirmedEvent");
            assertThat(savedEvent.getPayload()).isEqualTo(serializedPayload);
            assertThat(savedEvent.getCreatedAt()).isNotNull();
        }

        @Test
        @DisplayName("signature service failure propagates exception and halts serialization and persistence")
        void publishInventoryConfirmedEvent_signatureFails_propagatesException() {
            RuntimeException signatureException = new RuntimeException("HMAC signing error");
            given(signatureService.sign(any(String[].class))).willThrow(signatureException);

            assertThatThrownBy(() -> outboxWriter.publishInventoryConfirmedEvent(orderId, cartId, causationId))
                  .isSameAs(signatureException);

            verifyNoInteractions(serializer, outboxEventRepository);
        }
    }

    @Nested
    @DisplayName("publishInventoryConfirmationFailedEvent()")
    class PublishInventoryConfirmationFailedEvent {

        @Test
        @DisplayName("successful invocation creates InventoryConfirmationFailedEvent, signs metadata with reason, and saves outbox event")
        void publishInventoryConfirmationFailedEvent_success_buildsProtobufSignsAndSavesEvent() {
            given(traceContextProvider.currentTraceparent()).willReturn(dummyTraceparent);
            given(signatureService.sign(any(String[].class))).willReturn(dummySignature);
            given(serializer.serialize(eq(EXPECTED_TOPIC), any(Message.class))).willReturn(serializedPayload);

            String failureReason = "RESERVATION_EXPIRED";
            outboxWriter.publishInventoryConfirmationFailedEvent(orderId, causationId, cartId, failureReason);

            then(signatureService).should().sign(
                  messageIdCaptor.capture(),
                  eq(orderId.toString()),
                  secondsCaptor.capture(),
                  eq(cartId),
                  eq(failureReason)
            );

            String capturedMessageId = messageIdCaptor.getValue();
            long capturedSeconds = Long.parseLong(secondsCaptor.getValue());

            assertThat(capturedMessageId).isNotNull();
            assertThat(UUID.fromString(capturedMessageId)).isNotNull();
            assertThat(capturedSeconds).isGreaterThan(0L);

            then(serializer).should().serialize(eq(EXPECTED_TOPIC), messageCaptor.capture());
            Message capturedMessage = messageCaptor.getValue();
            assertThat(capturedMessage).isInstanceOf(InventoryConfirmationFailedEvent.class);

            InventoryConfirmationFailedEvent event = (InventoryConfirmationFailedEvent) capturedMessage;
            assertThat(event.getCartId()).isEqualTo(cartId);
            assertThat(event.getReason()).isEqualTo(failureReason);
            assertThat(event.getMetadata().getMessageId()).isEqualTo(capturedMessageId);
            assertThat(event.getMetadata().getCorrelationId()).isEqualTo(orderId.toString());
            assertThat(event.getMetadata().getCausationId()).isEqualTo(causationId);
            assertThat(event.getMetadata().getSignature()).isEqualTo(dummySignature);

            then(outboxEventRepository).should().save(outboxEventCaptor.capture());
            OutboxEvent savedEvent = outboxEventCaptor.getValue();

            assertThat(savedEvent.getId()).isNotNull();
            assertThat(savedEvent.getAggregateType()).isEqualTo(AGGREGATE_TYPE);
            assertThat(savedEvent.getAggregateId()).isEqualTo(orderId.toString());
            assertThat(savedEvent.getEventType()).isEqualTo("InventoryConfirmationFailedEvent");
            assertThat(savedEvent.getPayload()).isEqualTo(serializedPayload);
            assertThat(savedEvent.getCreatedAt()).isNotNull();
        }

        @Test
        @DisplayName("signature service failure propagates exception and halts serialization and persistence")
        void publishInventoryConfirmationFailedEvent_signatureFails_propagatesException() {
            RuntimeException signatureException = new RuntimeException("HMAC signing error");
            given(signatureService.sign(any(String[].class))).willThrow(signatureException);

            assertThatThrownBy(() -> outboxWriter.publishInventoryConfirmationFailedEvent(orderId, causationId, cartId, "FAILED"))
                  .isSameAs(signatureException);

            verifyNoInteractions(serializer, outboxEventRepository);
        }
    }

    @Nested
    @DisplayName("publishStockProvisionedEvent()")
    class PublishStockProvisionedEvent {

        @Test
        @DisplayName("successful invocation creates StockProvisionedEvent, signs metadata with quantity, and saves outbox event")
        void publishStockProvisionedEvent_success_buildsProtobufSignsAndSavesEvent() {
            given(traceContextProvider.currentTraceparent()).willReturn(dummyTraceparent);
            given(signatureService.sign(any(String[].class))).willReturn(dummySignature);
            given(serializer.serialize(eq(ITEM_EVENTS_TOPIC), any(Message.class))).willReturn(serializedPayload);

            String itemName = "test-item-xyz";
            int quantity = 42;
            outboxWriter.publishStockProvisionedEvent(causationId, itemName, quantity);

            then(signatureService).should().sign(
                  messageIdCaptor.capture(),
                  eq(itemName),
                  secondsCaptor.capture(),
                  eq(String.valueOf(quantity))
            );

            String capturedMessageId = messageIdCaptor.getValue();
            long capturedSeconds = Long.parseLong(secondsCaptor.getValue());

            assertThat(capturedMessageId).isNotNull();
            assertThat(UUID.fromString(capturedMessageId)).isNotNull();
            assertThat(capturedSeconds).isGreaterThan(0L);

            then(serializer).should().serialize(eq(ITEM_EVENTS_TOPIC), messageCaptor.capture());
            Message capturedMessage = messageCaptor.getValue();
            assertThat(capturedMessage).isInstanceOf(StockProvisionedEvent.class);

            StockProvisionedEvent event = (StockProvisionedEvent) capturedMessage;
            assertThat(event.getItemName()).isEqualTo(itemName);
            assertThat(event.getQuantity()).isEqualTo(quantity);
            assertThat(event.getMetadata().getMessageId()).isEqualTo(capturedMessageId);
            assertThat(event.getMetadata().getCorrelationId()).isEqualTo(itemName);
            assertThat(event.getMetadata().getCausationId()).isEqualTo(causationId);
            assertThat(event.getMetadata().getSignature()).isEqualTo(dummySignature);

            then(outboxEventRepository).should().save(outboxEventCaptor.capture());
            OutboxEvent savedEvent = outboxEventCaptor.getValue();

            assertThat(savedEvent.getId()).isNotNull();
            assertThat(savedEvent.getAggregateType()).isEqualTo(ITEM_EVENTS_AGGREGATE_TYPE);
            assertThat(savedEvent.getAggregateId()).isEqualTo(itemName);
            assertThat(savedEvent.getEventType()).isEqualTo("StockProvisionedEvent");
            assertThat(savedEvent.getPayload()).isEqualTo(serializedPayload);
            assertThat(savedEvent.getCreatedAt()).isNotNull();
        }

        @Test
        @DisplayName("signature service failure propagates exception and halts serialization and persistence")
        void publishStockProvisionedEvent_signatureFails_propagatesException() {
            RuntimeException signatureException = new RuntimeException("HMAC signing error");
            given(signatureService.sign(any(String[].class))).willThrow(signatureException);

            assertThatThrownBy(() -> outboxWriter.publishStockProvisionedEvent(causationId, "item-1", 10))
                  .isSameAs(signatureException);

            verifyNoInteractions(serializer, outboxEventRepository);
        }
    }

    @Nested
    @DisplayName("publishStockProvisionRejectedEvent()")
    class PublishStockProvisionRejectedEvent {

        @Test
        @DisplayName("successful invocation creates StockProvisionRejectedEvent, signs metadata with reason, and saves outbox event")
        void publishStockProvisionRejectedEvent_success_buildsProtobufSignsAndSavesEvent() {
            given(traceContextProvider.currentTraceparent()).willReturn(dummyTraceparent);
            given(signatureService.sign(any(String[].class))).willReturn(dummySignature);
            given(serializer.serialize(eq(ITEM_EVENTS_TOPIC), any(Message.class))).willReturn(serializedPayload);

            String itemName = "test-item-xyz";
            String reason = "PRICE_MISMATCH";
            outboxWriter.publishStockProvisionRejectedEvent(causationId, itemName, reason);

            then(signatureService).should().sign(
                  messageIdCaptor.capture(),
                  eq(itemName),
                  secondsCaptor.capture(),
                  eq(reason)
            );

            String capturedMessageId = messageIdCaptor.getValue();
            long capturedSeconds = Long.parseLong(secondsCaptor.getValue());

            assertThat(capturedMessageId).isNotNull();
            assertThat(UUID.fromString(capturedMessageId)).isNotNull();
            assertThat(capturedSeconds).isGreaterThan(0L);

            then(serializer).should().serialize(eq(ITEM_EVENTS_TOPIC), messageCaptor.capture());
            Message capturedMessage = messageCaptor.getValue();
            assertThat(capturedMessage).isInstanceOf(StockProvisionRejectedEvent.class);

            StockProvisionRejectedEvent event = (StockProvisionRejectedEvent) capturedMessage;
            assertThat(event.getItemName()).isEqualTo(itemName);
            assertThat(event.getReason()).isEqualTo(reason);
            assertThat(event.getMetadata().getMessageId()).isEqualTo(capturedMessageId);
            assertThat(event.getMetadata().getCorrelationId()).isEqualTo(itemName);
            assertThat(event.getMetadata().getCausationId()).isEqualTo(causationId);
            assertThat(event.getMetadata().getSignature()).isEqualTo(dummySignature);

            then(outboxEventRepository).should().save(outboxEventCaptor.capture());
            OutboxEvent savedEvent = outboxEventCaptor.getValue();

            assertThat(savedEvent.getId()).isNotNull();
            assertThat(savedEvent.getAggregateType()).isEqualTo(ITEM_EVENTS_AGGREGATE_TYPE);
            assertThat(savedEvent.getAggregateId()).isEqualTo(itemName);
            assertThat(savedEvent.getEventType()).isEqualTo("StockProvisionRejectedEvent");
            assertThat(savedEvent.getPayload()).isEqualTo(serializedPayload);
            assertThat(savedEvent.getCreatedAt()).isNotNull();
        }

        @Test
        @DisplayName("signature service failure propagates exception and halts serialization and persistence")
        void publishStockProvisionRejectedEvent_signatureFails_propagatesException() {
            RuntimeException signatureException = new RuntimeException("HMAC signing error");
            given(signatureService.sign(any(String[].class))).willThrow(signatureException);

            assertThatThrownBy(() -> outboxWriter.publishStockProvisionRejectedEvent(causationId, "item-1", "REASON"))
                  .isSameAs(signatureException);

            verifyNoInteractions(serializer, outboxEventRepository);
        }
    }

    @Nested
    @DisplayName("publishInventoryRestockedEvent()")
    class PublishInventoryRestockedEvent {

        @Test
        @DisplayName("successful invocation creates InventoryRestockedEvent, signs metadata, and saves outbox event")
        void publishInventoryRestockedEvent_success_buildsProtobufSignsAndSavesEvent() {
            given(traceContextProvider.currentTraceparent()).willReturn(dummyTraceparent);
            given(signatureService.sign(any(String[].class))).willReturn(dummySignature);
            given(serializer.serialize(eq(EXPECTED_TOPIC), any(Message.class))).willReturn(serializedPayload);

            outboxWriter.publishInventoryRestockedEvent(orderId, causationId, cartId);

            then(signatureService).should().sign(
                  messageIdCaptor.capture(),
                  eq(orderId.toString()),
                  secondsCaptor.capture(),
                  eq(cartId)
            );

            String capturedMessageId = messageIdCaptor.getValue();
            long capturedSeconds = Long.parseLong(secondsCaptor.getValue());

            assertThat(capturedMessageId).isNotNull();
            assertThat(UUID.fromString(capturedMessageId)).isNotNull();
            assertThat(capturedSeconds).isGreaterThan(0L);

            then(serializer).should().serialize(eq(EXPECTED_TOPIC), messageCaptor.capture());
            Message capturedMessage = messageCaptor.getValue();
            assertThat(capturedMessage).isInstanceOf(InventoryRestockedEvent.class);

            InventoryRestockedEvent event = (InventoryRestockedEvent) capturedMessage;
            assertThat(event.getCartId()).isEqualTo(cartId);
            assertThat(event.getMetadata().getMessageId()).isEqualTo(capturedMessageId);
            assertThat(event.getMetadata().getCorrelationId()).isEqualTo(orderId.toString());
            assertThat(event.getMetadata().getCausationId()).isEqualTo(causationId);
            assertThat(event.getMetadata().getSignature()).isEqualTo(dummySignature);

            then(outboxEventRepository).should().save(outboxEventCaptor.capture());
            OutboxEvent savedEvent = outboxEventCaptor.getValue();

            assertThat(savedEvent.getId()).isNotNull();
            assertThat(savedEvent.getAggregateType()).isEqualTo(AGGREGATE_TYPE);
            assertThat(savedEvent.getAggregateId()).isEqualTo(orderId.toString());
            assertThat(savedEvent.getEventType()).isEqualTo("InventoryRestockedEvent");
            assertThat(savedEvent.getPayload()).isEqualTo(serializedPayload);
            assertThat(savedEvent.getCreatedAt()).isNotNull();
        }

        @Test
        @DisplayName("signature service failure propagates exception and halts serialization and persistence")
        void publishInventoryRestockedEvent_signatureFails_propagatesException() {
            RuntimeException signatureException = new RuntimeException("HMAC signing error");
            given(signatureService.sign(any(String[].class))).willThrow(signatureException);

            assertThatThrownBy(() -> outboxWriter.publishInventoryRestockedEvent(orderId, causationId, cartId))
                  .isSameAs(signatureException);

            verifyNoInteractions(serializer, outboxEventRepository);
        }
    }
}