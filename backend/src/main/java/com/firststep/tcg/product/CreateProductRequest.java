
package com.firststep.tcg.product;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CreateProductRequest(

        @NotBlank(message = "กรุณาระบุชื่อสินค้า")
        @Size(max = 200, message = "ชื่อสินค้าต้องไม่เกิน 200 ตัวอักษร")
        String name,

        @Size(max = 5000, message = "รายละเอียดสินค้าต้องไม่เกิน 5000 ตัวอักษร")
        String description,

        @NotNull(message = "กรุณาระบุราคาสินค้า")
        @DecimalMin(value = "0.00", message = "ราคาต้องเป็นศูนย์หรือมากกว่า")
        @Digits(integer = 10, fraction = 2,
                message = "ราคาต้องมีทศนิยมไม่เกิน 2 ตำแหน่ง และไม่เกิน 9,999,999,999.99 บาท")
        BigDecimal price,

        @NotNull(message = "กรุณาระบุจำนวนสต็อก")
        @Min(value = 0, message = "สต็อกต้องไม่ติดลบ")
        Integer stock

) {}
