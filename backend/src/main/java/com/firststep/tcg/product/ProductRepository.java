package com.firststep.tcg.product;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductRepository extends JpaRepository<Product, Long> {

    // ดึงสินค้าที่เปิดขายทั้งหมด (API เดิม)
    List<Product> findByActiveTrue();

    // ดึงรายละเอียดสินค้าที่เปิดขายด้วย ID
    Optional<Product> findByIdAndActiveTrue(Long id);

    // ค้นหาชื่อสินค้าและแบ่งหน้า
    Page<Product> findByActiveTrueAndNameContainingIgnoreCase(
            String name,
            Pageable pageable
    );
}
