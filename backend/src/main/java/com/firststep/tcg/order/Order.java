package com.firststep.tcg.order;

import com.firststep.tcg.Account;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Entity(name = "CustomerOrder")
@Table(name = "orders", uniqueConstraints = @UniqueConstraint(name = "uk_orders_account_key", columnNames = {"account_id", "idempotency_key"}),
        indexes = @Index(name = "ix_orders_account_created", columnList = "account_id, created_at DESC, id DESC"))
public class Order {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false, foreignKey = @ForeignKey(name = "fk_orders_account")) private Account account;
    @Column(name = "idempotency_key", nullable = false, length = 100) private String idempotencyKey;
    @Column(name = "request_fingerprint", nullable = false, length = 64) private String requestFingerprint;
    @Column(nullable = false, length = 120) private String recipient;
    @Column(nullable = false, length = 30) private String phone;
    @Column(nullable = false, length = 2000) private String address;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 32) private OrderStatus status;
    @Column(name = "total_quantity", nullable = false) private long totalQuantity;
    @Column(name = "total_price", nullable = false, precision = 30, scale = 2) private BigDecimal totalPrice;
    @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;
    @Column(name = "expires_at", nullable = false, updatable = false) private Instant expiresAt;
    @Column(name = "stock_restored_at") private Instant stockRestoredAt;
    @OneToMany(mappedBy = "order", cascade = CascadeType.PERSIST) @OrderBy("id ASC")
    private List<OrderItem> items = new ArrayList<>();

    protected Order() { }
    Order(Account account, CheckoutRequest request, String fingerprint, Instant now, Instant expiresAt) {
        this.account = account; this.idempotencyKey = request.idempotencyKey(); this.requestFingerprint = fingerprint;
        this.recipient = request.recipient().strip(); this.phone = request.phone().strip(); this.address = request.address().strip();
        this.status = OrderStatus.PENDING_PAYMENT; this.createdAt = now; this.expiresAt = expiresAt;
        this.totalPrice = new BigDecimal("0.00");
    }
    void addItem(OrderItem item) {
        items.add(item); totalQuantity += item.getQuantity(); totalPrice = totalPrice.add(item.getSubtotal());
    }
    public Long getId() { return id; }
    Long ownerId() { return account.getId(); }
    public String getIdempotencyKey() { return idempotencyKey; }
    String getRequestFingerprint() { return requestFingerprint; }
    public String getRecipient() { return recipient; }
    public String getPhone() { return phone; }
    public String getAddress() { return address; }
    public OrderStatus getStatus() { return status; }
    public long getTotalQuantity() { return totalQuantity; }
    public BigDecimal getTotalPrice() { return totalPrice; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getStockRestoredAt() { return stockRestoredAt; }
    boolean isOverdue(Instant now) { return !now.isBefore(expiresAt); }
    public void submitPayment(Instant submittedAt) {
        if (status != OrderStatus.PENDING_PAYMENT || stockRestoredAt != null || isOverdue(submittedAt)) {
            throw new OrderNotPayableException();
        }
        status = OrderStatus.PAYMENT_REVIEW;
    }
    void close(OrderStatus status, Instant now) {
        if (this.status != OrderStatus.PENDING_PAYMENT || stockRestoredAt != null ||
                (status != OrderStatus.CANCELLED && status != OrderStatus.EXPIRED)) {
            throw new IllegalStateException("Invalid order transition");
        }
        this.status = status; this.stockRestoredAt = now;
    }
    public List<OrderItem> getItems() { return items; }
}
