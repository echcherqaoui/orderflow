package com.echcherqaoui.orderflow.order.scheduler;

import com.echcherqaoui.orderflow.order.service.OrderExpiryService;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * Expires orders that were never confirmed within the checkout window.
 * The inventory reservation expires on its own TTL, so no release command is sent.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderExpirationScheduler {

    private final ObservationRegistry observationRegistry;
    private final OrderExpiryService expiryService;
    @Value("${orderflow.expiration.checkout-window:PT10M}") private Duration checkoutWindow;
    @Value("${orderflow.expiration.retry-interval:PT5M}") private Duration retryInterval;
    @Value("${orderflow.expiration.batch-size:100}") private int batchSize;


    @Scheduled(fixedDelayString = "${orderflow.expiration.poll-interval-ms:60000}")
    public void requestExpiredPaymentCancellations() {
        int requested;
        do {
            // Observation wraps the transaction so the outbox row gets a traceparent
            requested = Observation.createNotStarted("order.expiry.chunk", observationRegistry)
                  .observe(() -> {
                      Instant now = Instant.now();
                      return expiryService.requestPaymentCancellations(
                            now.minus(checkoutWindow),
                            now.minus(retryInterval),
                            batchSize
                      );
                  });
            if (requested > 0)
                log.info("Requested payment cancellation for {} unpaid order(s)", requested);
        } while (requested == batchSize);
    }
}