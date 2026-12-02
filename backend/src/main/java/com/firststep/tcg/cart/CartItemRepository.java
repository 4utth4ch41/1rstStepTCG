package com.firststep.tcg.cart;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface CartItemRepository extends JpaRepository<CartItem, Long> {
    interface CheckoutLine {
        Long getProductId();
        Integer getQuantity();
    }

    // Do not load/cache product state before acquiring its stock lock.
    @Query("select i.product.id as productId, i.quantity as quantity from CartItem i where i.cart.id = :cartId order by i.product.id")
    List<CheckoutLine> findForCheckout(@Param("cartId") Long cartId);
    @Query("select i.product.id as productId, i.quantity as quantity from CartItem i where i.cart.id = :cartId and i.id in :ids order by i.product.id, i.id")
    List<CheckoutLine> findSelectedForCheckout(@Param("cartId") Long cartId, @Param("ids") List<Long> ids);

    @Modifying
    @Query("delete from CartItem i where i.cart.id = :cartId and i.id in :ids")
    int deleteSelected(@Param("cartId") Long cartId, @Param("ids") List<Long> ids);

    Optional<CartItem> findByIdAndCartId(Long id, Long cartId);
    Optional<CartItem> findByCartIdAndProductId(Long cartId, Long productId);

    // One query includes current product data and its ordered image collection.
    @Query("select distinct i from CartItem i join fetch i.product p left join fetch p.imageUrls where i.cart.id = :cartId order by i.id")
    List<CartItem> findForResponse(@Param("cartId") Long cartId);

    @Modifying
    @Query("delete from CartItem i where i.cart.id = :cartId")
    void clear(@Param("cartId") Long cartId);
}
