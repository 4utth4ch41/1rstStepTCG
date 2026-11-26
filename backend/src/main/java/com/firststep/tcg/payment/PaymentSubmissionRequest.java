package com.firststep.tcg.payment;

import java.math.BigDecimal;
import java.time.Instant;
import jakarta.validation.constraints.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.multipart.MultipartFile;

/** Plain multipart fields. No customer ID, price, status or storage path binding. */
public class PaymentSubmissionRequest {
    @NotNull(message = "กรุณาแนบสลิปการโอนเงิน") private MultipartFile slip;
    @NotNull(message = "กรุณาระบุจำนวนเงินที่โอน")
    @DecimalMin(value = "0.00", message = "จำนวนเงินต้องไม่ติดลบ")
    @Digits(integer = 28, fraction = 2, message = "จำนวนเงินต้องมีทศนิยมไม่เกิน 2 ตำแหน่ง")
    private BigDecimal amount;
    @NotNull(message = "กรุณาระบุเวลาโอนเงิน")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private Instant transferTime;
    public MultipartFile getSlip() { return slip; }
    public void setSlip(MultipartFile slip) { this.slip = slip; }
    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }
    public Instant getTransferTime() { return transferTime; }
    public void setTransferTime(Instant transferTime) { this.transferTime = transferTime; }
}
