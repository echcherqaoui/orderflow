package com.echcherqaoui.orderflow.order.scheduler;

import com.echcherqaoui.orderflow.order.service.OrderExpiryService;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderExpirationSchedulerTest {

    private static final Duration CHECKOUT_WINDOW = Duration.ofMinutes(10);
    private static final Duration RETRY_INTERVAL = Duration.ofMinutes(5);
    private static final int BATCH_SIZE = 2;

    @Mock
    private OrderExpiryService expiryService;

    @Captor
    private ArgumentCaptor<Instant> createdBeforeCaptor;

    @Captor
    private ArgumentCaptor<Instant> retryBeforeCaptor;

    private OrderExpirationScheduler scheduler;

    @BeforeEach
    void setUp() {
        scheduler = new OrderExpirationScheduler(ObservationRegistry.NOOP, expiryService);
        ReflectionTestUtils.setField(scheduler, "checkoutWindow", CHECKOUT_WINDOW);
        ReflectionTestUtils.setField(scheduler, "retryInterval", RETRY_INTERVAL);
        ReflectionTestUtils.setField(scheduler, "batchSize", BATCH_SIZE);
    }

    @Test
    @DisplayName("no expirable orders runs single batch and exits")
    void requestExpiredPaymentCancellations_noneFound_runsOnce() {
        when(expiryService.requestPaymentCancellations(any(Instant.class), any(Instant.class), eq(BATCH_SIZE)))
              .thenReturn(0);

        scheduler.requestExpiredPaymentCancellations();

        verify(expiryService, times(1))
              .requestPaymentCancellations(createdBeforeCaptor.capture(), retryBeforeCaptor.capture(), eq(BATCH_SIZE));

        Instant now = Instant.now();
        assertThat(createdBeforeCaptor.getValue())
              .isBetween(now.minus(CHECKOUT_WINDOW).minusSeconds(2), now.minus(CHECKOUT_WINDOW).plusSeconds(2));
        assertThat(retryBeforeCaptor.getValue())
              .isBetween(now.minus(RETRY_INTERVAL).minusSeconds(2), now.minus(RETRY_INTERVAL).plusSeconds(2));
    }

    @Test
    @DisplayName("full batch triggers another chunk until partial or empty batch is returned")
    void requestExpiredPaymentCancellations_fullBatchThenPartial_drainsAllChunks() {
        when(expiryService.requestPaymentCancellations(any(Instant.class), any(Instant.class), eq(BATCH_SIZE)))
              .thenReturn(BATCH_SIZE, BATCH_SIZE, 1);

        scheduler.requestExpiredPaymentCancellations();

        verify(expiryService, times(3))
              .requestPaymentCancellations(any(Instant.class), any(Instant.class), eq(BATCH_SIZE));
    }

    @Test
    @DisplayName("exception from expiryService propagates without swallowing")
    void requestExpiredPaymentCancellations_serviceThrows_propagatesException() {
        RuntimeException boom = new RuntimeException("db error");
        when(expiryService.requestPaymentCancellations(any(Instant.class), any(Instant.class), eq(BATCH_SIZE)))
              .thenThrow(boom);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> scheduler.requestExpiredPaymentCancellations())
              .isSameAs(boom);
    }
}