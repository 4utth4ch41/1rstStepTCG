package com.firststep.tcg;

import com.firststep.tcg.order.OrderRepository;
import com.firststep.tcg.cart.*;
import com.firststep.tcg.order.*;
import com.firststep.tcg.product.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = OrderIntegrationTest.Config.class, properties = {
        "spring.datasource.url=jdbc:h2:mem:order-tests;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
        "spring.datasource.username=sa", "spring.datasource.password=", "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect", "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.open-in-view=false", "spring.flyway.enabled=false", "spring.liquibase.enabled=false",
        "logging.level.root=WARN", "logging.level.org.hibernate.SQL=WARN"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class OrderIntegrationTest {
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EntityScan("com.firststep.tcg")
    @EnableJpaRepositories(basePackageClasses = Accounts.class)
    @Import({CartService.class, OrderService.class, OrderController.class, SecurityConfig.class, ApiErrors.class})
    static class Config { }
    private static final String A = "orders-a@example.test";
    private static final String B = "orders-b@example.test";
    @Autowired MockMvc mvc;
    @Autowired OrderService service;
    @Autowired CartService cartService;
    @Autowired OrderRepository orders;
    @Autowired OrderItemRepository orderItems;
    @Autowired CartRepository carts;
    @Autowired CartItemRepository cartItems;
    @Autowired Accounts accounts;
    @Autowired ProductRepository products;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource datasource;
    @Autowired PlatformTransactionManager transactions;
    private Long productId;

    @BeforeEach void seed() throws Exception {
        selections.clear();
        try (var connection = datasource.getConnection()) {
            assertThat(connection.getMetaData().getURL()).startsWith("jdbc:h2:mem:order-tests");
        }
        orderItems.deleteAll(); orders.deleteAll(); cartItems.deleteAll(); carts.deleteAll(); products.deleteAll(); accounts.deleteAll();
        accounts.saveAndFlush(new Account(A, "A", "test-only", "CUSTOMER"));
        accounts.saveAndFlush(new Account(B, "B", "test-only", "CUSTOMER"));
        productId = products.saveAndFlush(new Product("Deck", "Original description", new BigDecimal("99.00"), 10)).getId();
    }
    private final java.util.concurrent.ConcurrentMap<String, java.util.List<Long>> selections = new java.util.concurrent.ConcurrentHashMap<>();
    private CheckoutRequest request(String key) { return requestFor(A, key); }
    private CheckoutRequest requestFor(String who, String key) {
        var ids = selections.computeIfAbsent(who + ":" + key, ignored -> cartService.get(who).items().stream().map(com.firststep.tcg.cart.CartItemResponse::id).toList());
        return new CheckoutRequest("ผู้รับทดสอบ", "0812345678", "ที่อยู่ทดสอบ กรุงเทพฯ", key, ids);
    }
    private org.springframework.test.web.servlet.ResultActions checkout(String who, String key) throws Exception {
        return mvc.perform(post("/api/customer/orders/checkout").with(user(who).roles("CUSTOMER")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(requestFor(who, key))));
    }

    @Test void createsSnapshotAtCurrentPriceDeductsStockAndClearsCartAtomically() throws Exception {
        cartService.add(A, productId, 2);
        jdbc.update("update products set price=123.45 where id=?", productId);
        var response = checkout(A, "checkout-1").andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.totalQuantity").value(2)).andExpect(jsonPath("$.totalPrice").value(246.90))
                .andExpect(jsonPath("$.items[0].unitPrice").value(123.45))
                .andExpect(jsonPath("$.recipient").value("ผู้รับทดสอบ")).andReturn();
        Long orderId = json.readTree(response.getResponse().getContentAsString()).get("id").asLong();
        assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(8);
        assertThat(cartService.get(A).items()).isEmpty();
        assertThat(orderItems.count()).isEqualTo(1);
        jdbc.update("update products set name='Changed',description='Changed',price=1,active=false where id=?", productId);
        mvc.perform(get("/api/customer/orders/{id}", orderId).with(user(A).roles("CUSTOMER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].name").value("Deck"))
                .andExpect(jsonPath("$.items[0].description").value("Original description"))
                .andExpect(jsonPath("$.totalPrice").value(246.90));
    }

    @Test void retryReturnsSameOrderWithoutChargingStockOrClearingNewCart() throws Exception {
        cartService.add(A, productId, 2);
        Long id = service.checkout(A, request("same-key")).order().id();
        cartService.add(A, productId, 1);
        checkout(A, "same-key").andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));
        assertThat(orders.count()).isEqualTo(1);
        assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(8);
        assertThat(cartService.get(A).totalQuantity()).isEqualTo(1);
    }

    @Test void reusedKeyWithDifferentShippingIs409AndKeyIsScopedToCustomer() throws Exception {
        cartService.add(A, productId, 1); service.checkout(A, request("shared-key"));
        var changed = new CheckoutRequest("Different", "0812345678", "New address", "shared-key", request("shared-key").selectedCartItemIds());
        mvc.perform(post("/api/customer/orders/checkout").with(user(A).roles("CUSTOMER")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(changed)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").isNotEmpty());
        cartService.add(B, productId, 1);
        checkout(B, "shared-key").andExpect(status().isCreated());
        assertThat(orders.count()).isEqualTo(2);
    }

    @Test void emptyCartDoesNotConsumeKey() throws Exception {
        checkout(A, "empty-key").andExpect(status().isBadRequest());
        cartService.add(A, productId, 1);
        // The rejected empty request consumed no key; explicitly choose the new line.
        selections.remove(A + ":empty-key");
        checkout(A, "empty-key").andExpect(status().isCreated());
    }

    @Test void rejectsUnavailableLineWithoutPartiallyDeductingOtherProducts() throws Exception {
        Long second = products.saveAndFlush(new Product("Other", null, BigDecimal.TEN, 10)).getId();
        cartService.add(A, productId, 2); cartService.add(A, second, 3);
        jdbc.update("update products set stock=1 where id=?", second);
        checkout(A, "stock-fail").andExpect(status().isConflict());
        assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(10);
        assertThat(cartService.get(A).totalQuantity()).isEqualTo(5);
        assertThat(orders.count()).isZero();
        jdbc.update("update products set stock=10,active=false where id=?", second);
        checkout(A, "inactive-fail").andExpect(status().isConflict());
        assertThat(orders.count()).isZero();
    }

    @Test void failureBeforeCommitRollsBackOrderStockAndCartAndAllowsRetry() {
        cartService.add(A, productId, 2);
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            service.checkout(A, request("rollback-key"));
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) { throw new IllegalStateException("simulated commit failure"); }
            });
        })).isInstanceOf(IllegalStateException.class);
        assertThat(orders.count()).isZero(); assertThat(orderItems.count()).isZero();
        assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(10);
        assertThat(cartService.get(A).totalQuantity()).isEqualTo(2);
        assertThat(service.checkout(A, request("rollback-key")).created()).isTrue();
    }

    @Test void paginatedListAndDetailAreOwnedAndSorted() throws Exception {
        cartService.add(A, productId, 1); Long first = service.checkout(A, request("first")).order().id();
        cartService.add(A, productId, 1); Long second = service.checkout(A, request("second")).order().id();
        cartService.add(B, productId, 1); service.checkout(B, requestFor(B, "other"));
        mvc.perform(get("/api/customer/orders").param("size", "1").with(user(A).roles("CUSTOMER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.totalPages").value(2)).andExpect(jsonPath("$.content[0].id").value(second));
        mvc.perform(get("/api/customer/orders").param("page", "1").param("size", "1").with(user(A).roles("CUSTOMER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content[0].id").value(first));
        mvc.perform(get("/api/customer/orders/{id}", first).with(user(B).roles("CUSTOMER"))).andExpect(status().isNotFound());
        mvc.perform(get("/api/customer/orders/999999").with(user(A).roles("CUSTOMER"))).andExpect(status().isNotFound());
        for (String query : List.of("page=-1", "size=0", "size=101")) {
            mvc.perform(get("/api/customer/orders?" + query).with(user(A).roles("CUSTOMER"))).andExpect(status().isBadRequest());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"recipient\":\" \",\"phone\":\"0812345678\",\"address\":\"Bangkok\",\"idempotencyKey\":\"key\"}",
        "{\"recipient\":\"A\",\"phone\":\"abc\",\"address\":\"Bangkok\",\"idempotencyKey\":\"key\"}",
        "{\"recipient\":\"A\",\"phone\":\"0812345678\",\"address\":\" \",\"idempotencyKey\":\"key\"}",
        "{\"recipient\":\"A\",\"phone\":\"0812345678\",\"address\":\"Bangkok\",\"idempotencyKey\":\"bad key\"}"})
    void validatesShippingAndKey(String body) throws Exception {
        mvc.perform(post("/api/customer/orders/checkout").with(user(A).roles("CUSTOMER")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        assertThat(orders.count()).isZero();
    }

    @Test void customerSecurityAndCsrfArePreserved() throws Exception {
        var body = json.writeValueAsString(request("secure"));
        for (var operation : List.of(get("/api/customer/orders"), get("/api/customer/orders/1"),
                post("/api/customer/orders/checkout").contentType(MediaType.APPLICATION_JSON).content(body))) {
            mvc.perform(operation.with(csrf())).andExpect(status().isUnauthorized());
            mvc.perform(operation.with(user("admin").roles("ADMIN")).with(csrf())).andExpect(status().isForbidden());
        }
        mvc.perform(post("/api/customer/orders/checkout").with(user(A).roles("CUSTOMER"))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
    }

    @Test void concurrentDuplicateCheckoutCreatesExactlyOneOrder() throws Exception {
        cartService.add(A, productId, 2);
        try (var executor = Executors.newFixedThreadPool(4)) {
            var start = new CountDownLatch(1);
            var results = new ArrayList<Future<OrderService.CheckoutResult>>();
            for (int i = 0; i < 4; i++) results.add(executor.submit(() -> { start.await(); return service.checkout(A, request("concurrent-key")); }));
            start.countDown();
            var responses = new ArrayList<OrderService.CheckoutResult>();
            for (var future : results) responses.add(future.get(15, TimeUnit.SECONDS));
            assertThat(responses.stream().filter(OrderService.CheckoutResult::created).count()).isEqualTo(1);
            assertThat(responses.stream().map(result -> result.order().id()).distinct().count()).isEqualTo(1);
        }
        assertThat(orders.count()).isEqualTo(1);
        assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(8);
    }

    @Test void competingCustomersCannotOversellLastUnit() throws Exception {
        jdbc.update("update products set stock=1 where id=?", productId);
        cartService.add(A, productId, 1); cartService.add(B, productId, 1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var futures = new ArrayList<Future<Boolean>>();
            for (String who : List.of(A, B)) futures.add(executor.submit(() -> {
                start.await();
                try { service.checkout(who, requestFor(who, "last-unit")); return true; }
                catch (org.springframework.web.server.ResponseStatusException ex) {
                    assertThat(ex.getStatusCode().value()).isEqualTo(409); return false;
                }
            }));
            start.countDown(); int successes = 0;
            for (var future : futures) if (future.get(15, TimeUnit.SECONDS)) successes++;
            assertThat(successes).isEqualTo(1);
        }
        assertThat(orders.count()).isEqualTo(1);
        assertThat(products.findById(productId).orElseThrow().getStock()).isZero();
        assertThat(cartItems.count()).isEqualTo(1);
    }

    @Test void oppositeCartInsertionOrderStillLocksProductsConsistently() throws Exception {
        Long second = products.saveAndFlush(new Product("Second", null, BigDecimal.TEN, 2)).getId();
        jdbc.update("update products set stock=2 where id=?", productId);
        cartService.add(A, productId, 1); cartService.add(A, second, 1);
        cartService.add(B, second, 1); cartService.add(B, productId, 1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var first = executor.submit(() -> { start.await(); return service.checkout(A, request("sorted-a")); });
            var other = executor.submit(() -> { start.await(); return service.checkout(B, requestFor(B, "sorted-b")); });
            start.countDown(); first.get(15, TimeUnit.SECONDS); other.get(15, TimeUnit.SECONDS);
        }
        assertThat(orders.count()).isEqualTo(2);
        assertThat(products.findById(productId).orElseThrow().getStock()).isZero();
        assertThat(products.findById(second).orElseThrow().getStock()).isZero();
    }
}
