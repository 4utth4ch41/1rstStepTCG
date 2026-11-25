package com.firststep.tcg.order;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class OrderTimeConfiguration {
    @Bean @ConditionalOnMissingBean(Clock.class)
    Clock orderClock() { return Clock.systemUTC(); }

    public record PaymentDeadline(Duration timeout) {
        public PaymentDeadline {
            if (timeout.isZero() || timeout.isNegative()) throw new IllegalArgumentException("Payment timeout must be positive");
        }
        public Instant expiresAt(Instant createdAt) { return createdAt.plus(timeout); }
    }
    @Bean PaymentDeadline paymentDeadline(@Value("${app.orders.payment-timeout:PT10M}") String timeout) {
        return new PaymentDeadline(Duration.parse(timeout));
    }
}
