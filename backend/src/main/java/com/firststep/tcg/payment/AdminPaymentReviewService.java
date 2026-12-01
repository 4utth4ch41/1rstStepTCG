package com.firststep.tcg.payment;

import com.firststep.tcg.Accounts;
import com.firststep.tcg.order.OrderRepository;
import com.firststep.tcg.order.OrderStatus;
import java.time.Clock;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional
public class AdminPaymentReviewService {
    private final Accounts accounts;
    private final OrderRepository orders;
    private final PaymentRepository payments;
    private final Clock clock;

    public AdminPaymentReviewService(Accounts accounts, OrderRepository orders, PaymentRepository payments, Clock clock) {
        this.accounts = accounts; this.orders = orders; this.payments = payments; this.clock = clock;
    }

    public AdminPaymentReviewResponse approve(String principal, Long id) { return review(principal, id, null); }

    public AdminPaymentReviewResponse reject(String principal, Long id, String reason) {
        String cleaned = reason == null ? "" : reason.strip();
        if (cleaned.isBlank() || cleaned.length() > 1000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาระบุเหตุผลไม่เกิน 1000 ตัวอักษร");
        }
        return review(principal, id, cleaned);
    }

    private AdminPaymentReviewResponse review(String principal, Long id, String reason) {
        if (principal == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "กรุณาเข้าสู่ระบบ");
        // Do not lock a different admin account before locking the order owner.
        var admin = accounts.findByEmail(principal.trim().toLowerCase(Locale.ROOT))
                .filter(a -> "ADMIN".equals(a.getRole()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "เฉพาะผู้ดูแลร้านเท่านั้น"));
        Long orderId = payments.findOrderIdByPaymentId(id).orElseThrow(this::notFound);
        Long ownerId = orders.findOwnerId(orderId).orElseThrow(this::notFound);
        accounts.findForOrderUpdate(ownerId).orElseThrow(this::notFound);
        var order = orders.findForUpdate(orderId).orElseThrow(this::notFound);
        // Payment is first loaded AFTER the owner/order locks; no stale entity
        // cached while waiting for a concurrent reviewer or resubmission.
        var payment = payments.findTopByOrderIdOrderByAttemptNumberDesc(orderId).orElseThrow(this::notFound);
        if (!id.equals(payment.getId()) || payment.getStatus() != PaymentStatus.PENDING_REVIEW
                || order.getStatus() != OrderStatus.PAYMENT_REVIEW || order.getStockRestoredAt() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "รายการนี้ไม่ใช่หลักฐานล่าสุดที่รอตรวจสอบ");
        }
        var now = clock.instant();
        if (reason == null) { payment.approve(now, admin.getId()); order.approvePayment(); }
        else { payment.reject(now, admin.getId(), reason); order.rejectPayment(); }
        return new AdminPaymentReviewResponse(payment.getId(), orderId, payment.getStatus(),
                order.getStatus(), payment.getReviewedAt(), payment.getReviewedByAccountId(), payment.getRejectionReason());
    }

    private ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบรายการชำระเงิน");
    }
}
