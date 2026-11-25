package com.firststep.tcg.cart;

import com.firststep.tcg.Account;
import com.firststep.tcg.Accounts;
import com.firststep.tcg.product.Product;
import com.firststep.tcg.product.ProductRepository;
import java.math.BigDecimal;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class CartService {
    private final Accounts accounts;
    private final CartRepository carts;
    private final CartItemRepository items;
    private final ProductRepository products;

    public CartService(Accounts accounts, CartRepository carts, CartItemRepository items, ProductRepository products) {
        this.accounts = accounts; this.carts = carts; this.items = items; this.products = products;
    }

    public CartResponse get(String principal) {
        Account customer = customer(principal, false);
        return carts.findByAccountId(customer.getId()).map(this::response).orElseGet(CartResponse::empty);
    }

    @Transactional
    public CartResponse add(String principal, Long productId, int quantity) {
        requireQuantity(quantity);
        Account customer = customer(principal, true);
        Product product = availableProduct(productId);
        Cart cart = carts.findByAccountId(customer.getId()).orElseGet(() -> carts.save(new Cart(customer)));
        var existing = items.findByCartIdAndProductId(cart.getId(), productId);
        long combined = (long) quantity + existing.map(CartItem::getQuantity).orElse(0);
        requireStock(product, combined);
        if (existing.isPresent()) existing.get().changeQuantity((int) combined);
        else items.save(new CartItem(cart, product, quantity));
        cart.touch();
        items.flush();
        return response(cart);
    }

    @Transactional
    public CartResponse update(String principal, Long itemId, int quantity) {
        requireQuantity(quantity);
        Cart cart = ownedCart(customer(principal, true));
        CartItem item = ownedItem(cart, itemId);
        Product product = availableProduct(item.getProduct().getId());
        requireStock(product, quantity);
        item.changeQuantity(quantity);
        cart.touch();
        items.flush();
        return response(cart);
    }

    @Transactional
    public CartResponse remove(String principal, Long itemId) {
        Cart cart = ownedCart(customer(principal, true));
        items.delete(ownedItem(cart, itemId));
        cart.touch();
        items.flush();
        return response(cart);
    }

    @Transactional
    public CartResponse clear(String principal) {
        Account customer = customer(principal, true);
        var cart = carts.findByAccountId(customer.getId());
        if (cart.isEmpty()) return CartResponse.empty();
        items.clear(cart.get().getId());
        cart.get().touch();
        return CartResponse.empty();
    }

    private Account customer(String principal, boolean lock) {
        if (principal == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "กรุณาเข้าสู่ระบบ");
        String email = principal.trim().toLowerCase(Locale.ROOT);
        Account account = (lock ? accounts.findForCartUpdate(email) : accounts.findByEmail(email))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "ไม่พบบัญชีผู้ใช้งาน"));
        if (!"CUSTOMER".equals(account.getRole())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "เฉพาะลูกค้าเท่านั้นที่ใช้ตะกร้าได้");
        }
        return account;
    }

    private Cart ownedCart(Account customer) {
        return carts.findByAccountId(customer.getId()).orElseThrow(this::itemNotFound);
    }
    private CartItem ownedItem(Cart cart, Long itemId) {
        return items.findByIdAndCartId(itemId, cart.getId()).orElseThrow(this::itemNotFound);
    }
    private Product availableProduct(Long productId) {
        if (productId == null || productId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "รหัสสินค้าไม่ถูกต้อง");
        }
        // Coordinate with existing admin product mutations; stock is never decremented here.
        Product product = products.findForUpdate(productId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบสินค้าที่ต้องการ"));
        if (!product.isActive()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "สินค้านี้ปิดการขายแล้ว");
        return product;
    }
    private void requireQuantity(int quantity) {
        if (quantity <= 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "จำนวนสินค้าต้องมากกว่าศูนย์");
    }
    private void requireStock(Product product, long quantity) {
        if (quantity > product.getStock()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "จำนวนสินค้าเกินสต็อกที่มี");
    }
    private ResponseStatusException itemNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบรายการในตะกร้าของคุณ");
    }
    private CartResponse response(Cart cart) {
        var lines = items.findForResponse(cart.getId()).stream().map(item -> {
            Product product = item.getProduct();
            boolean available = product.isActive() && product.getStock() >= item.getQuantity();
            BigDecimal subtotal = product.getPrice().multiply(BigDecimal.valueOf(item.getQuantity()));
            return new CartItemResponse(item.getId(), product.getId(), product.getName(), product.getPrice(),
                    item.getQuantity(), subtotal, product.getStock(), product.isActive(), available, product.getImageUrls());
        }).toList();
        long totalQuantity = lines.stream().mapToLong(CartItemResponse::quantity).sum();
        BigDecimal totalPrice = lines.stream().filter(CartItemResponse::available).map(CartItemResponse::subtotal)
                .reduce(new BigDecimal("0.00"), BigDecimal::add);
        return new CartResponse(lines, totalQuantity, totalPrice);
    }
}
