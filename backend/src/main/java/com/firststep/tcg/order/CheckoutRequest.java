package com.firststep.tcg.order;

import jakarta.validation.constraints.*;
import java.util.List;
import java.util.HashSet;

public record CheckoutRequest(
        @NotBlank(message = "กรุณาระบุชื่อผู้รับ")
        @Size(max = 120, message = "ชื่อผู้รับต้องไม่เกิน 120 ตัวอักษร") String recipient,
        @NotBlank(message = "กรุณาระบุเบอร์โทรศัพท์")
        @Pattern(regexp = "[0-9+() -]{7,30}", message = "เบอร์โทรศัพท์ต้องเป็นตัวเลขและเครื่องหมายโทรศัพท์ 7–30 ตัวอักษร") String phone,
        @NotBlank(message = "กรุณาระบุที่อยู่จัดส่ง")
        @Size(max = 2000, message = "ที่อยู่ต้องไม่เกิน 2000 ตัวอักษร") String address,
        @NotBlank(message = "กรุณาระบุ idempotencyKey")
        @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9._:-]{0,99}", message = "idempotencyKey ต้องเป็นตัวอักษรอังกฤษ ตัวเลข หรือ . _ : - ไม่เกิน 100 ตัวอักษร") String idempotencyKey,
        @NotEmpty(message = "กรุณาเลือกรายการสินค้า") List<@NotNull @Positive Long> selectedCartItemIds) {
    @com.fasterxml.jackson.annotation.JsonIgnore
    @AssertTrue(message = "รายการสินค้าต้องไม่ซ้ำกัน")
    public boolean isSelectionUnique() {
        return selectedCartItemIds == null || new HashSet<>(selectedCartItemIds).size() == selectedCartItemIds.size();
    }
}
