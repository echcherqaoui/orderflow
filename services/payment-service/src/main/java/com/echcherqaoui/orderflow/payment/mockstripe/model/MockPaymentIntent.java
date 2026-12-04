package com.echcherqaoui.orderflow.payment.mockstripe.model;

import java.util.UUID;

import static com.echcherqaoui.orderflow.payment.mockstripe.model.MockPaymentIntentStatus.CANCELED;
import static com.echcherqaoui.orderflow.payment.mockstripe.model.MockPaymentIntentStatus.REFUNDED;
import static com.echcherqaoui.orderflow.payment.mockstripe.model.MockPaymentIntentStatus.REQUIRES_PAYMENT_METHOD;
import static com.echcherqaoui.orderflow.payment.mockstripe.model.MockPaymentIntentStatus.SUCCEEDED;

public record MockPaymentIntent(String paymentIntentId,
                                String idempotencyKey,
                                String clientSecret,
                                Long totalAmountCents,
                                MockPaymentIntentStatus status,
                                int attemptCount,
                                String lastErrorCode) {

    @lombok.NonNull
    public static MockPaymentIntent create(@lombok.NonNull String idempotencyKey, @lombok.NonNull Long totalAmountCents) {
        return new MockPaymentIntent(
              "pi_mock_" + UUID.randomUUID(),
              idempotencyKey,
              "secret_mock_" + UUID.randomUUID(),
              totalAmountCents,
              REQUIRES_PAYMENT_METHOD,
              0,
              null
        );
    }

    @lombok.NonNull
    public MockPaymentIntent withTransientFailure(String errorCode) {
        return new MockPaymentIntent(
              paymentIntentId,
              idempotencyKey,
              clientSecret,
              totalAmountCents,
              REQUIRES_PAYMENT_METHOD,
              attemptCount + 1,
              errorCode
        );
    }

    @lombok.NonNull
    public MockPaymentIntent withTerminalFailure(String errorCode) {
        return new MockPaymentIntent(
              paymentIntentId,
              idempotencyKey,
              clientSecret,
              totalAmountCents,
              CANCELED,
              attemptCount + 1,
              errorCode
        );
    }

    @lombok.NonNull
    public MockPaymentIntent withSuccess() {
        return new MockPaymentIntent(
              paymentIntentId,
              idempotencyKey,
              clientSecret,
              totalAmountCents,
              SUCCEEDED,
              attemptCount + 1,
              null
        );
    }

    @lombok.NonNull
    public MockPaymentIntent withRefund() {
        return new MockPaymentIntent(
              paymentIntentId,
              idempotencyKey,
              clientSecret,
              totalAmountCents,
              REFUNDED,
              attemptCount + 1,
              null
        );
    }

    @lombok.NonNull
    public MockPaymentIntent withCanceled() {
        return new MockPaymentIntent(
              paymentIntentId,
              idempotencyKey,
              clientSecret,
              totalAmountCents,
              CANCELED,
              attemptCount,
              lastErrorCode
        );
    }

}