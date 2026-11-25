package com.firststep.tcg.order;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Page;

public record OrderPageResponse(List<Summary> content, long totalElements, int totalPages, int number, int size, Instant serverTime) {
    public OrderPageResponse { content = List.copyOf(content); }
    public record Summary(Long id, OrderStatus status, Instant createdAt, Instant expiresAt, long totalQuantity, BigDecimal totalPrice) { }
    static OrderPageResponse from(Page<Order> page, Instant serverTime) {
        return new OrderPageResponse(page.getContent().stream().map(order -> new Summary(order.getId(), order.getStatus(),
                order.getCreatedAt(), order.getExpiresAt(), order.getTotalQuantity(), order.getTotalPrice())).toList(),
                page.getTotalElements(), page.getTotalPages(), page.getNumber(), page.getSize(), serverTime);
    }
}
