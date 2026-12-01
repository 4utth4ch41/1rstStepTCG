package com.firststep.tcg.order;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrderRepository extends JpaRepository<Order, Long> {
    @Query("select o.status from CustomerOrder o where o.id = :id and o.account.id = :accountId")
    Optional<OrderStatus> findStatusByIdAndAccountId(@Param("id") Long id, @Param("accountId") Long accountId);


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

    @EntityGraph(attributePaths = "items")
    @Query("select o from CustomerOrder o where o.id = :id")
    Optional<Order> findAdminDetailById(@Param("id") Long id);
}
