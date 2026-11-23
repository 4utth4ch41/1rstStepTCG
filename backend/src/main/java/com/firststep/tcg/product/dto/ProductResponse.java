
package com.firststep.tcg.product.dto;

import com.firststep.tcg.product.Product;
import java.math.BigDecimal;
import java.util.List;

public record ProductResponse(
        Long id,
        String name,
        String description,
        BigDecimal price,
        int stock,
        boolean active,
        List<String> imageUrls
) {
    public ProductResponse {
        imageUrls = List.copyOf(imageUrls);
    }

    public static ProductResponse fromEntity(Product product) {
        return new ProductResponse(
                product.getId(),
                product.getName(),
                product.getDescription(),
                product.getPrice(),
                product.getStock(),
                product.isActive(),
                product.getImageUrls()
        );
    }
}
