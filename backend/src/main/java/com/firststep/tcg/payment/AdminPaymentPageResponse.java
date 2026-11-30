package com.firststep.tcg.payment;

import java.util.List;
import org.springframework.data.domain.Page;

public record AdminPaymentPageResponse(List<AdminPaymentResponse> content,
        long totalElements, int totalPages, int number, int size) {
    public AdminPaymentPageResponse { content = List.copyOf(content); }

    static AdminPaymentPageResponse from(Page<AdminPaymentResponse> page) {
        return new AdminPaymentPageResponse(page.getContent(), page.getTotalElements(),
                page.getTotalPages(), page.getNumber(), page.getSize());
    }
}
