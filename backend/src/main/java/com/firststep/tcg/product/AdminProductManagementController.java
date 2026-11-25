package com.firststep.tcg.product;

import com.firststep.tcg.product.dto.ProductResponse;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** Complements the existing list/create controller without duplicate mappings. */
@RestController
@RequestMapping("/api/admin/products")
public class AdminProductManagementController {
    private final ProductManagementService products;
    public AdminProductManagementController(ProductManagementService products) { this.products = products; }

    @GetMapping("/{id}")
    public ProductResponse detail(@PathVariable Long id) { return products.detail(id); }

    @PutMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ProductResponse update(@PathVariable Long id, @Valid @RequestBody UpdateProductRequest request) {
        return products.update(id, request);
    }

    @PatchMapping(value = "/{id}/status", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ProductResponse status(@PathVariable Long id, @Valid @RequestBody UpdateProductStatusRequest request) {
        return products.status(id, request);
    }

    @PostMapping(value = "/{id}/images", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ProductResponse addImages(@PathVariable Long id,
            @RequestPart(value = "images", required = false) List<MultipartFile> images) {
        return products.addImages(id, images);
    }

    @DeleteMapping("/{id}/images/{filename}")
    public ProductResponse removeImage(@PathVariable Long id, @PathVariable String filename) {
        return products.removeImage(id, filename);
    }
}
