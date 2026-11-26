package com.firststep.tcg.payment;

import com.firststep.tcg.order.*;
import jakarta.validation.Valid;
import java.time.Clock;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.server.ResponseStatusException;

@Service
@Validated
@Transactional
public class PaymentService {
    private final OrderLifecycleService lifecycle;
    private final PaymentRepository payments;
    private final PrivateSlipStorage storage;
    private final Clock clock;
    public PaymentService(OrderLifecycleService lifecycle, PaymentRepository payments, PrivateSlipStorage storage, Clock clock) {
        this.lifecycle = lifecycle; this.payments = payments; this.storage = storage; this.clock = clock;
    }
    @Transactional(noRollbackFor = OrderNotPayableException.class)
    public PaymentResponse submit(String principal, Long orderId, @Valid PaymentSubmissionRequest request) {
        // All steps share this transaction and retain account/order locks until commit.
        var order = lifecycle.lockPayable(principal, orderId);
        if (payments.findByOrderId(orderId).isPresent()) throw new ResponseStatusException(HttpStatus.CONFLICT, "คำสั่งซื้อนี้ส่งหลักฐานการชำระเงินแล้ว");
        if (request.getAmount().compareTo(order.getTotalPrice()) != 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "จำนวนเงินที่โอนต้องตรงกับยอดคำสั่งซื้อ");
        if (request.getTransferTime().isAfter(clock.instant())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "เวลาโอนเงินต้องไม่อยู่ในอนาคต");
        var slip = storage.store(request.getSlip());
        AtomicBoolean referenced = new AtomicBoolean(false);
        try {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int status) {
                    // An expired-order rejection commits stock recovery, but must not retain an unused slip.
                    if (status == STATUS_ROLLED_BACK || (status == STATUS_COMMITTED && !referenced.get())) storage.delete(slip);
                    else if (status == STATUS_UNKNOWN) {
                        // Never destroy potentially committed payment evidence on an ambiguous DB outcome.
                        org.slf4j.LoggerFactory.getLogger(PaymentService.class)
                                .error("Payment transaction outcome unknown; private slip retained for reconciliation");
                    }
                }
            });
            lifecycle.lockPayable(principal, orderId); // Recheck after potentially slow content decoding/storage.
            var submittedAt = clock.instant();
            if (!submittedAt.isBefore(order.getExpiresAt())) {
                lifecycle.lockPayable(principal, orderId); // Persists expiry before deliberate 409.
                throw new OrderNotPayableException();
            }
            order.submitPayment(submittedAt);
            var payment = payments.saveAndFlush(new Payment(order, request, submittedAt, slip));
            referenced.set(true);
            return PaymentResponse.from(payment, order, clock.instant());
        } catch (RuntimeException ex) { storage.delete(slip); throw ex; }
    }
    public PaymentResponse detail(String principal, Long orderId) {
        var order = lifecycle.lockOwned(principal, orderId);
        var payment = payments.findByOrderId(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบข้อมูลการชำระเงินของคำสั่งซื้อนี้"));
        return PaymentResponse.from(payment, order, clock.instant());
    }
}
