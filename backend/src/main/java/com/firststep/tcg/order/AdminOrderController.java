
package com.firststep.tcg.order;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin/orders")
public class AdminOrderController {

    private final AdminOrderService service;

    public AdminOrderController(AdminOrderService service) {
        this.service = service;
    }

    @GetMapping
    public OrderPageResponse list(
        Authentication auth,
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "12") int size
    ) {
        requireAdmin(auth);
        return service.list(page, size);
    }

    @GetMapping("/{id}")
    public OrderResponse detail(
        Authentication auth,
        @PathVariable Long id
    ) {
        requireAdmin(auth);
        return service.detail(id);
    }

    private void requireAdmin(Authentication auth) {

        boolean allowed =
            auth != null
            && auth.isAuthenticated()
            && auth.getAuthorities().stream().anyMatch(
                authority ->
                    "ROLE_ADMIN".equals(authority.getAuthority())
                    || "ADMIN".equals(authority.getAuthority())
            );

        if (!allowed) {
            throw new ResponseStatusException(
                HttpStatus.FORBIDDEN,
                "Admin access required"
            );
        }
    }
}
