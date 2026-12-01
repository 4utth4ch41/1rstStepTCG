package com.firststep.tcg.payment;

import com.firststep.tcg.ApiErrors;
import com.firststep.tcg.order.OrderStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.hamcrest.Matchers.hasSize;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** No Spring context, JDBC connection or database fixture. Security guard only;
 * the existing real SecurityFilterChain is not started by these standalone tests. */
class AdminPaymentControllerTest {
    private PaymentRepository repository;
    private MockMvc mvc;
    private final UsernamePasswordAuthenticationToken admin = user("ROLE_ADMIN");

    private static UsernamePasswordAuthenticationToken user(String role) {
        return new UsernamePasswordAuthenticationToken("synthetic", null,
                List.of(new SimpleGrantedAuthority(role)));
    }

    @BeforeEach void setup() {
        repository = mock(PaymentRepository.class);
        mvc = MockMvcBuilders.standaloneSetup(new AdminPaymentController(new AdminPaymentService(repository, mock(PrivateSlipStorage.class)), mock(AdminPaymentReviewService.class)))
                .setControllerAdvice(new ApiErrors()).build();
    }

    private AdminPaymentResponse sample() {
        return new AdminPaymentResponse(7L, 3L, PaymentStatus.PENDING_REVIEW,
                new BigDecimal("198.00"), Instant.parse("2026-11-30T01:00:00Z"),
                Instant.parse("2026-11-30T01:01:00Z"), OrderStatus.PAYMENT_REVIEW,
                Instant.parse("2026-11-30T01:10:00Z"));
    }

    @Test void listUsesStableDescendingPaginationAndSafeDto() throws Exception {
        var pageable = PageRequest.of(0, 1, Sort.by(Sort.Order.desc("submittedAt"), Sort.Order.desc("id")));
        when(repository.findAdminPayments(pageable)).thenReturn(new PageImpl<>(List.of(sample()), pageable, 3));
        mvc.perform(get("/api/admin/payments?page=0&size=1").principal(admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].*", hasSize(8)))
                .andExpect(jsonPath("$.content[0].paymentId").value(7))
                .andExpect(jsonPath("$.content[0].orderId").value(3))
                .andExpect(jsonPath("$.content[0].status").value("PENDING_REVIEW"))
                .andExpect(jsonPath("$.content[0].amount").value(198.00))
                .andExpect(jsonPath("$.content[0].transferTime").exists())
                .andExpect(jsonPath("$.content[0].submittedAt").exists())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(3))
                .andExpect(jsonPath("$.number").value(0)).andExpect(jsonPath("$.size").value(1));
        verify(repository).findAdminPayments(pageable);
        verifyNoMoreInteractions(repository);
    }

    @Test void detailExposesOnlyAllowlistedFields() throws Exception {
        when(repository.findAdminPaymentById(7L)).thenReturn(Optional.of(sample()));
        mvc.perform(get("/api/admin/payments/7").principal(admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.*", hasSize(8)))
                .andExpect(jsonPath("$.paymentId").value(7))
                .andExpect(jsonPath("$.orderId").value(3))
                .andExpect(jsonPath("$.orderStatus").value("PAYMENT_REVIEW"))
                .andExpect(jsonPath("$.amount").value(198.00))
                .andExpect(jsonPath("$.slipKey").doesNotExist())
                .andExpect(jsonPath("$.path").doesNotExist())
                .andExpect(jsonPath("$.url").doesNotExist())
                .andExpect(jsonPath("$.slip").doesNotExist());
        verify(repository).findAdminPaymentById(7L);
        verifyNoMoreInteractions(repository);
    }

    @Test void emptyListUsesDefaultPageSettings() throws Exception {
        var page = PageRequest.of(0, 12, Sort.by(Sort.Order.desc("submittedAt"), Sort.Order.desc("id")));
        when(repository.findAdminPayments(page)).thenReturn(new PageImpl<>(List.of(), page, 0));
        mvc.perform(get("/api/admin/payments").principal(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(0)))
                .andExpect(jsonPath("$.totalElements").value(0));
        verify(repository).findAdminPayments(page);
    }

    @Test void missingPaymentReturnsThai404() throws Exception {
        when(repository.findAdminPaymentById(88L)).thenReturn(Optional.empty());
        mvc.perform(get("/api/admin/payments/88").principal(admin))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("ไม่พบรายการชำระเงิน"));
    }

    @ParameterizedTest @CsvSource({"-1,12", "0,0", "0,-1", "0,101"})
    void invalidPaginationNeverQueriesRepository(int page, int size) throws Exception {
        mvc.perform(get("/api/admin/payments").principal(admin).param("page", "" + page).param("size", "" + size))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").exists());
        verifyNoInteractions(repository);
    }

    @ParameterizedTest @CsvSource({"/api/admin/payments", "/api/admin/payments/7"})
    void guestAndCustomerRejectedBeforeDataAccess(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).principal(user("ROLE_CUSTOMER"))).andExpect(status().isForbidden());
        verifyNoInteractions(repository);
    }

    @ParameterizedTest @CsvSource({"/api/admin/payments?page=invalid", "/api/admin/payments/not-a-number"})
    void malformedParametersReturn400(String path) throws Exception {
        mvc.perform(get(path).principal(admin)).andExpect(status().isBadRequest());
        verifyNoInteractions(repository);
    }
}
