
package com.firststep.tcg.product.dto;

import com.firststep.tcg.product.Product;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ProductResponseTest {

    @Test
    void shouldMapProductEntityToResponse() {
        // Arrange: เตรียมข้อมูลสินค้า
        Product product = new Product(
                "Vanguard Booster Pack",
                "ชุดการ์ด Vanguard",
                new BigDecimal("350.00"),
                10
        );

        // Act: แปลง Entity เป็น DTO
        ProductResponse response =
                ProductResponse.fromEntity(product);

        // Assert: ตรวจว่าข้อมูลตรงกัน
        assertEquals("Vanguard Booster Pack", response.name());
        assertEquals("ชุดการ์ด Vanguard", response.description());
        assertEquals(0, new BigDecimal("350.00").compareTo(response.price()));
        assertEquals(10, response.stock());
        assertTrue(response.active());
        assertEquals(List.of(), response.imageUrls());
    }

    @Test
    void shouldPreventModifyingImageUrls() {
        Product product = new Product(
                "Vanguard",
                "Test product",
                new BigDecimal("100.00"),
                5
        );

        ProductResponse response =
                ProductResponse.fromEntity(product);

        // DTO ต้องไม่อนุญาตให้แก้ไขรายการรูปภาพ
        assertThrows(
                UnsupportedOperationException.class,
                () -> response.imageUrls().add("new-image.jpg")
        );
    }
}
