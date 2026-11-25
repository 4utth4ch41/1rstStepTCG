package com.firststep.tcg.cart;

import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/customer/cart")
public class CartController {
    private final CartService carts;
    public CartController(CartService carts) { this.carts = carts; }

    @GetMapping
    public CartResponse get(Authentication auth) { return carts.get(auth.getName()); }
    @PostMapping("/items")
    public CartResponse add(Authentication auth, @Valid @RequestBody AddCartItemRequest request) {
        return carts.add(auth.getName(), request.productId(), request.quantity());
    }
    @PatchMapping("/items/{itemId}")
    public CartResponse update(Authentication auth, @PathVariable Long itemId, @Valid @RequestBody UpdateCartItemRequest request) {
        return carts.update(auth.getName(), itemId, request.quantity());
    }
    @DeleteMapping("/items/{itemId}")
    public CartResponse remove(Authentication auth, @PathVariable Long itemId) { return carts.remove(auth.getName(), itemId); }
    @DeleteMapping("/items")
    public CartResponse clear(Authentication auth) { return carts.clear(auth.getName()); }
}
