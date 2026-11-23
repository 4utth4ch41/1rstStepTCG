package com.firststep.tcg.product;

import com.firststep.tcg.ApiErrors;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.hamcrest.Matchers.hasSize;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Standalone MVC only: no application context, security filters or database. */
class ProductDetailControllerTest {

    private static final Long PRODUCT_ID = 42L;
    private ProductRepository repository;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        repository = mock(ProductRepository.class);
        ProductService service = new ProductService(repository);
        mvc = MockMvcBuilders
                .standaloneSetup(new ProductController(service))
                .setControllerAdvice(new ApiErrors())
                .build();
    }

    @Test
    void activeProductShouldReturnCorrectProductResponse() throws Exception {
        // Arrange: use real entity/DTO mapping and service; only persistence is mocked.
        Product product = sampleProduct(true);
        product.addImages(List.of(
                "/api/product-images/cover.png",
                "/api/product-images/second.png"));
        when(repository.findByIdAndActiveTrue(PRODUCT_ID))
                .thenReturn(Optional.of(product));

        // Act + Assert: check the complete DTO, numeric price and ordered images.
        mvc.perform(get("/api/products/{id}", PRODUCT_ID)
                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.*", hasSize(7)))
                .andExpect(jsonPath("$.id").value(42))
                .andExpect(jsonPath("$.name").value("Vanguard Deck"))
                .andExpect(jsonPath("$.description").value("Starter Deck"))
                .andExpect(jsonPath("$.price").isNumber())
                .andExpect(jsonPath("$.price").value(299.50))
                .andExpect(jsonPath("$.stock").value(10))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.imageUrls", hasSize(2)))
                .andExpect(jsonPath("$.imageUrls[0]").value("/api/product-images/cover.png"))
                .andExpect(jsonPath("$.imageUrls[1]").value("/api/product-images/second.png"))
                .andExpect(jsonPath("$.version").doesNotExist())
                .andExpect(jsonPath("$.category").doesNotExist());

        verify(repository).findByIdAndActiveTrue(PRODUCT_ID);
        verifyNoMoreInteractions(repository);
    }

    @ParameterizedTest(name = "{0} should return HTTP 404")
    @MethodSource("unavailableProducts")
    void missingOrInactiveProductShouldReturnNotFound(String scenario, Product storedProduct)
            throws Exception {
        // Model the repository's active-only contract, not an actual JPA query.
        // Both a missing row and an inactive row are absent from that query result.
        Optional<Product> activeResult = Optional.ofNullable(storedProduct)
                .filter(Product::isActive);
        when(repository.findByIdAndActiveTrue(PRODUCT_ID)).thenReturn(activeResult);

        mvc.perform(get("/api/products/{id}", PRODUCT_ID)
                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.message").value("ไม่พบสินค้าที่ต้องการ"))
                .andExpect(jsonPath("$.id").doesNotExist())
                .andExpect(jsonPath("$.name").doesNotExist());

        verify(repository).findByIdAndActiveTrue(PRODUCT_ID);
        verifyNoMoreInteractions(repository);
    }

    private static Stream<Arguments> unavailableProducts() {
        return Stream.of(
                Arguments.of("missing product", null),
                Arguments.of("inactive product", sampleProduct(false)));
    }

    private static Product sampleProduct(boolean active) {
        Product product = new Product(
                "Vanguard Deck", "Starter Deck", new BigDecimal("299.50"), 10);
        // Set persistence-managed fields only in the test fixture; no production setters needed.
        ReflectionTestUtils.setField(product, "id", PRODUCT_ID);
        ReflectionTestUtils.setField(product, "active", active);
        return product;
    }
}
