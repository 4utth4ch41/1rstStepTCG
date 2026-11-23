
package com.firststep.tcg.product;

import com.firststep.tcg.product.dto.ProductResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AdminProductControllerTest {

    private ProductService service;
    private ProductImageStorage storage;
    private AdminProductController controller;

    @BeforeEach
    void setUp() {
        service = mock(ProductService.class);
        storage = mock(ProductImageStorage.class);
        controller = new AdminProductController(service, storage);
    }

    @Test
    void getProductsShouldReturnDtoList() {
        Product product = sampleProduct();

        when(service.getAllProducts())
                .thenReturn(List.of(product));

        List<ProductResponse> result = controller.getProducts();

        assertEquals(1, result.size());
        assertEquals("Vanguard Deck", result.get(0).name());
        assertEquals(10, result.get(0).stock());

        verify(service).getAllProducts();
    }

    @Test
    void createProductShouldReturnDto() {
        CreateProductRequest request = sampleRequest();
        Product product = sampleProduct();

        when(service.createProduct(
                eq(request.name()),
                eq(request.description()),
                eq(request.price()),
                eq(request.stock())
        )).thenReturn(product);

        ProductResponse result = controller.createProduct(request);

        assertEquals("Vanguard Deck", result.name());
        assertEquals(0, new BigDecimal("299.00")
                .compareTo(result.price()));

        verify(service).createProduct(
                request.name(),
                request.description(),
                request.price(),
                request.stock()
        );
    }

    @Test
    void createWithImagesShouldReturnDto() {
        CreateProductRequest request = sampleRequest();
        Product product = sampleProduct();

        MockMultipartFile image = new MockMultipartFile(
                "images",
                "card.png",
                "image/png",
                new byte[]{1, 2, 3}
        );

        List<String> urls = List.of("/api/product-images/card.png");

        when(storage.store(anyList())).thenReturn(urls);
        when(service.createProductWithImages(
                eq(request), eq(urls)
        )).thenReturn(product);

        ProductResponse result = controller.createWithImages(
                request, List.of(image)
        );

        assertEquals("Vanguard Deck", result.name());
        assertEquals(10, result.stock());

        verify(storage).store(anyList());
        verify(service).createProductWithImages(request, urls);
        verify(storage, never()).delete(anyList());
    }

    private Product sampleProduct() {
        return new Product(
                "Vanguard Deck",
                "Starter Deck",
                new BigDecimal("299.00"),
                10
        );
    }

    private CreateProductRequest sampleRequest() {
        return new CreateProductRequest(
                "Vanguard Deck",
                "Starter Deck",
                new BigDecimal("299.00"),
                10
        );
    }
}
