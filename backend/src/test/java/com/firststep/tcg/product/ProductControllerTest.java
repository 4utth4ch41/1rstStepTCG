
package com.firststep.tcg.product;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.firststep.tcg.product.dto.ProductResponse;

class ProductControllerTest {

    @Test
    void availableShouldReturnProductResponseList() {
        // Arrange: จำลอง Service และสินค้า
        ProductService service = mock(ProductService.class);

        Product product = new Product(
                "Vanguard Deck",
                "Starter Deck",
                new BigDecimal("299.00"),
                10
        );

        when(service.getAvailableProducts())
                .thenReturn(List.of(product));

        ProductController controller =
                new ProductController(service);

        // Act: เรียก Controller โดยตรง
        List<ProductResponse> result = controller.available();

        // Assert: ตรวจผลลัพธ์
        assertEquals(1, result.size());
        assertEquals("Vanguard Deck", result.get(0).name());
        assertEquals("Starter Deck", result.get(0).description());
        assertEquals(0, new BigDecimal("299.00")
                .compareTo(result.get(0).price()));
        assertEquals(10, result.get(0).stock());

        verify(service).getAvailableProducts();
    }
}
