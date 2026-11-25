package com.firststep.tcg.cart;

import com.firststep.tcg.Account;
import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "carts", uniqueConstraints = @UniqueConstraint(name = "uk_carts_account", columnNames = "account_id"))
public class Cart {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false, foreignKey = @ForeignKey(name = "fk_carts_account"))
    private Account account;
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Cart() { }
    Cart(Account account) { this.account = account; }
    @PrePersist void initializeTimestamps() { createdAt = Instant.now(); updatedAt = createdAt; }
    public void touch() { updatedAt = Instant.now(); }
    public Long getId() { return id; }
}
