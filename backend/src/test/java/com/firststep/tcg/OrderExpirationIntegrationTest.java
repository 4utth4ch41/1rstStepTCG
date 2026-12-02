package com.firststep.tcg;

import com.firststep.tcg.order.OrderRepository;
import com.firststep.tcg.cart.*;
import com.firststep.tcg.order.*;
import com.firststep.tcg.product.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import org.springframework.transaction.support.*;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = OrderExpirationIntegrationTest.Config.class, properties = {
        "spring.datasource.url=jdbc:h2:mem:order-expiration-tests;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
        "spring.datasource.username=sa", "spring.datasource.password=", "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect", "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.open-in-view=false", "spring.flyway.enabled=false", "spring.liquibase.enabled=false",
        "app.orders.expiration-enabled=false", "logging.level.root=WARN", "logging.level.org.hibernate.SQL=WARN"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class OrderExpirationIntegrationTest {
    static final Instant BASE = Instant.parse("2030-01-01T00:00:00Z");
    static final String A = "expiration-a@example.test";
    static final String B = "expiration-b@example.test";
    static class MutableClock extends Clock {
        private final AtomicReference<Instant> now = new AtomicReference<>(BASE);
        void set(Instant value) { now.set(value); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now.get(), zone); }
        @Override public Instant instant() { return now.get(); }
    }
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EntityScan("com.firststep.tcg")
    @EnableJpaRepositories(basePackageClasses = Accounts.class)
    @Import({CartService.class, OrderService.class, OrderController.class, SecurityConfig.class, ApiErrors.class})
    static class Config {
        @Bean @Primary MutableClock testClock() { return new MutableClock(); }
    }
    @Autowired MockMvc mvc;
    @Autowired MutableClock clock;
    @Autowired Accounts accounts;
    @Autowired ProductRepository products;
    @Autowired CartRepository carts;
    @Autowired CartItemRepository cartItems;
    @Autowired OrderRepository orders;
    @Autowired OrderItemRepository orderItems;
    @Autowired CartService cart;
    @Autowired OrderService service;
    @Autowired OrderLifecycleService lifecycle;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired DataSource datasource;
    private Long productId;
    @BeforeEach void seed() throws Exception {
        selections.clear();
        try (var connection = datasource.getConnection()) {
            assertThat(connection.getMetaData().getURL()).startsWith("jdbc:h2:mem:order-expiration-tests");
        }
        clock.set(BASE);
        orderItems.deleteAll(); orders.deleteAll(); cartItems.deleteAll(); carts.deleteAll(); products.deleteAll(); accounts.deleteAll();
        accounts.saveAndFlush(new Account(A, "A", "test-only", "CUSTOMER"));
        accounts.saveAndFlush(new Account(B, "B", "test-only", "CUSTOMER"));
        productId = products.saveAndFlush(new Product("Expiration test", null, new BigDecimal("99.00"), 10)).getId();
    }
    private final java.util.concurrent.ConcurrentMap<String, java.util.List<Long>> selections = new java.util.concurrent.ConcurrentHashMap<>();
    private CheckoutRequest request(String key) { return requestFor(A, key); }
    private CheckoutRequest requestFor(String who, String key) {
        var ids = selections.computeIfAbsent(who + ":" + key, ignored -> cart.get(who).items().stream().map(com.firststep.tcg.cart.CartItemResponse::id).toList());
        return new CheckoutRequest("Test", "0812345678", "Bangkok", key, ids);
    }
    private Long checkout() { cart.add(A, productId, 2); return service.checkout(A, request("expiry-key")).order().id(); }
    private int stock() { return products.findById(productId).orElseThrow().getStock(); }
    private OrderStatus orderStatus(Long id) { return orders.findById(id).orElseThrow().getStatus(); }
    private OrderExpirationScheduler scheduler() { return new OrderExpirationScheduler(orders, lifecycle, clock); }

    private void rejectPayment(Long id) {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            var order = lifecycle.lockOwned(A, id);
            order.submitPayment(BASE.plusSeconds(1));
            order.rejectPayment();
        });
    }

    @Test void rejectedDeadlineAndRepeatedSchedulerRecoverExactlyOnce() {
        Long id = checkout(); rejectPayment(id);
        clock.set(BASE.plusSeconds(600).minusNanos(1)); scheduler().expireOverdue();
        assertThat(orderStatus(id)).isEqualTo(OrderStatus.PAYMENT_REJECTED);
        assertThat(stock()).isEqualTo(8);
        clock.set(BASE.plusSeconds(600)); scheduler().expireOverdue();
        Instant restored = orders.findById(id).orElseThrow().getStockRestoredAt();
        scheduler().expireOverdue(); scheduler().expireOverdue();
        assertThat(lifecycle.expire(id)).isFalse();
        assertThat(lifecycle.cancel(A, id).status()).isEqualTo(OrderStatus.EXPIRED);
        assertThat(stock()).isEqualTo(10);
        assertThat(restored).isEqualTo(BASE.plusSeconds(600));
        assertThat(orders.findById(id).orElseThrow().getStockRestoredAt()).isEqualTo(restored);
    }

    @Test void rejectedRepeatedCancellationRecoversOnlyOnce() {
        Long id = checkout(); rejectPayment(id);
        clock.set(BASE.plusSeconds(599));
        assertThat(lifecycle.cancel(A, id).status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(lifecycle.cancel(A, id).status()).isEqualTo(OrderStatus.CANCELLED);
        clock.set(BASE.plusSeconds(700)); scheduler().expireOverdue();
        assertThat(lifecycle.expire(id)).isFalse();
        assertThat(stock()).isEqualTo(10);
    }

    @Test void rejectedConcurrentCancelAndExpireRestoreOnlyOnce() throws Exception {
        Long id = checkout(); rejectPayment(id); clock.set(BASE.plusSeconds(600));
        try (var executor = Executors.newFixedThreadPool(4)) {
            var start = new CountDownLatch(1); var futures = new ArrayList<Future<?>>();
            futures.add(executor.submit(() -> { start.await(); return lifecycle.cancel(A, id); }));
            futures.add(executor.submit(() -> { start.await(); return lifecycle.expire(id); }));
            futures.add(executor.submit(() -> { start.await(); scheduler().expireOverdue(); return null; }));
            futures.add(executor.submit(() -> { start.await(); return lifecycle.cancel(A, id); }));
            start.countDown(); for (var future : futures) future.get(15, TimeUnit.SECONDS);
        }
        assertThat(orderStatus(id)).isEqualTo(OrderStatus.EXPIRED);
        assertThat(stock()).isEqualTo(10);
        assertThat(orders.findById(id).orElseThrow().getStockRestoredAt()).isEqualTo(BASE.plusSeconds(600));
    }

    @Test void reviewAndPaidOrdersNeverExpireOrRecoverStock() {
        Long id = checkout();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> lifecycle.lockOwned(A, id).submitPayment(BASE.plusSeconds(1)));
        clock.set(BASE.plusSeconds(700)); scheduler().expireOverdue();
        assertThat(lifecycle.expire(id)).isFalse();
        assertThatThrownBy(() -> lifecycle.cancel(A, id)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> lifecycle.lockOwned(A, id).approvePayment());
        scheduler().expireOverdue(); assertThat(lifecycle.expire(id)).isFalse();
        assertThat(lifecycle.cancel(A, id).status()).isEqualTo(OrderStatus.PAID);
        assertThat(stock()).isEqualTo(8);
        assertThat(orders.findById(id).orElseThrow().getStockRestoredAt()).isNull();
    }

    @Test void staleSchedulerCandidatesAreRecheckedAfterResubmissionAndApproval() {
        Long id = checkout(); rejectPayment(id);
        var candidates = org.mockito.Mockito.mock(OrderRepository.class);
        org.mockito.Mockito.when(candidates.findDueIds(org.mockito.ArgumentMatchers.eq(OrderStatus.PAYMENT_REJECTED), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
            .thenAnswer(invocation -> {
                // Resubmission wins before the worker obtains owner/order locks.
                new TransactionTemplate(transactions).executeWithoutResult(tx -> lifecycle.lockOwned(A, id).submitPayment(BASE.plusSeconds(599)));
                return List.of(id);
            });
        clock.set(BASE.plusSeconds(600));
        new OrderExpirationScheduler(candidates, lifecycle, clock).expireOverdue();
        assertThat(orderStatus(id)).isEqualTo(OrderStatus.PAYMENT_REVIEW);
        new TransactionTemplate(transactions).executeWithoutResult(tx -> lifecycle.lockOwned(A, id).approvePayment());
        // Simulate another already-selected stale worker after approval.
        assertThat(lifecycle.expire(id)).isFalse();
        assertThat(stock()).isEqualTo(8);
        assertThat(orders.findById(id).orElseThrow().getStockRestoredAt()).isNull();
    }

    @Test void rejectedRecoveryRollsBackStockAndMarkerOnFailure() {
        Long id = checkout(); rejectPayment(id); clock.set(BASE.plusSeconds(600));
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            lifecycle.expire(id);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) { throw new IllegalStateException("simulated commit failure"); }
            });
        })).isInstanceOf(IllegalStateException.class);
        assertThat(orderStatus(id)).isEqualTo(OrderStatus.PAYMENT_REJECTED);
        assertThat(stock()).isEqualTo(8);
        assertThat(orders.findById(id).orElseThrow().getStockRestoredAt()).isNull();
        scheduler().expireOverdue(); assertThat(stock()).isEqualTo(10);
    }

    @Test void defaultTenMinuteDeadlineAndServerTimeArePersistedAndReturned() throws Exception {
        Long id = checkout();
        assertThat(orders.findById(id).orElseThrow().getExpiresAt()).isEqualTo(BASE.plusSeconds(600));
        mvc.perform(get("/api/customer/orders/{id}", id).with(user(A).roles("CUSTOMER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.expiresAt").value("2030-01-01T00:10:00Z"))
                .andExpect(jsonPath("$.serverTime").value("2030-01-01T00:00:00Z"));
        mvc.perform(get("/api/customer/orders").with(user(A).roles("CUSTOMER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.serverTime").value("2030-01-01T00:00:00Z"))
                .andExpect(jsonPath("$.content[0].expiresAt").value("2030-01-01T00:10:00Z"));
    }
    @Test void deadlinePolicyIsConfigurableAndRejectsNonPositiveValues() {
        assertThat(new OrderTimeConfiguration.PaymentDeadline(Duration.ofSeconds(90)).expiresAt(BASE)).isEqualTo(BASE.plusSeconds(90));
        assertThatThrownBy(() -> new OrderTimeConfiguration.PaymentDeadline(Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OrderTimeConfiguration.PaymentDeadline(Duration.ofSeconds(-1))).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void oneNanosecondBeforeDeadlineRemainsPayableAtDeadlineItExpiresWithoutScheduler() {
        Long id = checkout();
        clock.set(BASE.plusSeconds(600).minusNanos(1));
        assertThat(lifecycle.requirePayable(A, id).status()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(stock()).isEqualTo(8);
        clock.set(BASE.plusSeconds(600));
        assertThatThrownBy(() -> lifecycle.requirePayable(A, id)).isInstanceOf(OrderNotPayableException.class);
        // Intentional 409 must not roll back the expiry and stock restoration.
        assertThat(orderStatus(id)).isEqualTo(OrderStatus.EXPIRED);
        assertThat(stock()).isEqualTo(10);
        assertThat(orders.findById(id).orElseThrow().getStockRestoredAt()).isEqualTo(BASE.plusSeconds(600));
        assertThatThrownBy(() -> lifecycle.requirePayable(A, id)).isInstanceOf(OrderNotPayableException.class);
        assertThat(stock()).isEqualTo(10);
    }
    @Test void cancelBeforeDeadlineRecoversOnceAndDoesNotRefillCart() throws Exception {
        Long id = checkout();
        clock.set(BASE.plusSeconds(599));
        for (int i = 0; i < 2; i++) mvc.perform(post("/api/customer/orders/{id}/cancel", id).with(user(A).roles("CUSTOMER")).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        assertThat(stock()).isEqualTo(10); assertThat(cart.get(A).items()).isEmpty();
        clock.set(BASE.plusSeconds(700)); scheduler().expireOverdue();
        assertThat(orderStatus(id)).isEqualTo(OrderStatus.CANCELLED); assertThat(stock()).isEqualTo(10);
    }
    @Test void overdueCancellationReturnsExpiredNotCancelled() {
        Long id = checkout(); clock.set(BASE.plusSeconds(601));
        assertThat(lifecycle.cancel(A, id).status()).isEqualTo(OrderStatus.EXPIRED);
        assertThat(stock()).isEqualTo(10);
    }
    @Test void detailAndListReconcileOverdueOrdersBeforeScheduler() {
        Long first = checkout();
        cart.add(A, productId, 1); Long second = service.checkout(A, request("second")).order().id();
        clock.set(BASE.plusSeconds(600));
        assertThat(service.detail(A, first).status()).isEqualTo(OrderStatus.EXPIRED);
        assertThat(service.list(A, 0, 12).content()).allSatisfy(order -> assertThat(order.status()).isEqualTo(OrderStatus.EXPIRED));
        assertThat(orderStatus(second)).isEqualTo(OrderStatus.EXPIRED); assertThat(stock()).isEqualTo(10);
    }
    @Test void idempotentCheckoutReplayReturnsExpiredOrderWithoutNewDeduction() {
        Long id = checkout(); clock.set(BASE.plusSeconds(600));
        var replay = service.checkout(A, request("expiry-key"));
        assertThat(replay.created()).isFalse(); assertThat(replay.order().id()).isEqualTo(id);
        assertThat(replay.order().status()).isEqualTo(OrderStatus.EXPIRED); assertThat(stock()).isEqualTo(10);
    }
    @Test void schedulerSkipsNotDueAndRepeatedRunsRecoverOnlyOnce() {
        Long id = checkout(); clock.set(BASE.plusSeconds(599)); scheduler().expireOverdue();
        assertThat(orderStatus(id)).isEqualTo(OrderStatus.PENDING_PAYMENT);
        clock.set(BASE.plusSeconds(600)); scheduler().expireOverdue(); scheduler().expireOverdue();
        assertThat(orderStatus(id)).isEqualTo(OrderStatus.EXPIRED); assertThat(stock()).isEqualTo(10);
    }
    @Test void cancelVsExpireConcurrencyRestoresExactlyOnce() throws Exception {
        Long id = checkout(); clock.set(BASE.plusSeconds(600));
        try (var executor = Executors.newFixedThreadPool(4)) {
            var start = new CountDownLatch(1); var futures = new ArrayList<Future<?>>();
            futures.add(executor.submit(() -> { start.await(); return lifecycle.cancel(A, id); }));
            futures.add(executor.submit(() -> { start.await(); return lifecycle.expire(id); }));
            futures.add(executor.submit(() -> { start.await(); scheduler().expireOverdue(); return null; }));
            futures.add(executor.submit(() -> { start.await(); return lifecycle.cancel(A, id); }));
            start.countDown(); for (var future : futures) future.get(15, TimeUnit.SECONDS);
        }
        assertThat(orderStatus(id)).isEqualTo(OrderStatus.EXPIRED); assertThat(stock()).isEqualTo(10);
    }
    @Test void concurrentCancellationRestoresExactlyOnce() throws Exception {
        Long id = checkout();
        try (var executor = Executors.newFixedThreadPool(4)) {
            var start = new CountDownLatch(1); var futures = new ArrayList<Future<?>>();
            for (int i = 0; i < 4; i++) futures.add(executor.submit(() -> { start.await(); return lifecycle.cancel(A, id); }));
            start.countDown(); for (var future : futures) future.get(15, TimeUnit.SECONDS);
        }
        assertThat(orderStatus(id)).isEqualTo(OrderStatus.CANCELLED); assertThat(stock()).isEqualTo(10);
    }
    @Test void concurrentRecoveryAndAnotherCustomersCheckoutDoNotLoseStock() throws Exception {
        Long id = checkout(); cart.add(B, productId, 8); clock.set(BASE.plusSeconds(600));
        try (var executor = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var expire = executor.submit(() -> { start.await(); return lifecycle.expire(id); });
            var buy = executor.submit(() -> { start.await(); return service.checkout(B, requestFor(B, "other-customer")); });
            start.countDown(); expire.get(15, TimeUnit.SECONDS); buy.get(15, TimeUnit.SECONDS);
        }
        assertThat(stock()).isEqualTo(2); assertThat(orderStatus(id)).isEqualTo(OrderStatus.EXPIRED);
    }
    @Test void recoveryRollbackRestoresPendingStateAndRetryCanRecover() {
        Long id = checkout();
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            lifecycle.cancel(A, id);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) { throw new IllegalStateException("simulated recovery commit failure"); }
            });
        })).isInstanceOf(IllegalStateException.class);
        assertThat(orderStatus(id)).isEqualTo(OrderStatus.PENDING_PAYMENT); assertThat(stock()).isEqualTo(8);
        assertThat(orders.findById(id).orElseThrow().getStockRestoredAt()).isNull();
        lifecycle.cancel(A, id); assertThat(stock()).isEqualTo(10);
    }
    @Test void stockOverflowRollsBackAllProductRecoveryAndState() {
        Long second = products.saveAndFlush(new Product("Second", null, BigDecimal.TEN, Integer.MAX_VALUE)).getId();
        cart.add(A, productId, 2); cart.add(A, second, 1);
        Long id = service.checkout(A, request("overflow")).order().id();
        jdbc.update("update products set stock=? where id=?", Integer.MAX_VALUE, second);
        assertThatThrownBy(() -> lifecycle.cancel(A, id)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(stock()).isEqualTo(8); assertThat(orderStatus(id)).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(orders.findById(id).orElseThrow().getStockRestoredAt()).isNull();
    }
    @Test void recoveryDoesNotReenableInactiveProduct() {
        Long id = checkout(); jdbc.update("update products set active=false where id=?", productId);
        lifecycle.cancel(A, id);
        assertThat(stock()).isEqualTo(10); assertThat(products.findById(productId).orElseThrow().isActive()).isFalse();
    }
    @Test void cancellationEnforcesOwnershipRoleAndCsrf() throws Exception {
        Long id = checkout();
        mvc.perform(post("/api/customer/orders/{id}/cancel", id).with(user(B).roles("CUSTOMER")).with(csrf())).andExpect(status().isNotFound());
        mvc.perform(post("/api/customer/orders/{id}/cancel", id).with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/customer/orders/{id}/cancel", id).with(user("admin").roles("ADMIN")).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(post("/api/customer/orders/{id}/cancel", id).with(user(A).roles("CUSTOMER"))).andExpect(status().isForbidden());
        mvc.perform(post("/api/customer/orders/999999/cancel").with(user(A).roles("CUSTOMER")).with(csrf())).andExpect(status().isNotFound());
        assertThat(stock()).isEqualTo(8); assertThat(orderStatus(id)).isEqualTo(OrderStatus.PENDING_PAYMENT);
    }

    @Test void paginatedRecoveryCommitsEachOrderSeparately() {
        Long first = checkout();
        Long secondProduct = products.saveAndFlush(new Product("Page second", null, BigDecimal.TEN, 10)).getId();
        cart.add(A, secondProduct, 1);
        Long second = service.checkout(A, request("page-second")).order().id();
        clock.set(BASE.plusSeconds(600));
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            assertThat(service.list(A, 0, 12).content()).allSatisfy(order -> assertThat(order.status()).isEqualTo(OrderStatus.EXPIRED));
            throw new IllegalStateException("caller transaction fails after listing");
        })).isInstanceOf(IllegalStateException.class);
        // List reconciliation is independent of the caller, so its product locks
        // and state changes do not survive beyond each individual order transaction.
        assertThat(orderStatus(first)).isEqualTo(OrderStatus.EXPIRED);
        assertThat(orderStatus(second)).isEqualTo(OrderStatus.EXPIRED);
        assertThat(stock()).isEqualTo(10);
        assertThat(products.findById(secondProduct).orElseThrow().getStock()).isEqualTo(10);
    }

    @Test void paginatedRecoveryAndCheckoutUseIndependentOrderTransactions() throws Exception {
        cart.add(A, productId, 1); service.checkout(A, request("page-first"));
        Long second = products.saveAndFlush(new Product("Page second", null, BigDecimal.TEN, 10)).getId();
        cart.add(A, second, 1); service.checkout(A, request("page-second"));
        cart.add(B, productId, 3); cart.add(B, second, 3);
        clock.set(BASE.plusSeconds(600));
        try (var executor = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var list = executor.submit(() -> { start.await(); return service.list(A, 0, 12); });
            var buy = executor.submit(() -> { start.await(); return service.checkout(B, requestFor(B, "page-competing")); });
            start.countDown();
            assertThat(list.get(15, TimeUnit.SECONDS).content()).allSatisfy(order -> assertThat(order.status()).isEqualTo(OrderStatus.EXPIRED));
            assertThat(buy.get(15, TimeUnit.SECONDS).created()).isTrue();
        }
        assertThat(stock()).isEqualTo(7);
        assertThat(products.findById(second).orElseThrow().getStock()).isEqualTo(7);
    }
}
