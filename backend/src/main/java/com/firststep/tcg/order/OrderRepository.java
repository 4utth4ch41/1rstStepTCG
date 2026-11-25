package com.firststep.tcg.order;

import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.time.Instant;
import java.util.List;

public interface OrderRepository extends JpaRepository<Order, Long> {
    @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from CustomerOrder o where o.id = :id")
    Optional<Order> findForUpdate(@Param("id") Long id);
    @Query("select o.account.id from CustomerOrder o where o.id = :id")
    Optional<Long> findOwnerId(@Param("id") Long id);
    @Query("select o.id from CustomerOrder o where o.status = :status and o.expiresAt <= :now order by o.expiresAt,o.id")
    List<Long> findDueIds(@Param("status") OrderStatus status, @Param("now") Instant now, Pageable page);
    @EntityGraph(attributePaths = "items")
    Optional<Order> findByAccountIdAndIdempotencyKey(Long accountId, String key);
    @EntityGraph(attributePaths = "items")
    Optional<Order> findByIdAndAccountId(Long id, Long accountId);
    Page<Order> findByAccountId(Long accountId, Pageable pageable);
}
