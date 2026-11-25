package com.firststep.tcg.order;

import com.firststep.tcg.product.Product;
import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity
@Table(name = "order_items", uniqueConstraints = @UniqueConstraint(name = "uk_order_items_order_product", columnNames = {"order_id", "product_id"}),
        indexes = @Index(name = "ix_order_items_product", columnList = "product_id"))
public class OrderItem {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false, foreignKey = @ForeignKey(name = "fk_order_items_order")) private Order order;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false, foreignKey = @ForeignKey(name = "fk_order_items_product")) private Product product;
    @Column(name = "product_name", nullable = false, length = 200) private String productName;
    @Column(name = "product_description", length = 5000) private String productDescription;
    @Column(name = "image_url", length = 200) private String imageUrl;
    @Column(name = "unit_price", nullable = false, precision = 12, scale = 2) private BigDecimal unitPrice;
    @Column(nullable = false) private int quantity;
    @Column(nullable = false, precision = 30, scale = 2) private BigDecimal subtotal;

    protected OrderItem() { }
    OrderItem(Order order, Product product, int quantity) {
        this.order = order; this.product = product; this.productName = product.getName();
        this.productDescription = product.getDescription(); this.unitPrice = product.getPrice(); this.quantity = quantity;
        this.imageUrl = product.getImageUrls().isEmpty() ? null : product.getImageUrls().getFirst();
        this.subtotal = unitPrice.multiply(BigDecimal.valueOf(quantity));
    }
    public Long getId() { return id; }
    public Long getProductId() { return product.getId(); }
    public String getProductName() { return productName; }
    public String getProductDescription() { return productDescription; }
    public String getImageUrl() { return imageUrl; }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public int getQuantity() { return quantity; }
    public BigDecimal getSubtotal() { return subtotal; }
}
