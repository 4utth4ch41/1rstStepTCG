package com.firststep.tcg.payment;

import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PaymentRepository extends JpaRepository<Payment, Long> {
    @Query(value = "select new com.firststep.tcg.payment.CustomerPaymentHistoryItem("
            + "p.id, p.attemptNumber, p.status, p.amount, p.transferTime, p.submittedAt, p.reviewedAt, "
            + "p.rejectionReason, case when p.slipKey is not null then true else false end, p.slipContentType) "
            + "from Payment p where p.order.id = :orderId",
            countQuery = "select count(p) from Payment p where p.order.id = :orderId")
    Page<CustomerPaymentHistoryItem> findCustomerHistory(@Param("orderId") Long orderId, Pageable pageable);

    @Query("select p.order.id from Payment p where p.id = :id")
    Optional<Long> findOrderIdByPaymentId(@Param("id") Long id);

    Optional<Payment> findTopByOrderIdOrderByAttemptNumberDesc(Long orderId);

    // Scalar DTO projection: no entity/slip fields escape and no lazy order access.
    String ADMIN_RESPONSE = "select new com.firststep.tcg.payment.AdminPaymentResponse("
            + "p.id, p.order.id, p.status, p.amount, p.transferTime, p.submittedAt, "
            + "p.order.status, p.order.expiresAt) from Payment p";

    @Query(value = ADMIN_RESPONSE, countQuery = "select count(p) from Payment p")
    Page<AdminPaymentResponse> findAdminPayments(Pageable pageable);

    @Query(ADMIN_RESPONSE + " where p.id = :id")
    Optional<AdminPaymentResponse> findAdminPaymentById(@Param("id") Long id);
}
