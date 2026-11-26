package com.firststep.tcg.payment;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/customer/orders/{id}/payment")
public class PaymentController {
    private final PaymentService payments;
    public PaymentController(PaymentService payments) { this.payments = payments; }
    @InitBinder("paymentSubmission")
    void bindFields(WebDataBinder binder) { binder.setAllowedFields("slip", "amount", "transferTime"); }
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public PaymentResponse submit(Authentication auth, @PathVariable Long id,
            @Valid @ModelAttribute("paymentSubmission") PaymentSubmissionRequest request) {
        return payments.submit(auth.getName(), id, request);
    }
    @GetMapping
    public PaymentResponse detail(Authentication auth, @PathVariable Long id) { return payments.detail(auth.getName(), id); }
}
