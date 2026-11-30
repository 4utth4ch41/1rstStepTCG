package com.firststep.tcg.payment;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class AdminPaymentService {

    private final PaymentRepository payments;
    private final PrivateSlipStorage storage;

    public AdminPaymentService(
            PaymentRepository payments,
            PrivateSlipStorage storage) {
        this.payments = payments;
        this.storage = storage;
    }

    public AdminPaymentPageResponse list(int page, int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "เลขหน้าต้องไม่ติดลบ และจำนวนรายการต่อหน้าต้องอยู่ระหว่าง 1 ถึง 100");
        }
        var pageable = PageRequest.of(page, size, Sort.by(
                Sort.Order.desc("submittedAt"), Sort.Order.desc("id")));
        return AdminPaymentPageResponse.from(payments.findAdminPayments(pageable));
    }

    public AdminPaymentResponse detail(Long id) {
        return payments.findAdminPaymentById(id).orElseThrow(()
                -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบรายการชำระเงิน"));
    }

    public record SlipContent(byte[] bytes, String contentType) {}

    public SlipContent readSlip(Long id) {
        Payment payment = payments.findById(id).orElseThrow(()
                -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "ไม่พบรายการชำระเงิน"));

        return new SlipContent(
                storage.read(payment.slipKey()),
                payment.contentType()
        );
    }
}
