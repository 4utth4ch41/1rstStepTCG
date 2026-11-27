package com.firststep.tcg.order;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;


@RestController
@RequestMapping("/api/customer/orders")
public class OrderController {
    private final OrderService orders;
    private final OrderLifecycleService lifecycle;
    public OrderController(OrderService orders, OrderLifecycleService lifecycle) { this.orders = orders; this.lifecycle = lifecycle; }
    @PostMapping("/{id}/cancel")
    public OrderResponse cancel(Authentication auth, @PathVariable Long id) { return lifecycle.cancel(auth.getName(), id); }
    @PostMapping("/checkout")
    public ResponseEntity<OrderResponse> checkout(Authentication auth, @Valid @RequestBody CheckoutRequest request) {
        var result = orders.checkout(auth.getName(), request);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.order());
    }
    @GetMapping
    public OrderPageResponse list(Authentication auth, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "12") int size) { return orders.list(auth.getName(), page, size); }
    @GetMapping("/{id}")
    public OrderResponse detail(Authentication auth, @PathVariable Long id) { return orders.detail(auth.getName(), id); }
}
