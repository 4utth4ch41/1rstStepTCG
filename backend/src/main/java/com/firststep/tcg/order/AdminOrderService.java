
package com.firststep.tcg.order;

import java.time.Instant;
import java.util.List;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class AdminOrderService {

    private final OrderRepository orderRepository;

    public AdminOrderService(OrderRepository orderRepository) {
        this.orderRepository = orderRepository;
    }

    public OrderPageResponse list(int page, int size) {

        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Invalid pagination parameters"
            );
        }

        var pageable = PageRequest.of(
            page,
            size,
            Sort.by(
                Sort.Order.desc("createdAt"),
                Sort.Order.desc("id")
            )
        );

        var orders = orderRepository.findAll(pageable);

        List<OrderPageResponse.Summary> summaries =
            orders.getContent()
                .stream()
                .map(order -> new OrderPageResponse.Summary(
                    order.getId(),
                    order.getStatus(),
                    order.getCreatedAt(),
                    order.getExpiresAt(),
                    order.getTotalQuantity(),
                    order.getTotalPrice()
                ))
                .toList();

        return OrderPageResponse.from(
            orders,
            summaries,
            Instant.now()
        );
    }

    public OrderResponse detail(Long id) {

        var order = orderRepository.findAdminDetailById(id)
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "Order not found"
            ));

        return OrderResponse.from(order, Instant.now());
    }
}
