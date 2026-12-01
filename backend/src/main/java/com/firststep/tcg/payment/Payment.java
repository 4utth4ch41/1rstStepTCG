package com.firststep.tcg.payment;

import java.math.BigDecimal;
import java.time.Instant;

import com.firststep.tcg.order.Order;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "payments", uniqueConstraints = {
    @UniqueConstraint(
            name = "uk_payments_order_attempt",
            columnNames = {"order_id", "attempt_number"}
    ),
    @UniqueConstraint(
            name = "uk_payments_slip_key",
            columnNames = "slip_key"
    )
})
public class Payment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
            name = "order_id",
            nullable = false,
            foreignKey = @ForeignKey(name = "fk_payments_order")
    )
    private Order order;

    @Column(name = "attempt_number", nullable = false)
    private Integer attemptNumber;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private PaymentStatus status;

    @Column(nullable = false, precision = 30, scale = 2)
    private BigDecimal amount;

    @Column(name = "transfer_time", nullable = false)
    private Instant transferTime;

    @Column(name = "submitted_at", nullable = false)
    private Instant submittedAt;

    @Column(name = "slip_key", nullable = false, length = 100)
    private String slipKey;

    @Column(name = "slip_content_type", nullable = false, length = 20)
    private String slipContentType;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    @Column(name = "reviewed_by_account_id")
    private Long reviewedByAccountId;

    @Column(name = "rejection_reason", length = 1000)
    private String rejectionReason;

    protected Payment() {
    }

    Payment(
            Order order,
            PaymentSubmissionRequest request,
            Instant submittedAt,
            PrivateSlipStorage.StoredSlip slip,
            int attemptNumber) {

        if (attemptNumber < 1) {
            throw new IllegalArgumentException(
                    "Payment attempt must be positive"
            );
        }

        this.order = order;
        this.status = PaymentStatus.PENDING_REVIEW;
        this.attemptNumber = attemptNumber;
        this.amount = request.getAmount();
        this.transferTime = request.getTransferTime();
        this.submittedAt = submittedAt;
        this.slipKey = slip.key();
        this.slipContentType = slip.contentType();
    }

    public Long getId() {
        return id;
    }

    public PaymentStatus getStatus() {
        return status;
    }

    public Integer getAttemptNumber() {
        return attemptNumber;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public Instant getTransferTime() {
        return transferTime;
    }

    public Instant getSubmittedAt() {
        return submittedAt;
    }

    public Instant getReviewedAt() {
        return reviewedAt;
    }

    public Long getReviewedByAccountId() {
        return reviewedByAccountId;
    }

    public String getRejectionReason() {
        return rejectionReason;
    }

    String contentType() {
        return slipContentType;
    }

    public void approve(Instant now, Long reviewerId) {
        requirePendingReview(now, reviewerId);
        status = PaymentStatus.APPROVED;
        reviewedAt = now;
        reviewedByAccountId = reviewerId;
        rejectionReason = null;
    }

    public void reject(Instant now, Long reviewerId, String reason) {
        requirePendingReview(now, reviewerId);
        String cleaned = reason == null ? "" : reason.strip();
        if (cleaned.isBlank() || cleaned.length() > 1000) throw new IllegalArgumentException("Invalid reason");
        status = PaymentStatus.REJECTED;
        reviewedAt = now;
        reviewedByAccountId = reviewerId;
        rejectionReason = cleaned;
    }

    private void requirePendingReview(Instant now, Long reviewerId) {
        if (status != PaymentStatus.PENDING_REVIEW) throw new IllegalStateException("Payment already reviewed");
        if (now == null || reviewerId == null) throw new IllegalArgumentException("Review metadata required");
    }

    String slipKey() {
        return slipKey;
    }
}
