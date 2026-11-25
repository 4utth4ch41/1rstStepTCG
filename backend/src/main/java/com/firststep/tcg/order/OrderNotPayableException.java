package com.firststep.tcg.order;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Deliberate eligibility rejection; permits the preceding expiry/recovery transaction to commit. */
public class OrderNotPayableException extends ResponseStatusException {
    public OrderNotPayableException() { super(HttpStatus.CONFLICT, "คำสั่งซื้อหมดอายุหรือไม่อยู่ในสถานะรอชำระเงิน"); }
}
