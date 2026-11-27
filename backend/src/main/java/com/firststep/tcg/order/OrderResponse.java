package com.firststep.tcg.order;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;


public record OrderResponse(Long id, String idempotencyKey, OrderStatus status, String recipient, String phone,
        String address, Instant createdAt, Instant expiresAt, Instant serverTime,
        long totalQuantity, BigDecimal totalPrice, List<Item> items) {

    public OrderResponse {
        items = List.copyOf(items);
    }

    public record Item(Long id, Long productId, String name, String description, String imageUrl,
            BigDecimal unitPrice, int quantity, BigDecimal subtotal) {

    }

    static OrderResponse from(Order order, Instant serverTime) {
        return new OrderResponse(order.getId(), order.getIdempotencyKey(), order.getStatus(), order.getRecipient(),
                order.getPhone(), order.getAddress(), order.getCreatedAt(), order.getExpiresAt(), serverTime, order.getTotalQuantity(), order.getTotalPrice(),
                order.getItems().stream().map(item -> new Item(item.getId(), item.getProductId(), item.getProductName(),
                        item.getProductDescription(), item.getImageUrl(), item.getUnitPrice(), item.getQuantity(), item.getSubtotal())).toList());
    }
}
