package com.firststep.tcg.order;

import com.firststep.tcg.Account;
import com.firststep.tcg.Accounts;
import com.firststep.tcg.product.ProductRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional
public class OrderLifecycleService {
    private final Accounts accounts;
    private final OrderRepository orders;
    private final ProductRepository products;
    private final Clock clock;
    public OrderLifecycleService(Accounts accounts, OrderRepository orders, ProductRepository products, Clock clock) {
        this.accounts = accounts; this.orders = orders; this.products = products; this.clock = clock;
    }
    public OrderResponse detail(String principal, Long id) {
        Order order = owned(principal, id);
        Instant now = clock.instant(); expireIfDue(order, now);
        return OrderResponse.from(order, now);
    }
    public OrderResponse cancel(String principal, Long id) {
        Order order = owned(principal, id);
        Instant now = clock.instant();
        if (!expireIfDue(order, now) && order.getStatus() == OrderStatus.PENDING_PAYMENT) recover(order, OrderStatus.CANCELLED, now);
        // Repeated cancellation is idempotent; an overdue cancellation returns EXPIRED.
        return OrderResponse.from(order, now);
    }
    @Transactional(noRollbackFor = OrderNotPayableException.class)
    public OrderResponse requirePayable(String principal, Long id) {
        Order order = owned(principal, id);
        Instant now = clock.instant(); expireIfDue(order, now);
        if (order.getStatus() != OrderStatus.PENDING_PAYMENT) throw new OrderNotPayableException();
        return OrderResponse.from(order, now);
    }
    public boolean expire(Long id) {
        var owner = orders.findOwnerId(id);
        if (owner.isEmpty()) return false;
        accounts.findForOrderUpdate(owner.get()).orElseThrow(this::notFound);
        Order order = orders.findForUpdate(id).orElseThrow(this::notFound);
        return expireIfDue(order, clock.instant());
    }
    /** Caller already holds this account lock; account is locked again before the order lock. */
    public void refreshOwned(Long accountId, Long id, Instant now) {
        accounts.findForOrderUpdate(accountId).orElseThrow(this::notFound);
        Order order = orders.findForUpdate(id).orElseThrow(this::notFound);
        if (!order.ownerId().equals(accountId)) throw notFound();
        expireIfDue(order, now);
    }
    private Order owned(String principal, Long id) {
        if (principal == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "กรุณาเข้าสู่ระบบ");
        Account account = accounts.findForCartUpdate(principal.trim().toLowerCase(Locale.ROOT))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "ไม่พบบัญชีผู้ใช้งาน"));
        if (!"CUSTOMER".equals(account.getRole())) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "เฉพาะลูกค้าเท่านั้นที่จัดการคำสั่งซื้อได้");
        // Ownership check before acquiring another customer's order lock.
        if (!orders.findOwnerId(id).filter(account.getId()::equals).isPresent()) throw notFound();
        return orders.findForUpdate(id).orElseThrow(this::notFound);
    }
    private boolean expireIfDue(Order order, Instant now) {
        if (order.getStatus() != OrderStatus.PENDING_PAYMENT || !order.isOverdue(now)) return false;
        recover(order, OrderStatus.EXPIRED, now); return true;
    }
    private void recover(Order order, OrderStatus status, Instant now) {
        if (order.getStockRestoredAt() != null) throw new IllegalStateException("Stock already restored on pending order");
        // All paths: account -> order -> ascending product IDs; no collection fetch joins in lock query.
        for (OrderItem item : order.getItems().stream().sorted(Comparator.comparing(OrderItem::getProductId)).toList()) {
            var product = products.findForUpdate(item.getProductId())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "ไม่พบสินค้าที่ต้องคืนสต็อก"));
            product.restoreStock(item.getQuantity());
        }
        order.close(status, now);
    }
    private ResponseStatusException notFound() { return new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบคำสั่งซื้อของคุณ"); }
}
