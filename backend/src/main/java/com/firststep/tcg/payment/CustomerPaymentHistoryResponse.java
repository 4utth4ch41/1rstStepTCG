package com.firststep.tcg.payment;

import com.firststep.tcg.order.OrderStatus;
import java.util.List;
import org.springframework.data.domain.Page;

public record CustomerPaymentHistoryResponse(Long orderId, OrderStatus orderStatus,
        List<CustomerPaymentHistoryItem> content, int page, int size, long totalElements, int totalPages) {
    public CustomerPaymentHistoryResponse { content = List.copyOf(content); }
    static CustomerPaymentHistoryResponse from(Long orderId, OrderStatus status, Page<CustomerPaymentHistoryItem> page) {
        return new CustomerPaymentHistoryResponse(orderId, status, page.getContent(), page.getNumber(),
                page.getSize(), page.getTotalElements(), page.getTotalPages());
    }
}
