package com.firststep.tcg.product;

import jakarta.validation.constraints.NotNull;

public record UpdateProductStatusRequest(
        @NotNull(message = "กรุณาระบุสถานะเปิดขายสินค้า") Boolean active) { }
