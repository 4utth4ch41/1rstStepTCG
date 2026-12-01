package com.firststep.tcg.payment;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RejectPaymentRequest(
        @NotBlank(message = "กรุณาระบุเหตุผลที่ปฏิเสธ")
        @Size(max = 1000, message = "เหตุผลต้องไม่เกิน 1000 ตัวอักษร") String reason) {
    public RejectPaymentRequest { if (reason != null) reason = reason.strip(); }
}
