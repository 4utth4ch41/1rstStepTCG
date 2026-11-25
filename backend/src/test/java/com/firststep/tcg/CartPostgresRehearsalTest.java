package com.firststep.tcg;

import com.firststep.tcg.cart.*;
import com.firststep.tcg.product.Product;
import java.math.BigDecimal;
import java.sql.*;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.datasource.AbstractDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.*;

/** Fresh database only. Never resets or resumes an existing database, even this allowlisted one. */
@EnabledIfSystemProperty(named = "runCartPostgresRehearsal", matches = "true")
@ActiveProfiles(value = "cart-postgres-rehearsal", inheritProfiles = false)
@SpringBootTest(classes = CartPostgresRehearsalTest.Config.class, properties = {
        "spring.jpa.hibernate.ddl-auto=validate", "spring.flyway.enabled=false",
        "spring.flyway.baseline-on-migrate=false", "spring.flyway.clean-disabled=true",
        "spring.liquibase.enabled=false", "spring.jpa.open-in-view=false",
        "spring.jpa.database-platform=org.hibernate.dialect.PostgreSQLDialect",
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "spring.jpa.show-sql=false", "logging.level.root=WARN",
        "logging.level.org.hibernate.SQL=WARN",
        "logging.level.org.hibernate.engine.internal.StatisticalLoggingSessionEventListener=OFF"
})
class CartPostgresRehearsalTest extends CartIntegrationTest {
    private static final String DATABASE = "firststep_tcg_cart_rehearsal_test";
    private static final String URL = "jdbc:postgresql://127.0.0.1:5432/" + DATABASE;
    private static final DataSource TARGET = new AbstractDataSource() {
        @Override public Connection getConnection() throws SQLException {
            String password = System.getenv("DB_PASSWORD");
            if (password == null || password.isBlank()) throw new SQLException("Existing DB_PASSWORD required");
            Connection connection = DriverManager.getConnection(URL, "firststep_app", password);
            try (var statement = connection.createStatement(); var result = statement.executeQuery("SELECT current_database()")) {
                if (!result.next() || !DATABASE.equals(result.getString(1))) throw new SQLException("Wrong database target refused");
            } catch (SQLException ex) { connection.close(); throw ex; }
            return connection;
        }
        @Override public Connection getConnection(String username, String password) throws SQLException {
            throw new SQLException("Caller-supplied credentials refused");
        }
    };
    private static boolean migrationComplete;
    private static boolean attempted;

    @Configuration(proxyBeanMethods = false)
    @Import(CartIntegrationTest.Config.class)
    static class Config {
        @Bean DataSource dataSource() {
            if (!migrationComplete) throw new IllegalStateException("Migration preflight has not passed");
            return TARGET;
        }
    }

    @DynamicPropertySource
    static synchronized void migrateFreshTarget(DynamicPropertyRegistry registry) throws Exception {
        if (migrationComplete) return;
        if (attempted) throw new IllegalStateException("Previous migration attempt failed; automatic retry refused");
        attempted = true;
        try (var connection = TARGET.getConnection(); var statement = connection.createStatement()) {
            connection.setReadOnly(true);
            try (var result = statement.executeQuery("SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname NOT IN ('pg_catalog','information_schema') AND n.nspname NOT LIKE 'pg_toast%' AND c.relkind IN ('r','p','S','v','m','f')")) {
                result.next(); assertThat(result.getLong(1)).as("Empty schema required before migration").isZero();
            }
            try (var result = statement.executeQuery("SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname NOT IN ('pg_catalog','information_schema')")) {
                result.next(); assertThat(result.getLong(1)).as("No user routines").isZero();
            }
        }
        var flyway = Flyway.configure().dataSource(TARGET).locations("classpath:db/migration")
                .target("3").baselineOnMigrate(false).cleanDisabled(true).load();
        var result = flyway.migrate();
        assertThat(result.migrationsExecuted).isEqualTo(3);
        flyway.validate();
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("3");
        migrationComplete = true;
        System.out.println("Cart rehearsal: verified test target; Flyway V1/V2/V3 and checksum validation PASS");
    }

    /** Reuses all focused cart tests, with data seeded solely after successful fresh-target migration. */
    @Override @BeforeEach void seed() throws Exception {
        assertThat(migrationComplete).isTrue();
        try (var connection = datasource.getConnection()) {
            assertThat(connection.getMetaData().getURL()).isEqualTo(URL);
        }
        items.deleteAll(); carts.deleteAll(); products.deleteAll(); accounts.deleteAll();
        Long customerId = accounts.saveAndFlush(new Account("cart-a@example.test", "Customer A", "test-only", "CUSTOMER")).getId();
        accounts.saveAndFlush(new Account("cart-b@example.test", "Customer B", "test-only", "CUSTOMER"));
        Long productId = products.saveAndFlush(new Product("Vanguard Starter Deck", "Test", new BigDecimal("99.00"), 20)).getId();
        ReflectionTestUtils.setField(this, "customerId", customerId);
        ReflectionTestUtils.setField(this, "productId", productId);
    }

    @Test void verifiesPostgresHistoryConstraintsIndexesAndIdentity() throws Exception {
        assertThat(jdbc.queryForList("SELECT version FROM public.flyway_schema_history WHERE success ORDER BY installed_rank", String.class))
                .containsExactly("1", "2", "3");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE' AND table_name <> 'flyway_schema_history'", Long.class)).isEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_constraint c JOIN pg_namespace n ON n.oid=c.connamespace WHERE n.nspname='public' AND c.contype='c' AND c.convalidated", Long.class)).isEqualTo(5);
        assertThat(jdbc.queryForList("SELECT conname FROM pg_constraint WHERE conrelid='public.carts'::regclass AND convalidated ORDER BY conname", String.class))
                .contains("carts_pkey", "uk_carts_account", "fk_carts_account");
        assertThat(jdbc.queryForList("SELECT conname FROM pg_constraint WHERE conrelid='public.cart_items'::regclass AND convalidated ORDER BY conname", String.class))
                .contains("cart_items_pkey", "uk_cart_items_cart_product", "fk_cart_items_cart", "fk_cart_items_product", "ck_cart_items_quantity_positive");
        assertThat(jdbc.queryForList("SELECT indexname FROM pg_indexes WHERE schemaname='public' AND tablename='cart_items'", String.class))
                .contains("cart_items_pkey", "uk_cart_items_cart_product", "ix_cart_items_product");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema='public' AND table_name IN ('carts','cart_items') AND column_name='id' AND is_identity='YES' AND identity_generation='BY DEFAULT'", Long.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema='public' AND table_name='carts' AND column_name IN ('created_at','updated_at') AND data_type='timestamp with time zone' AND datetime_precision=6 AND is_nullable='NO'", Long.class)).isEqualTo(2);
    }
}
