package com.firststep.tcg;

import com.firststep.tcg.order.OrderRepository;
import com.firststep.tcg.cart.*;
import com.firststep.tcg.order.*;
import com.firststep.tcg.product.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.*;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Existing V3 test DB only. Keeps every pre-existing row and creates separate synthetic fixtures. */
@EnabledIfSystemProperty(named = "runOrderPostgresVerification", matches = "true")
@ActiveProfiles("order-postgres-verification")
@SpringBootTest(classes = OrderPostgresVerificationTest.Config.class, properties = {
        "spring.jpa.hibernate.ddl-auto=validate", "spring.flyway.enabled=false",
        "spring.flyway.baseline-on-migrate=false", "spring.flyway.clean-disabled=true", "spring.liquibase.enabled=false",
        "spring.jpa.open-in-view=false", "spring.jpa.database-platform=org.hibernate.dialect.PostgreSQLDialect",
        "spring.jpa.show-sql=false", "logging.level.root=WARN", "logging.level.org.hibernate.SQL=WARN",
        "logging.level.org.springframework.jdbc=WARN"
})
@AutoConfigureMockMvc
class OrderPostgresVerificationTest {
    private static final String DATABASE = "firststep_tcg_cart_rehearsal_test";
    private static final String URL = "jdbc:postgresql://127.0.0.1:5432/" + DATABASE;
    private static final List<String> LEGACY_TABLES = List.of("accounts", "products", "product_images", "carts", "cart_items", "flyway_schema_history");
    private static final Map<String, Map<String, String>> BASELINE = new LinkedHashMap<>();
    private static List<String> legacySchema;
    private static boolean attempted;
    private static boolean migrated;
    private static final DataSource TARGET = new AbstractDataSource() {
        @Override public Connection getConnection() throws SQLException {
            String password = System.getenv("DB_PASSWORD");
            if (password == null || password.isBlank()) throw new SQLException("Existing DB_PASSWORD required");
            Connection connection = DriverManager.getConnection(URL, "firststep_app", password);
            try (var statement = connection.createStatement(); var result = statement.executeQuery("SELECT current_database()")) {
                if (!result.next() || !DATABASE.equals(result.getString(1))) throw new SQLException("Unexpected target refused");
            } catch (SQLException ex) { connection.close(); throw ex; }
            return connection;
        }
        @Override public Connection getConnection(String username, String password) throws SQLException {
            throw new SQLException("Caller-supplied credentials refused");
        }
    };

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EntityScan("com.firststep.tcg")
    @EnableJpaRepositories(basePackageClasses = Accounts.class)
    @Import({OrderService.class, OrderController.class, CartService.class, SecurityConfig.class, ApiErrors.class})
    static class Config {
        @Bean DataSource dataSource(Environment environment) {
            if (!migrated || !"validate".equals(environment.getProperty("spring.jpa.hibernate.ddl-auto")) ||
                    !"false".equals(environment.getProperty("spring.flyway.enabled"))) {
                throw new IllegalStateException("Verified migration + validate-only test configuration required");
            }
            return TARGET;
        }
    }

    private static List<String> rows(Connection connection, String sql) throws SQLException {
        var values = new ArrayList<String>();
        try (var statement = connection.createStatement(); var result = statement.executeQuery(sql)) {
            while (result.next()) values.add(result.getString(1));
        }
        return values;
    }
    private static Map<String, String> fingerprints(Connection connection, String table) throws SQLException {
        if (!LEGACY_TABLES.contains(table)) throw new IllegalArgumentException("Unexpected table");
        String key = table.equals("product_images") ? "product_id::text || ':' || position::text" : table.equals("flyway_schema_history") ? "installed_rank::text" : "id::text";
        var result = new LinkedHashMap<String, String>();
        try (var statement = connection.createStatement(); var data = statement.executeQuery("SELECT " + key + ",md5(row_to_json(t)::text) FROM public." + table + " t")) {
            while (data.next()) result.put(data.getString(1), data.getString(2));
        }
        return result;
    }
    private static List<String> oldSchema(Connection connection) throws SQLException {
        var result = new ArrayList<String>();
        String tables = "'accounts','products','product_images','carts','cart_items'";
        result.addAll(rows(connection, "SELECT row_to_json(c)::text FROM (SELECT table_name,column_name,data_type,character_maximum_length,numeric_precision,numeric_scale,datetime_precision,is_nullable,is_identity,identity_generation,column_default FROM information_schema.columns WHERE table_schema='public' AND table_name IN (" + tables + ") ORDER BY table_name,ordinal_position)c"));
        result.addAll(rows(connection, "SELECT c.conrelid::regclass::text||'|'||c.conname||'|'||pg_get_constraintdef(c.oid)||'|'||c.convalidated::text FROM pg_constraint c JOIN pg_class t ON t.oid=c.conrelid JOIN pg_namespace n ON n.oid=t.relnamespace WHERE n.nspname='public' AND t.relname IN (" + tables + ") ORDER BY t.relname,c.conname"));
        result.addAll(rows(connection, "SELECT indexdef FROM pg_indexes WHERE schemaname='public' AND tablename IN (" + tables + ") ORDER BY tablename,indexname"));
        return result;
    }

