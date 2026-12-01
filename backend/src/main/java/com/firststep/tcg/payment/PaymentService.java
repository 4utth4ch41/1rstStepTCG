package com.firststep.tcg.payment;

import java.time.Clock;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.server.ResponseStatusException;

import com.firststep.tcg.order.OrderLifecycleService;
import com.firststep.tcg.order.OrderNotPayableException;

import jakarta.validation.Valid;

@Service
@Validated
@Transactional
public class PaymentService {

    private final OrderLifecycleService lifecycle;
    private final PaymentRepository payments;
    private final PrivateSlipStorage storage;
    private final Clock clock;

    public PaymentService(OrderLifecycleService lifecycle, PaymentRepository payments, PrivateSlipStorage storage, Clock clock) {
        this.lifecycle = lifecycle;
        this.payments = payments;
        this.storage = storage;
        this.clock = clock;
    }

    @Transactional(noRollbackFor = OrderNotPayableException.class)
    public PaymentResponse submit(
            String principal,
            Long orderId,
            @Valid PaymentSubmissionRequest request) {

        // Lock Account -> Order ตามลำดับเดิม
        var order = lifecycle.lockPayable(principal, orderId);

        // ค้นหา Payment ครั้งล่าสุด
        var latest = payments
                .findTopByOrderIdOrderByAttemptNumberDesc(orderId);

        // ถ้าเคยส่งแล้ว ต้องถูกปฏิเสธก่อนจึงส่งใหม่ได้
        if (latest.isPresent()
                && latest.get().getStatus() != PaymentStatus.REJECTED) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "คำสั่งซื้อนี้มีหลักฐานการชำระเงินที่ยังไม่สามารถส่งซ้ำได้");
        }

        int nextAttempt = latest
                .map(Payment::getAttemptNumber)
                .map(n -> Math.addExact(n, 1))
                .orElse(1);

        if (request.getAmount().compareTo(order.getTotalPrice()) != 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "จำนวนเงินที่โอนต้องตรงกับยอดคำสั่งซื้อ");
        }

        if (request.getTransferTime().isAfter(clock.instant())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "เวลาโอนเงินต้องไม่อยู่ในอนาคต");
        }

        var slip = storage.store(request.getSlip());
        AtomicBoolean referenced = new AtomicBoolean(false);

        try {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status == STATUS_ROLLED_BACK
                            || (status == STATUS_COMMITTED
                            && !referenced.get())) {
                        storage.delete(slip);
                    } else if (status == STATUS_UNKNOWN) {
                        org.slf4j.LoggerFactory
                                .getLogger(PaymentService.class)
                                .error(
                                        "Payment transaction outcome unknown; "
                                        + "private slip retained for reconciliation"
                                );
                    }
                }
            }
            );

            // ตรวจสถานะซ้ำหลังจัดเก็บไฟล์
            lifecycle.lockPayable(principal, orderId);

            var submittedAt = clock.instant();

            if (!submittedAt.isBefore(order.getExpiresAt())) {
                lifecycle.lockPayable(principal, orderId);
                throw new OrderNotPayableException();
            }

            // PENDING_PAYMENT หรือ PAYMENT_REJECTED
            // -> PAYMENT_REVIEW
            order.submitPayment(submittedAt);

            // Insert Payment ใหม่ ไม่แก้ Payment เก่า
            var payment = payments.saveAndFlush(
                    new Payment(
                            order,
                            request,
                            submittedAt,
                            slip,
                            nextAttempt
                    )
            );

            referenced.set(true);

            return PaymentResponse.from(
                    payment,
                    order,
                    clock.instant()
            );

        } catch (RuntimeException ex) {
            storage.delete(slip);
            throw ex;
        }
    }

    public PaymentResponse detail(String principal, Long orderId) {
        var order = lifecycle.lockOwned(principal, orderId);
        var payment = payments.findTopByOrderIdOrderByAttemptNumberDesc(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบข้อมูลการชำระเงินของคำสั่งซื้อนี้"));
        return PaymentResponse.from(payment, order, clock.instant());
    }
}
