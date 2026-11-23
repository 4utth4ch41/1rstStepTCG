package com.firststep.tcg.product;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import com.firststep.tcg.product.dto.ProductResponse;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/admin/products")
public class AdminProductController {

    private final ProductService productService;
    private final ProductImageStorage imageStorage;

    public AdminProductController(ProductService productService, ProductImageStorage imageStorage) {
        this.productService = productService;
        this.imageStorage = imageStorage;
    }

    @GetMapping
    public List<ProductResponse> getProducts() {
        return productService.getAllProducts()
                .stream()
                .map(ProductResponse::fromEntity)
                .toList();
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ProductResponse createProduct(@Valid @RequestBody CreateProductRequest request) {

        if (request.stock() == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "กรุณาระบุจำนวนสต็อก");
        }

        Product product = productService.createProduct(
                request.name(),
                request.description(),
                request.price(),
                request.stock()
        );

        return ProductResponse.fromEntity(product);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ProductResponse createWithImages(
            @Valid @RequestPart("product") CreateProductRequest request,
            @RequestPart(value = "images", required = false) List<MultipartFile> images) {
        List<String> urls = imageStorage.store(images == null ? List.of() : images);
        try {
            Product product
                    = productService.createProductWithImages(request, urls);

            return ProductResponse.fromEntity(product);
        } catch (RuntimeException ex) { 
            imageStorage.delete(urls);
            throw ex;
        }
    }
}
