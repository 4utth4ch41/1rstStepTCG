package com.firststep.tcg.product;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "products")
public class Product {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(length = 5000)
    private String description;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal price;

    @Column(nullable = false)
    private int stock;

    @Column(nullable = false)
    private boolean active = true;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "product_images", joinColumns = @JoinColumn(name = "product_id"))
    @OrderColumn(name = "position")
    @Column(name = "image_url", nullable = false, length = 200)
    private List<String> imageUrls = new ArrayList<>();

    public List<String> getImageUrls() { return imageUrls; }

    void addImages(List<String> urls) { imageUrls.addAll(urls); }

    void updateDetails(String name, String description, BigDecimal price, int stock) {
        this.name = name.strip();
        this.description = description;
        this.price = price;
        this.stock = stock;
    }

    void changeStatus(boolean active) { this.active = active; }

    boolean removeImage(String url) { return imageUrls.remove(url); }

    public void deductStock(int quantity) {
        if (quantity <= 0 || quantity > stock) throw new IllegalArgumentException("จำนวนสินค้าไม่ถูกต้องหรือสต็อกไม่เพียงพอ");
        stock -= quantity;
    }

    public void restoreStock(int quantity) {
        if (quantity <= 0 || (long) stock + quantity > Integer.MAX_VALUE) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.CONFLICT, "คืนสต็อกไม่ได้ จำนวนคงเหลือจะเกินขอบเขตที่รองรับ");
        }
        stock += quantity;
    }

    protected Product() {
    }

    public Product(
            String name,
            String description,
            BigDecimal price,
            int stock) {
        this.name = name;
        this.description = description;
        this.price = price;
        this.stock = stock;
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public int getStock() {
        return stock;
    }

    public boolean isActive() {
        return active;
    }

}
