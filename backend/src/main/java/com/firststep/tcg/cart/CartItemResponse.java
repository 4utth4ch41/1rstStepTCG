package com.firststep.tcg.cart;

import java.math.BigDecimal;
import java.util.List;

public record CartItemResponse(Long id, Long productId, String name, BigDecimal unitPrice,
        int quantity, BigDecimal subtotal, int stock, boolean active, boolean available, List<String> imageUrls) {
    public CartItemResponse { imageUrls = List.copyOf(imageUrls); }
}
