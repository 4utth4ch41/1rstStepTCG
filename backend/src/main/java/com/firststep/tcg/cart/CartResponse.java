package com.firststep.tcg.cart;

import java.math.BigDecimal;
import java.util.List;

/** totalQuantity counts all items; totalPrice includes only available lines.
 * Each line subtotal still shows current unitPrice * quantity, including unavailable lines.
 * This is an estimate, not a reservation or checkout quotation.
 */
public record CartResponse(List<CartItemResponse> items, long totalQuantity, BigDecimal totalPrice) {
    public CartResponse { items = List.copyOf(items); }
    static CartResponse empty() { return new CartResponse(List.of(), 0, new BigDecimal("0.00")); }
}
