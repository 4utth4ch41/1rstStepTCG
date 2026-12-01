package com.firststep.tcg.payment;

import com.firststep.tcg.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = CustomerPaymentHistoryIntegrationTest.Config.class, properties = {
    "spring.datasource.url=jdbc:h2:mem:customer-payment-history;DB_CLOSE_DELAY=-1",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
    "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false", "spring.jpa.open-in-view=false",
    "app.orders.expiration-enabled=false", "logging.level.root=WARN", "debug=false"
})
@ActiveProfiles("test") @AutoConfigureMockMvc
class CustomerPaymentHistoryIntegrationTest {
    @Configuration(proxyBeanMethods = false) @EnableAutoConfiguration
    @EntityScan("com.firststep.tcg") @EnableJpaRepositories(basePackageClasses = Accounts.class)
    @Import({CustomerPaymentHistoryController.class, CustomerPaymentHistoryService.class, SecurityConfig.class, ApiErrors.class})
    static class Config { }
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource datasource;
    @Autowired ObjectMapper mapper;
    long order;
    static final Instant TIME = Instant.parse("2026-12-01T01:00:00Z");

    @BeforeEach void seed() throws Exception {
        try (var c = datasource.getConnection()) {
            assertThat(c.getMetaData().getURL()).startsWith("jdbc:h2:mem:customer-payment-history");
        }
        for (String table : List.of("payments","order_items","orders","cart_items","carts","product_images","products","accounts")) jdbc.update("DELETE FROM "+table);
        for (String email : List.of("owner@example.test","other@example.test","admin@example.test")) {
            jdbc.update("INSERT INTO accounts(email,display_name,password_hash,role) VALUES(?,?,?,?)",email,"Synthetic","unused",email.startsWith("admin")?"ADMIN":"CUSTOMER");
        }
        Long owner=jdbc.queryForObject("SELECT id FROM accounts WHERE email='owner@example.test'",Long.class);
        jdbc.update("INSERT INTO orders(account_id,idempotency_key,request_fingerprint,recipient,phone,address,status,total_quantity,total_price,created_at,expires_at) VALUES(?,?,?,?,?,?,?,?,?,?,?)",owner,"history","a".repeat(64),"Synthetic","0000000000","Synthetic","PAYMENT_REVIEW",1,99,TIME.minusSeconds(1200),TIME.minusSeconds(600));
        order=jdbc.queryForObject("SELECT id FROM orders",Long.class);
        Long reviewer=jdbc.queryForObject("SELECT id FROM accounts WHERE email='admin@example.test'",Long.class);
        for (int attempt=1; attempt<=3; attempt++) {
            jdbc.update("INSERT INTO payments(order_id,attempt_number,status,amount,transfer_time,submitted_at,reviewed_at,reviewed_by_account_id,rejection_reason,slip_key,slip_content_type) VALUES(?,?,?,?,?,?,?,?,?,?,?)",order,attempt,attempt==3?"PENDING_REVIEW":"REJECTED",99,TIME,TIME,attempt==3?null:TIME,attempt==3?null:reviewer,attempt==3?null:"Synthetic rejection", "NEVER-EXPOSE-"+attempt+".png","image/png");
        }
    }
    String path() { return "/api/orders/"+order+"/payments"; }

