package com.firststep.tcg.payment;

import org.springframework.security.core.Authentication;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/orders/{orderId}/payments")
public class CustomerPaymentHistoryController {
    private final CustomerPaymentHistoryService payments;
    public CustomerPaymentHistoryController(CustomerPaymentHistoryService payments) { this.payments = payments; }

    @GetMapping
    public CustomerPaymentHistoryResponse history(Authentication auth, @PathVariable Long orderId,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "10") int size) {
        if (auth == null || !auth.isAuthenticated()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "กรุณาเข้าสู่ระบบ");
        if (auth.getAuthorities().stream().noneMatch(a -> "ROLE_CUSTOMER".equals(a.getAuthority()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "เฉพาะลูกค้าเท่านั้น");
        }
        return payments.history(auth.getName(), orderId, page, size);
    }
}