    @DynamicPropertySource static synchronized void migrateV4(DynamicPropertyRegistry registry) throws Exception {
        if (migrated) return;
        if (attempted) throw new IllegalStateException("Previous attempt failed; automatic retry refused");
        attempted = true;
        try (var connection = TARGET.getConnection()) {
            connection.setReadOnly(true);
            assertThat(rows(connection, "SELECT version||'|'||type||'|'||success::text FROM public.flyway_schema_history ORDER BY installed_rank"))
                    .containsExactly("1|SQL|true", "2|SQL|true", "3|SQL|true");
            assertThat(rows(connection, "SELECT table_name FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE' ORDER BY table_name"))
                    .containsExactly("accounts", "cart_items", "carts", "flyway_schema_history", "product_images", "products");
            assertThat(rows(connection, "SELECT count(*)::text FROM information_schema.columns WHERE table_schema='public' AND table_name <> 'flyway_schema_history'"))
                    .containsExactly("22");
            for (String table : LEGACY_TABLES) BASELINE.put(table, fingerprints(connection, table));
            legacySchema = oldSchema(connection);
        }
        var flyway = Flyway.configure().dataSource(TARGET).locations("classpath:db/migration")
                .target("4").baselineOnMigrate(false).cleanDisabled(true).load();
        assertThat(Arrays.stream(flyway.info().pending()).map(info -> info.getVersion().getVersion()).toList())
                .as("Only V4 may be pending").containsExactly("4");
        // Standalone validate rejects pending migrations by default. Permit only the
        // pending V4 already checked above while still validating all applied checksums.
        Flyway.configure().dataSource(TARGET).locations("classpath:db/migration").target("4")
                .baselineOnMigrate(false).cleanDisabled(true).ignoreMigrationPatterns("*:pending").load().validate();
        var result = flyway.migrate();
        assertThat(result.migrationsExecuted).isEqualTo(1);
        flyway.validate();
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("4");
        migrated = true;
        verifyPreservation();
        System.out.println("M4.2: verified test target, V3 -> V4 only, Flyway checksums and legacy fingerprints PASS");
    }

    @AfterAll static void verifyPreservation() throws Exception {
        if (BASELINE.isEmpty()) return;
        try (var connection = TARGET.getConnection()) {
            connection.setReadOnly(true);
            for (String table : LEGACY_TABLES) {
                assertThat(fingerprints(connection, table)).as("Pre-existing rows preserved: " + table).containsAllEntriesOf(BASELINE.get(table));
            }
            assertThat(oldSchema(connection)).as("Legacy schema unchanged").isEqualTo(legacySchema);
        }
        System.out.println("M4.2: pre-existing synthetic rows + V1/V2/V3 history + legacy schema preservation PASS");
    }

    @Autowired MockMvc mvc;
    @Autowired Accounts accounts;
    @Autowired ProductRepository products;
    @Autowired CartService cart;
    @Autowired OrderService service;
    @Autowired OrderRepository orders;
    @Autowired OrderItemRepository orderItems;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired PlatformTransactionManager transactions;
    private String a;
    private String b;
    private Long productId;
    private Long accountId;

