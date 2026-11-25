package com.firststep.tcg.cart;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.constraints.*;

public record UpdateCartItemRequest(
        @NotNull(message = "กรุณาระบุจำนวนสินค้า") @Min(value = 1, message = "จำนวนสินค้าต้องมากกว่าศูนย์")
        @JsonDeserialize(using = CartJson.Quantity.class) Integer quantity) { }
