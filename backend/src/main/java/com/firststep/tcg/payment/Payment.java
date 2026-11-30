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
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "payments", uniqueConstraints = {
    @UniqueConstraint(name = "uk_payments_order", columnNames = "order_id"),
    @UniqueConstraint(name = "uk_payments_slip_key", columnNames = "slip_key")})
public class Payment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false, foreignKey = @ForeignKey(name = "fk_payments_order"))
    private Order order;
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

    protected Payment() {
    }

    Payment(Order order, PaymentSubmissionRequest request, Instant submittedAt, PrivateSlipStorage.StoredSlip slip) {
        this.order = order;
        this.status = PaymentStatus.PENDING_REVIEW;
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

    public BigDecimal getAmount() {
        return amount;
    }

    public Instant getTransferTime() {
        return transferTime;
    }

    public Instant getSubmittedAt() {
        return submittedAt;
    }

    String contentType() {
        return slipContentType;
    }

    String slipKey() {
        return slipKey;
    }
}