    @BeforeEach void seedNewFixturesOnly() {
        selections.clear();
        assertThat(migrated).isTrue();
        String run = UUID.randomUUID().toString();
        a = "m42-a-" + run + "@example.test"; b = "m42-b-" + run + "@example.test";
        accountId = accounts.saveAndFlush(new Account(a, "M4.2 test A", "test-only", "CUSTOMER")).getId();
        accounts.saveAndFlush(new Account(b, "M4.2 test B", "test-only", "CUSTOMER"));
        productId = products.saveAndFlush(new Product("M4.2 test Deck", "Snapshot description", new BigDecimal("99.00"), 10)).getId();
    }
    private final java.util.concurrent.ConcurrentMap<String, java.util.List<Long>> selections = new java.util.concurrent.ConcurrentHashMap<>();
    private CheckoutRequest request(String key) { return requestFor(a, key); }
    private CheckoutRequest requestFor(String who, String key) {
        var ids = selections.computeIfAbsent(who + ":" + key, ignored -> cart.get(who).items().stream().map(com.firststep.tcg.cart.CartItemResponse::id).toList());
        return new CheckoutRequest("ผู้รับทดสอบ", "0812345678", "ที่อยู่ทดสอบ กรุงเทพฯ", key, ids);
    }

    @Test void v4MetadataConstraintsIndexesAndHibernateValidation() {
        assertThat(jdbc.queryForList("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank", String.class)).containsExactly("1", "2", "3", "4");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE' AND table_name <> 'flyway_schema_history'", Long.class)).isEqualTo(7);
        assertThat(jdbc.queryForList("SELECT conname FROM pg_constraint WHERE conrelid IN ('public.orders'::regclass,'public.order_items'::regclass) AND convalidated", String.class))
                .containsExactlyInAnyOrder("orders_pkey", "fk_orders_account", "uk_orders_account_key", "ck_orders_status", "ck_orders_quantity", "ck_orders_total",
                        "order_items_pkey", "fk_order_items_order", "fk_order_items_product", "uk_order_items_order_product", "ck_order_items_quantity", "ck_order_items_price", "ck_order_items_subtotal");
        assertThat(jdbc.queryForList("SELECT indexname FROM pg_indexes WHERE schemaname='public' AND tablename IN ('orders','order_items')", String.class))
                .contains("orders_pkey", "uk_orders_account_key", "ix_orders_account_created", "order_items_pkey", "uk_order_items_order_product", "ix_order_items_product");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema='public' AND table_name IN ('orders','order_items') AND column_name='id' AND is_identity='YES' AND identity_generation='BY DEFAULT'", Long.class)).isEqualTo(2);
    }

