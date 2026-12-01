package com.firststep.tcg.payment;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin/payments")
public class AdminPaymentController {

    private final AdminPaymentService payments;

    private final AdminPaymentReviewService reviews;

    public AdminPaymentController(AdminPaymentService payments, AdminPaymentReviewService reviews) {
        this.payments = payments;
        this.reviews = reviews;
    }

    @GetMapping
    public AdminPaymentPageResponse list(Authentication auth,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "12") int size) {
        requireAdmin(auth);
        return payments.list(page, size);
    }

    @GetMapping("/{id}")
    public AdminPaymentResponse detail(Authentication auth, @PathVariable Long id) {
        requireAdmin(auth);
        return payments.detail(id);
    }

    @GetMapping("/{id}/slip")
    public ResponseEntity<byte[]> slip(
            Authentication auth,
            @PathVariable Long id) {

        requireAdmin(auth);

        var result = payments.readSlip(id);

        MediaType type = MediaType.parseMediaType(
                result.contentType()
        );

        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(type)
                .header("X-Content-Type-Options", "nosniff")
                .body(result.bytes());
    }

    @PatchMapping("/{id}/approve")
    public AdminPaymentReviewResponse approve(Authentication auth, @PathVariable Long id) {
        requireAdmin(auth);
        return reviews.approve(auth.getName(), id);
    }

    @PatchMapping("/{id}/reject")
    public AdminPaymentReviewResponse reject(Authentication auth, @PathVariable Long id,
            @Valid @RequestBody RejectPaymentRequest request) {
        requireAdmin(auth);
        return reviews.reject(auth.getName(), id, request.reason());
    }

    private void requireAdmin(Authentication auth) {
        if (auth == null || !auth.isAuthenticated()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "กรุณาเข้าสู่ระบบ");
        }
        if (auth.getAuthorities().stream().noneMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "เฉพาะผู้ดูแลร้านเท่านั้น");
        }
    }
}
