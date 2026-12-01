package com.firststep.tcg.payment;

import com.firststep.tcg.Accounts;
import com.firststep.tcg.order.OrderRepository;
import java.util.Locale;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class CustomerPaymentHistoryService {
    private final Accounts accounts;
    private final OrderRepository orders;
    private final PaymentRepository payments;

    public CustomerPaymentHistoryService(Accounts accounts, OrderRepository orders, PaymentRepository payments) {
        this.accounts = accounts; this.orders = orders; this.payments = payments;
    }

    public CustomerPaymentHistoryResponse history(String principal, Long orderId, int page, int size) {
        if (principal == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "กรุณาเข้าสู่ระบบ");
        var account = accounts.findByEmail(principal.trim().toLowerCase(Locale.ROOT))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "ไม่พบบัญชีผู้ใช้งาน"));
        if (!"CUSTOMER".equals(account.getRole())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "เฉพาะลูกค้าเท่านั้น");
        }
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "เลขหน้าต้องไม่ติดลบ และจำนวนรายการต่อหน้าต้องอยู่ระหว่าง 1 ถึง 100");
        }
        // Same absent/not-owned 404 policy as lifecycle, but without FOR UPDATE,
        // expiry reconciliation or stock writes on this strictly read-only API.
        var status = orders.findStatusByIdAndAccountId(orderId, account.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบคำสั่งซื้อของคุณ"));
        var pageable = PageRequest.of(page, size, Sort.by(Sort.Order.desc("attemptNumber"), Sort.Order.desc("id")));
        return CustomerPaymentHistoryResponse.from(orderId, status, payments.findCustomerHistory(orderId, pageable));
    }
}
