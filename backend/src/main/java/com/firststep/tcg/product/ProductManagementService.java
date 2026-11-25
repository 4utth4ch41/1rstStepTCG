package com.firststep.tcg.product;

import com.firststep.tcg.product.dto.ProductResponse;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import jakarta.validation.Valid;

@Service
@Validated
@Transactional(readOnly = true)
public class ProductManagementService {
    private final ProductRepository products;
    private final ProductImageStorage storage;

    public ProductManagementService(ProductRepository products, ProductImageStorage storage) {
        this.products = products;
        this.storage = storage;
    }

    public ProductResponse detail(Long id) {
        return ProductResponse.fromEntity(products.findById(id).orElseThrow(this::notFound));
    }

    @Transactional
    public ProductResponse update(Long id, @Valid UpdateProductRequest request) {
        Product product = locked(id);
        product.updateDetails(request.getName(), request.getDescription(), request.getPrice(), request.getStock());
        return ProductResponse.fromEntity(product);
    }

    @Transactional
    public ProductResponse status(Long id, @Valid UpdateProductStatusRequest request) {
        Product product = locked(id);
        product.changeStatus(request.active());
        return ProductResponse.fromEntity(product);
    }

    @Transactional
    public ProductResponse addImages(Long id, List<MultipartFile> images) {
        Product product = locked(id);
        if (images == null || images.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "กรุณาเลือกรูปสินค้า");
        }
        if (product.getImageUrls().size() + images.size() > 5) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "เพิ่มรูปได้สูงสุด 5 รูปต่อสินค้า");
        }
        List<String> urls = storage.store(images);
        try {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) storage.delete(urls);
                }
            });
            product.addImages(urls);
            return ProductResponse.fromEntity(product);
        } catch (RuntimeException ex) {
            storage.delete(urls);
            throw ex;
        }
    }

    @Transactional
    public ProductResponse removeImage(Long id, String filename) {
        Product product = locked(id);
        if (!filename.matches("[a-f0-9-]{36}\\.(jpg|png)")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ชื่อไฟล์รูปไม่ถูกต้อง");
        }
        String url = "/api/product-images/" + filename;
        if (!product.removeImage(url)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบรูปของสินค้านี้");
        }
        products.flush();
        // Do not remove a legacy file that is still referenced by another product.
        if (!products.existsByImageUrlsContaining(url)) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { storage.delete(List.of(url)); }
            });
        }
        return ProductResponse.fromEntity(product);
    }

    private Product locked(Long id) { return products.findForUpdate(id).orElseThrow(this::notFound); }
    private ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "ไม่พบสินค้าที่ต้องการ");
    }
}