    @Test void checkoutSnapshotsDeductsStockClearsCartAndRestrictsOwnership() throws Exception {
        cart.add(a, productId, 2);
        jdbc.update("update products set price=123.45 where id=?", productId);
        var result = mvc.perform(post("/api/customer/orders/checkout").with(user(a).roles("CUSTOMER")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(request("snapshot"))))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
                .andExpect(jsonPath("$.totalPrice").value(246.90)).andReturn();
        Long id = json.readTree(result.getResponse().getContentAsString()).get("id").asLong();
        assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(8);
        assertThat(cart.get(a).items()).isEmpty();
        jdbc.update("update products set name='Changed by M4.2 test', price=1 where id=?", productId);
        mvc.perform(get("/api/customer/orders/{id}", id).with(user(a).roles("CUSTOMER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].name").value("M4.2 test Deck"))
                .andExpect(jsonPath("$.items[0].unitPrice").value(123.45));
        mvc.perform(get("/api/customer/orders/{id}", id).with(user(b).roles("CUSTOMER"))).andExpect(status().isNotFound());
        mvc.perform(get("/api/customer/orders").with(user(b).roles("CUSTOMER"))).andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test void replayPreservesNewCartAndConflictingBodyIs409() throws Exception {
        cart.add(a, productId, 2);
        Long id = service.checkout(a, request("replay")).order().id();
        cart.add(a, productId, 1);
        mvc.perform(post("/api/customer/orders/checkout").with(user(a).roles("CUSTOMER")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(request("replay"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));
        assertThat(cart.get(a).totalQuantity()).isEqualTo(1);
        assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(8);
        assertThatThrownBy(() -> service.checkout(a, new CheckoutRequest("Other recipient", "0812345678", "Other address", "replay", request("replay").selectedCartItemIds())))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .satisfies(ex -> assertThat(((org.springframework.web.server.ResponseStatusException) ex).getStatusCode().value()).isEqualTo(409));
    }

    @Test void concurrentSameKeyCreatesExactlyOneOrderAndOneDeduction() throws Exception {
        cart.add(a, productId, 2);
        try (var executor = Executors.newFixedThreadPool(4)) {
            var start = new CountDownLatch(1);
            var futures = new ArrayList<Future<OrderService.CheckoutResult>>();
            for (int i = 0; i < 4; i++) futures.add(executor.submit(() -> { start.await(); return service.checkout(a, request("concurrent")); }));
            start.countDown();
            var results = new ArrayList<OrderService.CheckoutResult>();
            for (var future : futures) results.add(future.get(20, TimeUnit.SECONDS));
            assertThat(results.stream().filter(OrderService.CheckoutResult::created).count()).isEqualTo(1);
            assertThat(results.stream().map(result -> result.order().id()).distinct().count()).isEqualTo(1);
        }
        assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(8);
        assertThat(service.list(a, 0, 12).totalElements()).isEqualTo(1);
    }

    @Test void lastUnitCannotBeOversoldBetweenCustomers() throws Exception {
        jdbc.update("update products set stock=1 where id=?", productId);
        cart.add(a, productId, 1); cart.add(b, productId, 1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var futures = new ArrayList<Future<Boolean>>();
            for (String who : List.of(a, b)) futures.add(executor.submit(() -> {
                start.await();
                try { service.checkout(who, requestFor(who, "last-unit")); return true; }
                catch (org.springframework.web.server.ResponseStatusException ex) {
                    assertThat(ex.getStatusCode().value()).isEqualTo(409); return false;
                }
            }));
            start.countDown(); int successes = 0;
            for (var future : futures) if (future.get(20, TimeUnit.SECONDS)) successes++;
            assertThat(successes).isEqualTo(1);
        }
        assertThat(products.findById(productId).orElseThrow().getStock()).isZero();
        assertThat(service.list(a, 0, 12).totalElements() + service.list(b, 0, 12).totalElements()).isEqualTo(1);
        assertThat(cart.get(a).totalQuantity() + cart.get(b).totalQuantity()).isEqualTo(1);
    }

    @Test void rollbackRestoresStockCartAndOrderAndRetryWorks() {
        cart.add(a, productId, 2);
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            service.checkout(a, request("rollback"));
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) { throw new IllegalStateException("simulated failure before commit"); }
            });
        })).isInstanceOf(IllegalStateException.class);
        assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(10);
        assertThat(cart.get(a).totalQuantity()).isEqualTo(2);
        assertThat(service.list(a, 0, 12).totalElements()).isZero();
        assertThat(service.checkout(a, request("rollback")).created()).isTrue();
    }

    @Test void oppositeCartOrderUsesConsistentProductLocks() throws Exception {
        Long second = products.saveAndFlush(new Product("M4.2 second", null, BigDecimal.TEN, 2)).getId();
        jdbc.update("update products set stock=2 where id=?", productId);
        cart.add(a, productId, 1); cart.add(a, second, 1);
        cart.add(b, second, 1); cart.add(b, productId, 1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var first = executor.submit(() -> { start.await(); return service.checkout(a, request("sorted-a")); });
            var other = executor.submit(() -> { start.await(); return service.checkout(b, requestFor(b, "sorted-b")); });
            start.countDown(); first.get(20, TimeUnit.SECONDS); other.get(20, TimeUnit.SECONDS);
        }
        assertThat(products.findById(productId).orElseThrow().getStock()).isZero();
        assertThat(products.findById(second).orElseThrow().getStock()).isZero();
    }

    @Test void guestAdminAndMissingCsrfCannotCheckout() throws Exception {
        String body = json.writeValueAsString(request("security"));
        mvc.perform(post("/api/customer/orders/checkout").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/customer/orders/checkout").with(user("admin").roles("ADMIN")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        mvc.perform(post("/api/customer/orders/checkout").with(user(a).roles("CUSTOMER")).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        assertThat(service.list(a, 0, 12).totalElements()).isZero();
    }

    @Test void v4ConstraintsRejectInvalidValuesOnNewFixturesOnly() {
        cart.add(a, productId, 1);
        Long orderId = service.checkout(a, request("constraints")).order().id();
        for (String sql : List.of("update orders set status='PAID' where id=?", "update orders set total_price=-1 where id=?",
                "update orders set total_quantity=0 where id=?")) {
            assertThatThrownBy(() -> jdbc.update(sql, orderId)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        }
        Long itemId = jdbc.queryForObject("select id from order_items where order_id=?", Long.class, orderId);
        for (String sql : List.of("update order_items set quantity=0 where id=?", "update order_items set unit_price=-1 where id=?", "update order_items set subtotal=0 where id=?")) {
            assertThatThrownBy(() -> jdbc.update(sql, itemId)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        }
        assertThat(service.detail(a, orderId).totalPrice()).isEqualByComparingTo("99.00");
    }
}
