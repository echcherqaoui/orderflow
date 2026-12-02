package com.echcherqaoui.orderflow.payment.config;

import com.echcherqaoui.orderflow.kafka.config.NotRetryableExceptionsProvider;
import com.echcherqaoui.orderflow.payment.gateway.PaymentGatewayPermanentException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@Configuration
public class PaymentKafkaConfig {
    @Bean
    NotRetryableExceptionsProvider inventoryNotRetryable() {
        return () -> List.of(PaymentGatewayPermanentException.class);
    }
}