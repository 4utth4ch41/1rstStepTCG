package com.firststep.tcg.order;

import com.firststep.tcg.Account;
import com.firststep.tcg.Accounts;
import com.firststep.tcg.cart.CartRepository;
import com.firststep.tcg.cart.CartItemRepository;
import com.firststep.tcg.product.Product;
import com.firststep.tcg.product.ProductRepository;
import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Locale;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.server.ResponseStatusException;

@Service
@Validated
@Import({OrderTimeConfiguration.class, OrderLifecycleService.class})
@Transactional(readOnly = true)
public class OrderService {
    private final Accounts accounts;
    private final CartRepository carts;
    private final CartItemRepository cartItems;
    private final ProductRepository products;
    private final OrderRepository orders;
    private final OrderLifecycleService lifecycle;
    private final Clock clock;
    private final OrderTimeConfiguration.PaymentDeadline deadline;
    public OrderService(Accounts accounts, CartRepository carts, CartItemRepository cartItems,
            ProductRepository products, OrderRepository orders, OrderLifecycleService lifecycle,
            Clock clock, OrderTimeConfiguration.PaymentDeadline deadline) {
        this.accounts = accounts; this.carts = carts; this.cartItems = cartItems; this.products = products; this.orders = orders;
        this.lifecycle = lifecycle; this.clock = clock; this.deadline = deadline;
    }
    public record CheckoutResult(OrderResponse order, boolean created) { }

    @Transactional
    public CheckoutResult checkout(String principal, @Valid CheckoutRequest request) {
        // Matches CartService: account first. Multiple product locks always ascend by ID.
        Account account = customer(principal, true);
        var selected = request.selectedCartItemIds();
        if (selected == null || selected.isEmpty() || selected.stream().anyMatch(id -> id == null || id <= 0)
                || new java.util.HashSet<>(selected).size() != selected.size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาเลือกรายการสินค้าโดยไม่ซ้ำกัน");
        }
        String fingerprint = fingerprint(request);
        var previous = orders.findByAccountIdAndIdempotencyKey(account.getId(), request.idempotencyKey());
        if (previous.isPresent()) {
            if (!previous.get().getRequestFingerprint().equals(fingerprint)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "idempotencyKey นี้ถูกใช้กับคำขออื่นแล้ว");
            }
            return new CheckoutResult(lifecycle.detail(principal, previous.get().getId()), false);
        }
        var cart = carts.findByAccountId(account.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "ตะกร้าสินค้าว่าง"));
        var lines = cartItems.findSelectedForCheckout(cart.getId(), selected);
        if (lines.size() != selected.size()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "รายการที่เลือกไม่อยู่ในตะกร้าของคุณ");
        var locked = new ArrayList<Product>();
        for (var line : lines) {
            Product product = products.findForUpdate(line.getProductId())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "สินค้าในตะกร้าไม่มีอยู่แล้ว"));
            if (line.getQuantity() <= 0 || !product.isActive() || line.getQuantity() > product.getStock()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "สินค้าในตะกร้าปิดการขายหรือมีสต็อกไม่เพียงพอ กรุณาตรวจสอบตะกร้า");
            }
            locked.add(product);
        }
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Order order = new Order(account, request, fingerprint, now, deadline.expiresAt(now));
        for (int i = 0; i < lines.size(); i++) {
            Product product = locked.get(i);
            int quantity = lines.get(i).getQuantity();
            order.addItem(new OrderItem(order, product, quantity));
            product.deductStock(quantity);
        }
        orders.saveAndFlush(order);
        if (cartItems.deleteSelected(cart.getId(), selected) != selected.size()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "รายการตะกร้าเปลี่ยนแปลง กรุณาลองใหม่");
        }
        cart.touch();
        return new CheckoutResult(OrderResponse.from(order, clock.instant()), true);
    }

    @Transactional
    public OrderResponse detail(String principal, Long id) {
        return lifecycle.detail(principal, id);
    }
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public OrderPageResponse list(String principal, int page, int size) {
        Account account = customer(principal, false);
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "เลขหน้าต้องไม่ติดลบ และจำนวนต่อหน้าต้องอยู่ระหว่าง 1 ถึง 100");
        }
        var pageResult = orders.findByAccountId(account.getId(),
                PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt", "id")));
        // Do not retain product locks across multiple orders: that could invert
        // checkout's global ascending product order. Each summary reconciles in
        // its own proxied transaction and returns only immutable snapshot data.
        var summaries = pageResult.getContent().stream()
                .map(order -> lifecycle.summary(principal, order.getId())).toList();
        return OrderPageResponse.from(pageResult, summaries, clock.instant());
    }
    private Account customer(String principal, boolean lock) {
        if (principal == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "กรุณาเข้าสู่ระบบ");
        String email = principal.trim().toLowerCase(Locale.ROOT);
        Account account = (lock ? accounts.findForCartUpdate(email) : accounts.findByEmail(email))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "ไม่พบบัญชีผู้ใช้งาน"));
        if (!"CUSTOMER".equals(account.getRole())) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "เฉพาะลูกค้าเท่านั้นที่สั่งซื้อได้");
        return account;
    }
    private String fingerprint(CheckoutRequest request) {
        StringBuilder value = new StringBuilder();
        for (String part : new String[]{request.recipient().strip(), request.phone().strip(), request.address().strip()}) {
            value.append(part.length()).append(':').append(part);
        }
        value.append("|selected:").append(request.selectedCartItemIds().size()).append(':');
        request.selectedCartItemIds().stream().sorted().forEach(id -> value.append(id).append(','));
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) { throw new IllegalStateException("SHA-256 unavailable", ex); }
    }
}
