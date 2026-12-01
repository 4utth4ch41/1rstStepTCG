package com.firststep.tcg.order;

import java.time.Clock;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;


@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "app.orders.expiration-enabled", havingValue = "true", matchIfMissing = true)
public class OrderExpirationScheduler {
    private final OrderRepository orders;
    private final OrderLifecycleService lifecycle;
    private final Clock clock;
    public OrderExpirationScheduler(OrderRepository orders, OrderLifecycleService lifecycle, Clock clock) {
        this.orders = orders; this.lifecycle = lifecycle; this.clock = clock;
    }
    @Scheduled(fixedDelayString = "${app.orders.expiration-delay-ms:15000}")
    public void expireOverdue() {
        // Each order uses an independent proxied transaction. One failure does not roll back the batch.
        var now = clock.instant();
        for (OrderStatus status : new OrderStatus[]{OrderStatus.PENDING_PAYMENT, OrderStatus.PAYMENT_REJECTED}) {
            for (Long id : orders.findDueIds(status, now, PageRequest.of(0, 100))) {
                // Candidates can change status after selection. expire() locks the
                // owner -> order -> products and rechecks the current state.
                try { lifecycle.expire(id); }
                catch (RuntimeException ex) {
                    LoggerFactory.getLogger(getClass()).error("Order expiration failed for order {}; transaction rolled back", id, ex);
                }
            }
        }
    }
}
