package com.firststep.tcg.product;

import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.firststep.tcg.product.dto.ProductResponse;

@RestController
@RequestMapping("/api/products")
public class ProductController {

    private final ProductService products;

    public ProductController(ProductService products) {
        this.products = products;
    }

    @GetMapping
    public List<ProductResponse> available() {
        return products.getAvailableProducts()
                .stream()
                .map(ProductResponse::fromEntity)
                .toList();
    }

    @GetMapping("/search")
    public Page<ProductResponse> searchProducts(
            @RequestParam(defaultValue = "") String keyword,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "12") int size
    ) {
        return products.searchAvailableProducts(keyword, page, size)
                .map(ProductResponse::fromEntity);
    }

    @GetMapping("/{id}")
    public ProductResponse getProductById(@PathVariable Long id) {

        Product product = products.getAvailableProductById(id);

        return ProductResponse.fromEntity(product);
    }

}
