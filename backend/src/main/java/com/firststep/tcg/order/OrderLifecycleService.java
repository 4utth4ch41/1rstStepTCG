package com.firststep.tcg.order;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.Locale;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.firststep.tcg.Account;
import com.firststep.tcg.Accounts;
import com.firststep.tcg.product.ProductRepository;

@Service
@Transactional
public class OrderLifecycleService {

    private final Accounts accounts;
    private final OrderRepository orders;
    private final ProductRepository products;
    private final Clock clock;

    public OrderLifecycleService(Accounts accounts, OrderRepository orders, ProductRepository products, Clock clock) {
        this.accounts = accounts;
        this.orders = orders;
        this.products = products;
        this.clock = clock;
    }

    public OrderResponse detail(String principal, Long id) {
        Order order = owned(principal, id);
        Instant now = clock.instant();
        expireIfDue(order, now);
        return OrderResponse.from(order, now);
    }

    public OrderResponse cancel(String principal, Long id) {
        Order order = owned(principal, id);
        if (order.getStatus() == OrderStatus.PAYMENT_REVIEW) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "คำสั่งซื้ออยู่ระหว่างตรวจสอบการชำระเงิน ไม่สามารถยกเลิกได้");
        }
        Instant now = clock.instant();
        if (!expireIfDue(order, now)
                && (order.getStatus() == OrderStatus.PENDING_PAYMENT
                || order.getStatus() == OrderStatus.PAYMENT_REJECTED)) {
            recover(order, OrderStatus.CANCELLED, now);
        }
        // Repeated cancellation is idempotent; an overdue cancellation returns EXPIRED.
        return OrderResponse.from(order, now);
    }

    @Transactional(noRollbackFor = OrderNotPayableException.class)
    public OrderResponse requirePayable(String principal, Long id) {
        return OrderResponse.from(lockPayable(principal, id), clock.instant());
    }

    /**
     * Payment caller must join this transaction and retain the locks through
     * its state transition.
     */
    @Transactional(noRollbackFor = OrderNotPayableException.class)
    public Order lockPayable(String principal, Long id) {
        Order order = owned(principal, id);
        expireIfDue(order, clock.instant());
        if (order.getStatus() != OrderStatus.PENDING_PAYMENT
                && order.getStatus() != OrderStatus.PAYMENT_REJECTED) {
            throw new OrderNotPayableException();
        }
        return order;
    }

    public Order lockOwned(String principal, Long id) {
        return owned(principal, id);
    }

    public boolean expire(Long id) {
        var owner = orders.findOwnerId(id);
        if (owner.isEmpty()) return false;
        accounts.findForOrderUpdate(owner.get()).orElseThrow(this::notFound);
        Order order = orders.findForUpdate(id).orElseThrow(this::notFound);
        return expireIfDue(order, clock.instant());
    }

    private boolean expireIfDue(Order order, Instant now) {
        boolean expirable
                = order.getStatus() == OrderStatus.PENDING_PAYMENT
                || order.getStatus() == OrderStatus.PAYMENT_REJECTED;

        if (!expirable || !order.isOverdue(now)) {
            return false;
        }

        recover(order, OrderStatus.EXPIRED, now);
        return true;
    }

    public OrderPageResponse.Summary summary(String principal, Long id) {
        Order order = owned(principal, id);
        expireIfDue(order, clock.instant());
        return new OrderPageResponse.Summary(order.getId(), order.getStatus(), order.getCreatedAt(),
                order.getExpiresAt(), order.getTotalQuantity(), order.getTotalPrice());
    }

    private Order owned(String principal, Long id) {
        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "กรุณาเข้าสู่ระบบ");
        }
        Account account = accounts.findForCartUpdate(principal.trim().toLowerCase(Locale.ROOT))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "ไม่พบบัญชีผู้ใช้งาน"));
        if (!"CUSTOMER".equals(account.getRole())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "เฉพาะลูกค้าเท่านั้นที่จัดการคำสั่งซื้อได้");
        }
        // Ownership check before acquiring another customer's order lock.
        if (!orders.findOwnerId(id).filter(account.getId()::equals).isPresent()) {
            throw notFound();
        }
        return orders.findForUpdate(id).orElseThrow(this::notFound);
    }

    private void recover(Order order, OrderStatus status, Instant now) {
        if (order.getStockRestoredAt() != null) {
            throw new IllegalStateException("Stock already restored on pending order");
        }
        // All paths: account -> order -> ascending product IDs; no collection fetch joins in lock query.
        for (OrderItem item : order.getItems().stream().sorted(Comparator.comparing(OrderItem::getProductId)).toList()) {
            var product = products.findForUpdate(item.getProductId())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "ไม่พบสินค้าที่ต้องคืนสต็อก"));
            product.restoreStock(item.getQuantity());
        }
        order.close(status, now);
    }

    private ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบคำสั่งซื้อของคุณ");
    }
}
