package com.firststep.tcg.payment;

import com.firststep.tcg.*;
import com.firststep.tcg.order.*;
import java.time.*;
import java.util.List;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = AdminPaymentReviewIntegrationTest.Config.class, properties = {
    "spring.datasource.url=jdbc:h2:mem:admin-review-only;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
    "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false",
    "app.orders.expiration-enabled=false", "spring.jpa.open-in-view=false", "logging.level.root=WARN"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class AdminPaymentReviewIntegrationTest {
    static final Instant NOW = Instant.parse("2026-12-01T01:00:00Z");
    @Configuration(proxyBeanMethods = false) @EnableAutoConfiguration
    @EntityScan("com.firststep.tcg") @EnableJpaRepositories(basePackageClasses = Accounts.class)
    @Import({AdminPaymentReviewService.class, AdminPaymentController.class, SecurityConfig.class, ApiErrors.class})
    static class Config {
        @Bean Clock clock() { return Clock.fixed(NOW, ZoneOffset.UTC); }
        @Bean AdminPaymentService reads() { return mock(AdminPaymentService.class); }
    }
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource datasource;
    @Autowired AdminPaymentReviewService reviews;
    @Autowired PlatformTransactionManager manager;
    long owner, admin, order, payment;

    @BeforeEach void seed() throws Exception {
        try (var c = datasource.getConnection()) {
            assertThat(c.getMetaData().getURL()).startsWith("jdbc:h2:mem:admin-review-only");
        }
        // Test-only H2 constraint mirrors V7; no PostgreSQL connection or Flyway.
        jdbc.execute("ALTER TABLE payments ADD CONSTRAINT IF NOT EXISTS ck_test_review_state CHECK ("
            + "(status='PENDING_REVIEW' AND reviewed_at IS NULL AND reviewed_by_account_id IS NULL AND rejection_reason IS NULL) OR "
            + "(status='APPROVED' AND reviewed_at IS NOT NULL AND reviewed_by_account_id IS NOT NULL AND rejection_reason IS NULL) OR "
            + "(status='REJECTED' AND reviewed_at IS NOT NULL AND reviewed_by_account_id IS NOT NULL AND NULLIF(TRIM(rejection_reason),'') IS NOT NULL))");
        jdbc.execute("ALTER TABLE payments ADD CONSTRAINT IF NOT EXISTS fk_test_reviewer FOREIGN KEY(reviewed_by_account_id) REFERENCES accounts(id)");
        for (String table : List.of("payments", "order_items", "orders", "cart_items", "carts", "product_images", "products", "accounts")) jdbc.update("DELETE FROM " + table);
        for (String name : List.of("owner", "admin-a", "admin-b")) {
            jdbc.update("INSERT INTO accounts(email,display_name,password_hash,role) VALUES(?,?,?,?)", name+"@example.test", name, "unused-test-hash", name.equals("owner")?"CUSTOMER":"ADMIN");
        }
        owner = id("accounts", "email='owner@example.test'"); admin = id("accounts", "email='admin-a@example.test'");
        jdbc.update("INSERT INTO products(name,price,stock,active) VALUES('Fixture',99,18,true)");
        jdbc.update("INSERT INTO orders(account_id,idempotency_key,request_fingerprint,recipient,phone,address,status,total_quantity,total_price,created_at,expires_at) VALUES(?,?,?,?,?,?,?,?,?,?,?)", owner,"fixture","a".repeat(64),"Synthetic","0000000000","Synthetic","PAYMENT_REVIEW",2,198,NOW.minusSeconds(60),NOW.plusSeconds(540));
        order = id("orders", "idempotency_key='fixture'");
        jdbc.update("INSERT INTO order_items(order_id,product_id,product_name,unit_price,quantity,subtotal) VALUES(?,?,?,99,2,198)",order,id("products","name='Fixture'"),"Fixture");
        jdbc.update("INSERT INTO payments(order_id,attempt_number,status,amount,transfer_time,submitted_at,slip_key,slip_content_type) VALUES(?,1,'PENDING_REVIEW',198,?,?,?,'image/png')", order,NOW.minusSeconds(50),NOW.minusSeconds(40),"synthetic-no-file.png");
        payment = id("payments", "order_id="+order);
    }
    long id(String table, String where) { return jdbc.queryForObject("SELECT id FROM "+table+" WHERE "+where,Long.class); }
    String state(String table) { return jdbc.queryForObject("SELECT status FROM "+table,String.class); }
    void unchanged() { assertThat(state("orders")).isEqualTo("PAYMENT_REVIEW"); assertThat(state("payments")).isEqualTo("PENDING_REVIEW"); }

    @Test void approveCommitsBothAndDoesNotRestoreStock() throws Exception {
        mvc.perform(patch("/api/admin/payments/{id}/approve",payment).with(user("admin-a@example.test").roles("ADMIN")).with(csrf()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"))
            .andExpect(jsonPath("$.orderStatus").value("PAID")).andExpect(jsonPath("$.reviewedByAccountId").value(admin))
            .andExpect(jsonPath("$.slipKey").doesNotExist());
        assertThat(state("orders")).isEqualTo("PAID"); assertThat(state("payments")).isEqualTo("APPROVED");
        assertThat(jdbc.queryForObject("SELECT stock FROM products",Integer.class)).isEqualTo(18);
        assertThat(jdbc.queryForObject("SELECT stock_restored_at FROM orders",Object.class)).isNull();
        assertThat(jdbc.queryForObject("SELECT reviewed_at FROM payments",Object.class)).isNotNull();
    }
    @Test void rejectCommitsTrimmedReasonAndKeepsStock() throws Exception {
        mvc.perform(patch("/api/admin/payments/{id}/reject",payment).with(user("admin-a@example.test").roles("ADMIN")).with(csrf())
            .contentType("application/json").content("{\"reason\":\"  หลักฐานไม่ชัดเจน  \"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REJECTED"))
            .andExpect(jsonPath("$.orderStatus").value("PAYMENT_REJECTED")).andExpect(jsonPath("$.rejectionReason").value("หลักฐานไม่ชัดเจน"));
        assertThat(jdbc.queryForObject("SELECT stock FROM products",Integer.class)).isEqualTo(18);
    }
    @Test void invalidReasonReturns400() throws Exception {
        for (String body : List.of("{}","{\"reason\":null}","{\"reason\":\"   \"}","{\"reason\":\""+"x".repeat(1001)+"\"}")) {
            mvc.perform(patch("/api/admin/payments/{id}/reject",payment).with(user("admin-a@example.test").roles("ADMIN")).with(csrf()).contentType("application/json").content(body)).andExpect(status().isBadRequest());
        }
        unchanged();
    }
    @Test void securityAndCsrfProtectBothEndpoints() throws Exception {
        for (String action : List.of("approve","reject")) {
            String path="/api/admin/payments/"+payment+"/"+action;
            mvc.perform(patch(path).with(csrf()).contentType("application/json").content("{\"reason\":\"test\"}")).andExpect(status().isUnauthorized());
            mvc.perform(patch(path).with(user("owner@example.test").roles("CUSTOMER")).with(csrf()).contentType("application/json").content("{\"reason\":\"test\"}")).andExpect(status().isForbidden());
            mvc.perform(patch(path).with(user("admin-a@example.test").roles("ADMIN"))).andExpect(status().isForbidden());
        }
        unchanged();
    }
    @Test void forgedAdminAuthorityStillRequiresAdminAccount() throws Exception {
        mvc.perform(patch("/api/admin/payments/{id}/approve",payment).with(user("owner@example.test").roles("ADMIN")).with(csrf())).andExpect(status().isForbidden()); unchanged();
    }
    @Test void repeatedAndOppositeDecisionReturn409() {
        reviews.approve("admin-a@example.test", payment);
        assertThatThrownBy(()->reviews.reject("admin-b@example.test",payment,"test")).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(409));
        assertThat(state("orders")).isEqualTo("PAID");
    }
    @Test void oldAttemptReturns409EvenWithPendingLatest() {
        jdbc.update("UPDATE payments SET status='REJECTED',reviewed_at=?,reviewed_by_account_id=?,rejection_reason='previous'",NOW,admin);
        jdbc.update("INSERT INTO payments(order_id,attempt_number,status,amount,transfer_time,submitted_at,slip_key,slip_content_type) VALUES(?,2,'PENDING_REVIEW',198,?,?,?,'image/png')",order,NOW.minusSeconds(10),NOW,"second-synthetic.png");
        assertThatThrownBy(()->reviews.approve("admin-a@example.test",payment)).isInstanceOfSatisfying(ResponseStatusException.class, e->assertThat(e.getStatusCode().value()).isEqualTo(409));
        assertThat(state("orders")).isEqualTo("PAYMENT_REVIEW");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payments WHERE status='APPROVED'",Integer.class)).isZero();
    }
    @Test void twoConcurrentAdminsCannotDoubleDecide() throws Exception {
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        var gate = new java.util.concurrent.CyclicBarrier(2);
        try {
            var a = pool.submit(()->{ gate.await(); try { reviews.approve("admin-a@example.test",payment); return 200; } catch (ResponseStatusException e) { return e.getStatusCode().value(); } });
            var b = pool.submit(()->{ gate.await(); try { reviews.reject("admin-b@example.test",payment,"test"); return 200; } catch (ResponseStatusException e) { return e.getStatusCode().value(); } });
            assertThat(List.of(a.get(15,java.util.concurrent.TimeUnit.SECONDS), b.get(15,java.util.concurrent.TimeUnit.SECONDS))).containsExactlyInAnyOrder(200,409);
            String decision=state("payments");
            assertThat(state("orders")).isEqualTo(decision.equals("APPROVED")?"PAID":"PAYMENT_REJECTED");
            assertThat(jdbc.queryForObject("SELECT stock FROM products",Integer.class)).isEqualTo(18);
        } finally { pool.shutdownNow(); }
    }
    @Test void constraintFailureRollsBackBothEntities() {
        jdbc.execute("ALTER TABLE orders ADD CONSTRAINT ck_test_reject_paid CHECK(status <> 'PAID')");
        try {
            assertThatThrownBy(()->reviews.approve("admin-a@example.test",payment)).isInstanceOf(RuntimeException.class);
            unchanged();
            assertThat(jdbc.queryForObject("SELECT reviewed_at FROM payments",Object.class)).isNull();
        } finally { jdbc.execute("ALTER TABLE orders DROP CONSTRAINT ck_test_reject_paid"); }
    }
    @Test void oldAttemptCannotBeReviewed() {
        jdbc.update("UPDATE payments SET attempt_number=2 WHERE id=?",payment);
        jdbc.update("INSERT INTO payments(order_id,attempt_number,status,amount,transfer_time,submitted_at,slip_key,slip_content_type,reviewed_at,reviewed_by_account_id,rejection_reason) VALUES(?,1,'REJECTED',198,?,?,?,'image/png',?,?,?)",order,NOW.minusSeconds(100),NOW.minusSeconds(90),"older-no-file.png",NOW.minusSeconds(80),admin,"old reason");
        long old=id("payments","attempt_number=1");
        assertThatThrownBy(()->reviews.approve("admin-a@example.test",old)).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(409));
        assertThat(jdbc.queryForObject("SELECT status FROM payments WHERE id=?",String.class,payment)).isEqualTo("PENDING_REVIEW");
    }
    @Test void concurrentAdminsMakeExactlyOneDecision() throws Exception {
        ExecutorService pool=Executors.newFixedThreadPool(2); CountDownLatch start=new CountDownLatch(1);
        try {
            var a=pool.submit(()->attempt(start,true)); var b=pool.submit(()->attempt(start,false));start.countDown();
            assertThat(List.of(a.get(20,TimeUnit.SECONDS),b.get(20,TimeUnit.SECONDS))).containsExactlyInAnyOrder(200,409);
            String result=state("payments");assertThat(state("orders")).isEqualTo(result.equals("APPROVED")?"PAID":"PAYMENT_REJECTED");
        } finally { pool.shutdownNow(); }
    }
    int attempt(CountDownLatch start, boolean approve) throws Exception {
        start.await();
        try { if(approve)reviews.approve("admin-a@example.test",payment);else reviews.reject("admin-b@example.test",payment,"reason"); return 200; }
        catch(ResponseStatusException e){return e.getStatusCode().value();}
    }
    @Test void rollbackRestoresBothEntities() {
        assertThatThrownBy(()->new TransactionTemplate(manager).execute(s->{reviews.approve("admin-a@example.test",payment);throw new IllegalStateException("rollback fixture");})).isInstanceOf(IllegalStateException.class);
        unchanged();
    }
    @Test void reviewCheckAndReviewerFkRejectInvalidState() {
        assertThatThrownBy(()->jdbc.update("UPDATE payments SET status='APPROVED' WHERE id=?",payment)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(()->jdbc.update("UPDATE payments SET status='REJECTED',reviewed_at=?,reviewed_by_account_id=?,rejection_reason=' ' WHERE id=?",NOW,admin,payment)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(()->jdbc.update("UPDATE payments SET status='APPROVED',reviewed_at=?,reviewed_by_account_id=999999 WHERE id=?",NOW,payment)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        unchanged();
    }
}