    @Test void ownerGetsSortedSafeHistoryWithoutChangingOverdueOrder() throws Exception {
        var result=mvc.perform(get(path()).with(user("owner@example.test").roles("CUSTOMER")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.*",hasSize(7)))
            .andExpect(jsonPath("$.orderId").value(order)).andExpect(jsonPath("$.orderStatus").value("PAYMENT_REVIEW"))
            .andExpect(jsonPath("$.page").value(0)).andExpect(jsonPath("$.size").value(10))
            .andExpect(jsonPath("$.totalElements").value(3)).andExpect(jsonPath("$.totalPages").value(1))
            .andExpect(jsonPath("$.content",hasSize(3)))
            .andExpect(jsonPath("$.content[0].attemptNumber").value(3))
            .andExpect(jsonPath("$.content[1].attemptNumber").value(2))
            .andExpect(jsonPath("$.content[2].attemptNumber").value(1))
            .andExpect(jsonPath("$.content[0].hasSlip").value(true))
            .andExpect(jsonPath("$.content[0].*",hasSize(10)))
            .andExpect(jsonPath("$.content[0].reviewedByAccountId").doesNotExist())
            .andExpect(jsonPath("$.content[0].slipKey").doesNotExist())
            .andExpect(jsonPath("$.content[0].path").doesNotExist())
            .andExpect(jsonPath("$.content[0].url").doesNotExist())
            .andExpect(jsonPath("$.content[0].slipContentType").value("image/png"))
            .andExpect(jsonPath("$.content[1].rejectionReason").value("Synthetic rejection"))
            .andReturn();
        String response = result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(response).doesNotContain("NEVER-EXPOSE", "reviewedByAccountId", "slipKey");
        java.nio.file.Files.writeString(java.nio.file.Path.of("target/customer-payment-history-response.json"),
                mapper.writerWithDefaultPrettyPrinter().writeValueAsString(mapper.readTree(response)));
        var body=mapper.readTree(result.getResponse().getContentAsString());
        for (var item: body.get("content")) {
            assertThat(item.size()).isEqualTo(10);
            assertThat(item.has("slipKey") || item.has("reviewedByAccountId") || item.has("path") || item.has("url") || item.has("bytes")).isFalse();
        }
        assertThat(result.getResponse().getContentAsString()).doesNotContain("NEVER-EXPOSE");
        assertThat(jdbc.queryForObject("SELECT status FROM orders",String.class)).isEqualTo("PAYMENT_REVIEW");
        assertThat(jdbc.queryForObject("SELECT stock_restored_at FROM orders",Object.class)).isNull();
    }
    @Test void paginationReturnsSecondAttemptAndOutOfRangeEmptyPage() throws Exception {
        mvc.perform(get(path()).param("page","1").param("size","1").with(user("owner@example.test").roles("CUSTOMER")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.page").value(1)).andExpect(jsonPath("$.size").value(1))
            .andExpect(jsonPath("$.totalPages").value(3)).andExpect(jsonPath("$.content",hasSize(1)))
            .andExpect(jsonPath("$.content[0].attemptNumber").value(2));
        mvc.perform(get(path()).param("page","3").param("size","1").with(user("owner@example.test").roles("CUSTOMER")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.content",hasSize(0))).andExpect(jsonPath("$.totalElements").value(3));
    }
    @Test void noPaymentsStillReturnsOwnedOrderAndEmptyContent() throws Exception {
        jdbc.update("DELETE FROM payments");
        mvc.perform(get(path()).with(user("owner@example.test").roles("CUSTOMER"))).andExpect(status().isOk())
            .andExpect(jsonPath("$.orderId").value(order)).andExpect(jsonPath("$.content",hasSize(0)))
            .andExpect(jsonPath("$.totalElements").value(0)).andExpect(jsonPath("$.totalPages").value(0));
    }
    @Test void otherCustomerAndMissingOrderHaveIdentical404() throws Exception {
        String denied=mvc.perform(get(path()).with(user("other@example.test").roles("CUSTOMER")))
            .andExpect(status().isNotFound()).andExpect(jsonPath("$.orderId").doesNotExist()).andReturn().getResponse().getContentAsString();
        String missing=mvc.perform(get("/api/orders/999999/payments").with(user("owner@example.test").roles("CUSTOMER")))
            .andExpect(status().isNotFound()).andReturn().getResponse().getContentAsString();
        assertThat(denied).isEqualTo(missing);
    }
    @Test void realSecurityFilterRejectsAnonymousAndAdmin() throws Exception {
        mvc.perform(get(path())).andExpect(status().isUnauthorized());
        mvc.perform(get(path()).with(user("admin@example.test").roles("ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(get(path()).with(user("admin@example.test").roles("CUSTOMER"))).andExpect(status().isForbidden());
    }
    @ParameterizedTest @CsvSource({"-1,10","0,0","0,101","wrong,10","0,wrong"})
    void invalidPaginationReturns400(String page,String size) throws Exception {
        mvc.perform(get(path()).param("page",page).param("size",size).with(user("owner@example.test").roles("CUSTOMER")))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").exists());
    }
    @Test void maximumPageSizeAllowed() throws Exception {
        mvc.perform(get(path()).param("size","100").with(user("owner@example.test").roles("CUSTOMER")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.size").value(100));
    }
}
