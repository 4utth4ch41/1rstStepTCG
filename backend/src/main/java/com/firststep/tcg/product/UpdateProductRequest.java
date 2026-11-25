package com.firststep.tcg.product;

import com.fasterxml.jackson.annotation.JsonSetter;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;

/** Full metadata replacement. Description must be present, but may explicitly be null. */
public class UpdateProductRequest {
    @NotBlank(message = "กรุณาระบุชื่อสินค้า")
    @Size(max = 200, message = "ชื่อสินค้าต้องไม่เกิน 200 ตัวอักษร")
    private String name;
    @Size(max = 5000, message = "รายละเอียดสินค้าต้องไม่เกิน 5000 ตัวอักษร")
    private String description;
    @NotNull(message = "กรุณาระบุราคาสินค้า")
    @DecimalMin(value = "0.00", message = "ราคาต้องเป็นศูนย์หรือมากกว่า")
    @Digits(integer = 10, fraction = 2, message = "ราคาต้องมีทศนิยมไม่เกิน 2 ตำแหน่ง และไม่เกิน 9,999,999,999.99 บาท")
    private BigDecimal price;
    @NotNull(message = "กรุณาระบุจำนวนสต็อก")
    @Min(value = 0, message = "สต็อกต้องไม่ติดลบ")
    private Integer stock;
    private boolean descriptionProvided;

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    @JsonSetter("description")
    public void setDescription(String description) {
        this.description = description;
        this.descriptionProvided = true;
    }
    public BigDecimal getPrice() { return price; }
    public void setPrice(BigDecimal price) { this.price = price; }
    public Integer getStock() { return stock; }
    public void setStock(Integer stock) { this.stock = stock; }
    @com.fasterxml.jackson.annotation.JsonIgnore
    @AssertTrue(message = "กรุณาส่งฟิลด์ description โดยระบุ null ได้")
    public boolean isDescriptionProvided() { return descriptionProvided; }

    @com.fasterxml.jackson.annotation.JsonAnySetter
    public void rejectUnknown(String key, Object value) {
        throw new IllegalArgumentException("ไม่รองรับฟิลด์ที่ระบุ");
    }
}
