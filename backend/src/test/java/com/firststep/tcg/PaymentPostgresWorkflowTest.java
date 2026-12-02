package com.firststep.tcg;

import com.firststep.tcg.cart.*;
import com.firststep.tcg.order.*;
import com.firststep.tcg.payment.*;
import com.firststep.tcg.product.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.web.servlet.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Opt-in V7 PostgreSQL verification. Append-only fixtures; NEVER clears tables.
 * Existing row fingerprints are checked after all tests. Retains new fixtures
 * and their private synthetic slips. No Flyway or application component scan.
 */
@EnabledIfSystemProperty(named="runPaymentPostgresWorkflow", matches="true")
@SpringBootTest(classes=PaymentPostgresWorkflowTest.Config.class, properties={
    "spring.datasource.url=jdbc:postgresql://127.0.0.1:5432/firststep_tcg_orders_test",
    "spring.datasource.driver-class-name=org.postgresql.Driver",
    "spring.jpa.database-platform=org.hibernate.dialect.PostgreSQLDialect",
    "spring.jpa.hibernate.ddl-auto=validate", "spring.jpa.open-in-view=false",
    "spring.flyway.enabled=false", "spring.flyway.baseline-on-migrate=false", "spring.flyway.clean-disabled=true",
    "app.orders.expiration-enabled=false", "logging.level.root=WARN", "debug=false"
})
@ActiveProfiles(value="payment-postgres-workflow",inheritProfiles=false)
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PaymentPostgresWorkflowTest {
    static final String DB="firststep_tcg_orders_test";
    static final String URL="jdbc:postgresql://127.0.0.1:5432/"+DB;
    static final Instant BASE=Instant.parse("2035-01-01T00:00:00Z");
    static final Path STORAGE=storage();
    static Path storage() {
        try { return Files.createTempDirectory("firststep-pg-payment-fixtures-"); }
        catch (Exception e) { throw new IllegalStateException("Cannot allocate test storage",e); }
    }
    static class VerifiedDataSource extends AbstractDataSource {
        @Override public Connection getConnection() throws SQLException {
            String password=System.getenv("DB_PASSWORD");
            if(password==null || password.isBlank()) throw new SQLException("Existing DB_PASSWORD required");
            Connection c=DriverManager.getConnection(URL,"firststep_app",password);
            try(var s=c.createStatement();var r=s.executeQuery("SELECT current_database(),current_user")) {
                if(!r.next() || !DB.equals(r.getString(1)) || !"firststep_app".equals(r.getString(2))) throw new SQLException("Wrong target refused");
            } catch(SQLException e) { c.close();throw e; }
            return c;
        }
        @Override public Connection getConnection(String u,String p) throws SQLException { throw new SQLException("Caller target credentials refused"); }
    }
    static class MutableClock extends Clock {
        AtomicReference<Instant> now=new AtomicReference<>(BASE);
        public ZoneId getZone(){return ZoneOffset.UTC;}
        public Clock withZone(ZoneId z){return Clock.fixed(now.get(),z);}
        public Instant instant(){return now.get();}
    }
    @Configuration(proxyBeanMethods=false) @EnableAutoConfiguration
    @EntityScan("com.firststep.tcg") @EnableJpaRepositories(basePackageClasses=Accounts.class)
    @Import({OrderService.class,CartService.class,PaymentService.class,PaymentController.class,
        AdminPaymentReviewService.class,AdminPaymentService.class,AdminPaymentController.class,
        CustomerPaymentHistoryService.class,CustomerPaymentHistoryController.class,SecurityConfig.class,ApiErrors.class})
    static class Config {
        @Bean DataSource dataSource(){return new VerifiedDataSource();}
        @Bean @Primary MutableClock clock(){return new MutableClock();}
        @Bean PrivateSlipStorage slips(){return new PrivateSlipStorage(STORAGE.resolve("slips").toString(),STORAGE.resolve("images").toString());}
    }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired Accounts accounts;
    @Autowired ProductRepository products;
    @Autowired OrderRepository orders;
    @Autowired CartService carts;
    @Autowired OrderService checkout;
    @Autowired PaymentService submission;
    @Autowired AdminPaymentReviewService reviews;
    @Autowired OrderLifecycleService lifecycle;
    @Autowired PlatformTransactionManager manager;
    @Autowired MutableClock clock;
    final Map<String,Long> cutoffs=new LinkedHashMap<>();
    final Map<String,String> fingerprints=new LinkedHashMap<>();
    String customer,admin,other;
    Long order,product;

    @BeforeAll void preflight() throws Exception {
        try(var c=new VerifiedDataSource().getConnection()) {
            assertThat(c.getMetaData().getURL()).isEqualTo(URL);
            assertThat(c.getMetaData().getDatabaseProductVersion()).startsWith("16.15");
        }
        assertThat(jdbc.queryForObject("SELECT version FROM flyway_schema_history WHERE success AND version IS NOT NULL ORDER BY installed_rank DESC LIMIT 1",String.class)).isEqualTo("7");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM flyway_schema_history WHERE NOT success",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_constraint WHERE conrelid='public.payments'::regclass AND conname='ck_payments_review_state' AND convalidated",Integer.class)).isEqualTo(1);
        for(String table:List.of("accounts","products","orders","order_items","payments","carts","cart_items")) {
            cutoffs.put(table,jdbc.queryForObject("SELECT COALESCE(max(id),0) FROM "+table,Long.class));
            fingerprints.put(table,fingerprint(table));
        }
        cutoffs.put("product_images",cutoffs.get("products"));fingerprints.put("product_images",fingerprint("product_images"));
    }
    String fingerprint(String table) {
        String key=table.equals("product_images")?"product_id":"id";
        return jdbc.queryForObject("SELECT md5(COALESCE(string_agg(md5(t::text),'' ORDER BY t::text),'')) FROM "+table+" t WHERE "+key+"<=?",String.class,cutoffs.get(table));
    }
    @AfterAll void preserveExistingRows() {
        fingerprints.forEach((table,hash)->assertThat(fingerprint(table)).as("Existing rows unchanged: "+table).isEqualTo(hash));
        System.out.println("PG PAYMENT: preserved existing rows in 8 tables; new synthetic fixtures retained; private fixture directory: "+STORAGE);
    }
    @BeforeEach void fixture() {
        clock.now.set(BASE);
        String suffix=UUID.randomUUID().toString();
        customer="pg-c-"+suffix+"@example.test";admin="pg-a-"+suffix+"@example.test";other="pg-o-"+suffix+"@example.test";
        new TransactionTemplate(manager).executeWithoutResult(tx->{
            accounts.save(new Account(customer,"Synthetic PG Customer","unused-not-a-login-credential","CUSTOMER"));
            accounts.save(new Account(admin,"Synthetic PG Admin","unused-not-a-login-credential","ADMIN"));
            accounts.save(new Account(other,"Synthetic PG Other","unused-not-a-login-credential","CUSTOMER"));
        });
        product=products.saveAndFlush(new Product("Synthetic PG "+suffix,null,new BigDecimal("99.00"),10)).getId();
        carts.add(customer,product,2);
        order=checkout.checkout(customer,new CheckoutRequest("Synthetic","0000000000","Synthetic address","pg-"+suffix,carts.get(customer).items().stream().map(com.firststep.tcg.cart.CartItemResponse::id).toList())).order().id();
    }
    MockMultipartFile slip() throws Exception {
        var bytes=new ByteArrayOutputStream();ImageIO.write(new BufferedImage(2,2,BufferedImage.TYPE_INT_RGB),"png",bytes);
        return new MockMultipartFile("slip","synthetic.png","image/png",bytes.toByteArray());
    }
    long submitHttp() throws Exception {
        var result=mvc.perform(multipart("/api/customer/orders/{id}/payment",order).file(slip())
            .param("amount","198.00").param("transferTime",BASE.minusSeconds(1).toString())
            .with(user(customer).roles("CUSTOMER")).with(csrf())).andExpect(status().isCreated()).andReturn();
        return mapper.readTree(result.getResponse().getContentAsString()).get("id").asLong();
    }
    int stock(){return products.findById(product).orElseThrow().getStock();}
    OrderStatus state(){return orders.findById(order).orElseThrow().getStatus();}
    @Test void fullRejectResubmitApproveAndHistory() throws Exception {
        long first=submitHttp();assertThat(state()).isEqualTo(OrderStatus.PAYMENT_REVIEW);
        mvc.perform(patch("/api/admin/payments/{id}/reject",first).with(user(admin).roles("ADMIN")).with(csrf())
            .contentType("application/json").content("{\"reason\":\"  Synthetic rejection  \"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REJECTED"))
            .andExpect(jsonPath("$.rejectionReason").value("Synthetic rejection"));
        assertThat(state()).isEqualTo(OrderStatus.PAYMENT_REJECTED);
        long second=submitHttp();assertThat(second).isNotEqualTo(first);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payments WHERE order_id=?",Integer.class,order)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT attempt_number FROM payments WHERE id=?",Integer.class,second)).isEqualTo(2);
        mvc.perform(patch("/api/admin/payments/{id}/approve",second).with(user(admin).roles("ADMIN")).with(csrf()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED")).andExpect(jsonPath("$.orderStatus").value("PAID"));
        mvc.perform(get("/api/orders/{id}/payments",order).with(user(customer).roles("CUSTOMER")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.content",hasSize(2)))
            .andExpect(jsonPath("$.content[0].attemptNumber").value(2)).andExpect(jsonPath("$.content[0].status").value("APPROVED"))
            .andExpect(jsonPath("$.content[1].attemptNumber").value(1)).andExpect(jsonPath("$.content[1].status").value("REJECTED"))
            .andExpect(jsonPath("$.content[0].slipKey").doesNotExist()).andExpect(jsonPath("$.content[0].reviewedByAccountId").doesNotExist());
        assertThat(state()).isEqualTo(OrderStatus.PAID);assertThat(stock()).isEqualTo(8);
        clock.now.set(BASE.plusSeconds(601));assertThat(lifecycle.expire(order)).isFalse();assertThat(stock()).isEqualTo(8);
    }
    @Test void concurrentReviewsMakeOnlyOneDecision() throws Exception {
        long id=submitHttp();
        try(var pool=Executors.newFixedThreadPool(2)) {
            var start=new CountDownLatch(1);
            var a=pool.submit(()->{start.await();try{reviews.approve(admin,id);return 200;}catch(ResponseStatusException e){return e.getStatusCode().value();}});
            var b=pool.submit(()->{start.await();try{reviews.reject(admin,id,"Synthetic");return 200;}catch(ResponseStatusException e){return e.getStatusCode().value();}});
            start.countDown();assertThat(List.of(a.get(20,TimeUnit.SECONDS),b.get(20,TimeUnit.SECONDS))).containsExactlyInAnyOrder(200,409);
        }
        String decision=jdbc.queryForObject("SELECT status FROM payments WHERE id=?",String.class,id);
        assertThat(state()).isEqualTo(decision.equals("APPROVED")?OrderStatus.PAID:OrderStatus.PAYMENT_REJECTED);assertThat(stock()).isEqualTo(8);
    }
    @Test void concurrentSubmissionCannotCreateDuplicatePendingPayment() throws Exception {
        var first=new PaymentSubmissionRequest();first.setSlip(slip());first.setAmount(new BigDecimal("198.00"));first.setTransferTime(BASE.minusSeconds(1));
        var second=new PaymentSubmissionRequest();second.setSlip(slip());second.setAmount(new BigDecimal("198.00"));second.setTransferTime(BASE.minusSeconds(1));
        try(var pool=Executors.newFixedThreadPool(2)) {
            var gate=new CountDownLatch(1);
            var a=pool.submit(()->{gate.await();try{submission.submit(customer,order,first);return 201;}catch(ResponseStatusException e){return e.getStatusCode().value();}});
            var b=pool.submit(()->{gate.await();try{submission.submit(customer,order,second);return 201;}catch(ResponseStatusException e){return e.getStatusCode().value();}});
            gate.countDown();assertThat(List.of(a.get(20,TimeUnit.SECONDS),b.get(20,TimeUnit.SECONDS))).containsExactlyInAnyOrder(201,409);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payments WHERE order_id=?",Integer.class,order)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT attempt_number FROM payments WHERE order_id=?",Integer.class,order)).isEqualTo(1);
        assertThat(state()).isEqualTo(OrderStatus.PAYMENT_REVIEW);assertThat(stock()).isEqualTo(8);
    }
    @Test void pendingDuplicateAndWrongOwnerSubmissionAreRejected() throws Exception {
        long id=submitHttp();
        for(String identity:List.of(customer,other,admin)) {
            String role=identity.equals(admin)?"ADMIN":"CUSTOMER";
            int expected=identity.equals(customer)?409:identity.equals(other)?404:403;
            mvc.perform(multipart("/api/customer/orders/{id}/payment",order).file(slip())
                .param("amount","198.00").param("transferTime",BASE.minusSeconds(1).toString())
                .with(user(identity).roles(role)).with(csrf())).andExpect(status().is(expected));
        }
        reviews.approve(admin,id);
        mvc.perform(patch("/api/admin/payments/{id}/approve",id).with(user(admin).roles("ADMIN")).with(csrf())).andExpect(status().isConflict());
        assertThat(stock()).isEqualTo(8);
    }
    @Test void rejectedExpiryVsCancelRestoresStockExactlyOnce() throws Exception {
        long id=submitHttp();reviews.reject(admin,id,"Synthetic");clock.now.set(BASE.plusSeconds(600));
        try(var pool=Executors.newFixedThreadPool(2)) {
            var start=new CountDownLatch(1);
            var a=pool.submit(()->{start.await();return lifecycle.expire(order);});
            var b=pool.submit(()->{start.await();return lifecycle.cancel(customer,order);});
            start.countDown();a.get(20,TimeUnit.SECONDS);b.get(20,TimeUnit.SECONDS);
        }
        assertThat(state()).isEqualTo(OrderStatus.EXPIRED);assertThat(stock()).isEqualTo(10);
        assertThat(lifecycle.expire(order)).isFalse();assertThat(lifecycle.cancel(customer,order).status()).isEqualTo(OrderStatus.EXPIRED);assertThat(stock()).isEqualTo(10);
    }
    @Test void reviewIsProtectedAndRollbackIsAtomic() throws Exception {
        long id=submitHttp();clock.now.set(BASE.plusSeconds(700));assertThat(lifecycle.expire(order)).isFalse();
        assertThatThrownBy(()->new TransactionTemplate(manager).executeWithoutResult(tx->{reviews.approve(admin,id);throw new IllegalStateException("Synthetic rollback");})).isInstanceOf(IllegalStateException.class);
        assertThat(state()).isEqualTo(OrderStatus.PAYMENT_REVIEW);
        assertThat(jdbc.queryForObject("SELECT status FROM payments WHERE id=?",String.class,id)).isEqualTo("PENDING_REVIEW");assertThat(stock()).isEqualTo(8);
    }
    @Test void postgresReviewConstraintsRejectInvalidStateWithoutPersistingIt() throws Exception {
        long id=submitHttp();
        assertThatThrownBy(()->new TransactionTemplate(manager).executeWithoutResult(tx->jdbc.update("UPDATE payments SET status='APPROVED' WHERE id=?",id)))
            .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(()->new TransactionTemplate(manager).executeWithoutResult(tx->jdbc.update("UPDATE payments SET attempt_number=0 WHERE id=?",id)))
            .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(()->new TransactionTemplate(manager).executeWithoutResult(tx->jdbc.update(
            "INSERT INTO payments(order_id,attempt_number,status,amount,transfer_time,submitted_at,slip_key,slip_content_type) SELECT order_id,attempt_number+1,status,amount,transfer_time,submitted_at,slip_key||'-duplicate',slip_content_type FROM payments WHERE id=?",id)))
            .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(jdbc.queryForObject("SELECT status FROM payments WHERE id=?",String.class,id)).isEqualTo("PENDING_REVIEW");
    }
    @Test void ownershipSecurityAndHistoryPagination() throws Exception {
        mvc.perform(get("/api/orders/{id}/payments",order).with(user(customer).roles("CUSTOMER"))).andExpect(status().isOk()).andExpect(jsonPath("$.content",hasSize(0)));
        long first=submitHttp();reviews.reject(admin,first,"Synthetic");submitHttp();
        mvc.perform(get("/api/orders/{id}/payments?page=1&size=1",order).with(user(customer).roles("CUSTOMER"))).andExpect(status().isOk()).andExpect(jsonPath("$.content[0].attemptNumber").value(1));
        mvc.perform(get("/api/orders/{id}/payments",order).with(user(other).roles("CUSTOMER"))).andExpect(status().isNotFound());
        mvc.perform(get("/api/orders/{id}/payments",order)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/orders/{id}/payments",order).with(user(admin).roles("ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/orders/{id}/payments?size=0",order).with(user(customer).roles("CUSTOMER"))).andExpect(status().isBadRequest());
        mvc.perform(patch("/api/admin/payments/{id}/approve",first).with(user(admin).roles("ADMIN")).with(csrf())).andExpect(status().isConflict());
    }
}
