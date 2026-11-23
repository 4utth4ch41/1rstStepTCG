package com.firststep.tcg.migration;

import com.firststep.tcg.Account;
import com.firststep.tcg.product.Product;
import jakarta.persistence.EntityManagerFactory;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import static org.assertj.core.api.Assertions.*;

/** Opt-in only; never scans application components or starts AdminBootstrap. */
@EnabledIfSystemProperty(named = "runFlywayRehearsal", matches = "true")
class FlywayRehearsalTest {
    private static final String EMPTY = "firststep_tcg_flyway_empty_test";
    private static final String COPY = "firststep_tcg_restore_test";
    private static final Set<String> ALLOWED = Set.of(EMPTY, COPY);
    private static final String USER = "firststep_app";
    private static final String BUSINESS_TABLES = "'accounts','products','product_images'";

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = {Account.class, Product.class})
    static class ValidationApplication {}

    private String password() {
        String value = System.getenv("DB_PASSWORD");
        if (value == null || value.isBlank()) throw new IllegalStateException("DB_PASSWORD required; no credential is logged");
        return value;
    }
    private String url(String database) {
        if (!ALLOWED.contains(database)) throw new IllegalArgumentException("Non-test database refused");
        return "jdbc:postgresql://127.0.0.1:5432/" + database;
    }
    private Connection connect(String database) throws SQLException {
        Connection c = DriverManager.getConnection(url(database), USER, password());
        try (var statement = c.createStatement(); var result = statement.executeQuery("SELECT current_database()")) {
            result.next();
            if (!database.equals(result.getString(1))) { c.close(); throw new IllegalStateException("Wrong database"); }
        }
        return c;
    }
    private List<String> rows(Connection c, String sql) throws SQLException {
        List<String> values = new ArrayList<>();
        try (var s = c.createStatement(); var rs = s.executeQuery(sql)) {
            while (rs.next()) {
                List<String> fields = new ArrayList<>();
                for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) fields.add(Objects.toString(rs.getString(i), "<null>"));
                values.add(String.join("|", fields));
            }
        }
        return values;
    }
    private Map<String,List<String>> schema(Connection c) throws SQLException {
        Map<String,List<String>> result = new LinkedHashMap<>();
        result.put("columns", rows(c, "SELECT table_name,column_name,ordinal_position,data_type,character_maximum_length,numeric_precision,numeric_scale,is_nullable,column_default,is_identity,identity_generation FROM information_schema.columns WHERE table_schema='public' AND table_name IN ("+BUSINESS_TABLES+") ORDER BY table_name,ordinal_position"));
        result.put("constraints", rows(c, "SELECT r.relname,c.conname,c.contype,pg_get_constraintdef(c.oid),c.convalidated FROM pg_constraint c JOIN pg_class r ON r.oid=c.conrelid JOIN pg_namespace n ON n.oid=r.relnamespace WHERE n.nspname='public' AND r.relname IN ("+BUSINESS_TABLES+") ORDER BY r.relname,c.conname"));
        result.put("indexes", rows(c, "SELECT tablename,indexname,indexdef FROM pg_indexes WHERE schemaname='public' AND tablename IN ("+BUSINESS_TABLES+") ORDER BY tablename,indexname"));
        result.put("sequences", rows(c, "SELECT sequencename,data_type,start_value,min_value,max_value,increment_by,cycle FROM pg_sequences WHERE schemaname='public' ORDER BY sequencename"));
        return result;
    }
    private List<String> dataFingerprint(Connection c) throws SQLException {
        List<String> result = new ArrayList<>();
        for (String table : List.of("accounts","products","product_images")) {
            String order = table.equals("product_images") ? "product_id,position" : "id";
            result.addAll(rows(c,"SELECT count(*),md5(coalesce(string_agg(md5(row_to_json(t)::text),'' ORDER BY "+order+"),'')) FROM public."+table+" t"));
        }
        result.addAll(rows(c,"SELECT last_value,is_called FROM public.accounts_id_seq"));
        result.addAll(rows(c,"SELECT last_value,is_called FROM public.products_id_seq"));
        return result;
    }
    private void preflight(Connection c) throws SQLException {
        assertThat(rows(c,"SELECT count(*) FROM pg_stat_activity WHERE datname=current_database() AND pid<>pg_backend_pid() AND backend_type='client backend'")).containsExactly("0");
        assertThat(rows(c,"SELECT count(*) FROM pg_prepared_xacts WHERE database=current_database()")).containsExactly("0");
    }
    private void integrity(Connection c) throws SQLException {
        assertThat(rows(c,"SELECT (SELECT count(*) FROM products WHERE price<0 OR stock<0)+(SELECT count(*) FROM accounts WHERE role NOT IN ('ADMIN','CUSTOMER'))+(SELECT count(*) FROM product_images WHERE position<0)")).containsExactly("0");
    }
    private Flyway flyway(String database, String version) {
        return Flyway.configure().dataSource(url(database), USER, password())
            .schemas("public").locations("classpath:db/migration")
            .baselineOnMigrate(false).baselineVersion("1").cleanDisabled(true)
            .target(MigrationVersion.fromVersion(version)).load();
    }
    private void validateHibernate(String database) {
        SpringApplication app = new SpringApplication(ValidationApplication.class);
        app.setWebApplicationType(WebApplicationType.NONE);
        app.setAdditionalProfiles("flyway-rehearsal");
        app.addInitializers(context -> {
            Map<String,Object> settings = new HashMap<>();
            settings.put("spring.datasource.url", url(database));
            settings.put("spring.datasource.username", USER);
            settings.put("spring.datasource.password", password());
            settings.put("spring.datasource.driver-class-name", "org.postgresql.Driver");
            settings.put("spring.flyway.enabled", false);
            settings.put("spring.jpa.hibernate.ddl-auto", "validate");
            settings.put("spring.datasource.hikari.read-only", true);
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("verified-test-target",settings));
        });
        try (var context = app.run()) {
            assertThat(context.getEnvironment().getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
            assertThat(context.getEnvironment().getProperty("spring.flyway.enabled")).isEqualTo("false");
            var emf = context.getBean(EntityManagerFactory.class);
            try (var em = emf.createEntityManager()) {
                assertThat(em.createQuery("select count(p) from Product p",Long.class).getSingleResult()).isNotNull();
                assertThat(em.createQuery("select count(a) from Account a",Long.class).getSingleResult()).isNotNull();
            }
        }
    }

    private Map<String,List<String>> backupSchema(JsonNode source) {
        Map<String,List<String>> expected = new LinkedHashMap<>();
        expected.put("columns", backupRows(source.get("columns"), "table_name", "column_name", "ordinal_position", "data_type", "character_maximum_length", "numeric_precision", "numeric_scale", "is_nullable", "column_default", "is_identity", "identity_generation"));
        expected.put("constraints", backupRows(source.get("constraints"), "table_name", "name", "type", "definition", "validated"));
        expected.put("indexes", backupRows(source.get("indexes"), "tablename", "indexname", "indexdef"));
        expected.put("sequences", backupRows(source.get("sequences"), "sequencename", "data_type", "start_value", "min_value", "max_value", "increment_by", "cycle"));
        return expected;
    }
    private List<String> backupRows(JsonNode array, String... fields) {
        List<String> result = new ArrayList<>();
        for (JsonNode item : array) {
            List<String> values = new ArrayList<>();
            for (String field : fields) {
                JsonNode value = item.get(field);
                values.add(value == null || value.isNull() ? "<null>" : value.isBoolean() ? (value.asBoolean() ? "t" : "f") : value.asText());
            }
            result.add(String.join("|", values));
        }
        return result;
    }
    private void verifyV2(Connection c, String firstHistoryType) throws SQLException {
        assertThat(rows(c,"SELECT version,type,success FROM public.flyway_schema_history ORDER BY installed_rank"))
            .containsExactly("1|"+firstHistoryType+"|t", "2|SQL|t");
        assertThat(rows(c,"SELECT table_name FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE' AND table_name <> 'flyway_schema_history' ORDER BY table_name"))
            .containsExactly("accounts","product_images","products");
        assertThat(rows(c,"SELECT c.conname,c.convalidated FROM pg_constraint c JOIN pg_namespace n ON n.oid=c.connamespace WHERE n.nspname='public' AND c.contype='c' ORDER BY c.conname"))
            .containsExactly("ck_accounts_role|t", "ck_product_images_position_nonnegative|t", "ck_products_price_nonnegative|t", "ck_products_stock_nonnegative|t");
    }
    private Map<String,List<String>> withoutV2Checks(Map<String,List<String>> schema) {
        Map<String,List<String>> result = new LinkedHashMap<>(schema);
        result.put("constraints", schema.get("constraints").stream().filter(row -> !row.split("\\|",-1)[2].equals("c")).toList());
        return result;
    }

    @Test void resumeV2ValidationThenExplicitBaselineCopy() throws Exception {
        // Resume only. Never reset or re-run V1 on the database already at V2.
        Path backup = Path.of("/home/autthachai/Backups/1srtStepTCG/firststep-backup-20261123T034237Z-9p_4rywd/manifest.json");
        JsonNode manifest = new ObjectMapper().readTree(backup.toFile());
        assertThat(manifest.get("source_database").asText()).isEqualTo("firststep_tcg");
        assertThat(manifest.get("restore_target").asText()).isEqualTo(COPY);
        JsonNode source = manifest.get("source");
        Map<String,List<String>> expectedV1 = backupSchema(source);
        Map<String,List<String>> existingV2;
        try (Connection c = connect(EMPTY)) {
            c.setReadOnly(true);
            preflight(c); verifyV2(c,"SQL"); integrity(c);
            existingV2 = schema(c);
            assertThat(withoutV2Checks(existingV2)).isEqualTo(expectedV1);
            assertThat(rows(c,"SELECT (SELECT count(*) FROM accounts)+(SELECT count(*) FROM products)+(SELECT count(*) FROM product_images)")).containsExactly("0");
        }
        // validate() checks the SQL checksums; it does not apply migrations.
        flyway(EMPTY,"2").validate();
        validateHibernate(EMPTY);
        System.out.println("CHECKPOINT PASS: existing V2 schema/history/checksums and Hibernate validate on empty test");

        List<String> originalData;
        try (Connection c = connect(COPY)) {
            c.setReadOnly(true);
            preflight(c);
            assertThat(rows(c,"SELECT count(*) FROM information_schema.tables WHERE table_schema='public' AND table_name='flyway_schema_history'")).containsExactly("0");
            assertThat(schema(c)).isEqualTo(expectedV1);
            integrity(c);
            assertThat(rows(c,"SELECT (SELECT count(*) FROM (SELECT lower(email) FROM accounts GROUP BY lower(email) HAVING count(*)>1) d)+(SELECT count(*) FROM (SELECT product_id FROM product_images GROUP BY product_id HAVING count(*)>5) i)+(SELECT count(*) FROM product_images i LEFT JOIN products p ON p.id=i.product_id WHERE p.id IS NULL)")).containsExactly("0");
            originalData = dataFingerprint(c);
            List<String> expectedData = new ArrayList<>();
            for (String table : List.of("accounts","products","product_images")) {
                expectedData.add(source.get("row_counts").get(table).asText()+"|"+source.get("data_fingerprint").get(table).asText());
            }
            for (String sequence : List.of("accounts_id_seq","products_id_seq")) {
                JsonNode value=source.get("sequence_state").get(sequence);
                expectedData.add(value.get("last_value").asText()+"|"+(value.get("is_called").asBoolean()?"t":"f"));
            }
            assertThat(originalData).isEqualTo(expectedData);
        }
        // COPY is allowlisted, unbaselined, and proven identical to the verified backup.
        flyway(COPY,"2").baseline();
        assertThat(flyway(COPY,"2").migrate().migrationsExecuted).isEqualTo(1);
        try (Connection c = connect(COPY)) {
            c.setReadOnly(true);
            verifyV2(c,"BASELINE"); integrity(c);
            assertThat(schema(c)).isEqualTo(existingV2);
            assertThat(dataFingerprint(c)).isEqualTo(originalData);
        }
        flyway(COPY,"2").validate();
        validateHibernate(COPY);
        System.out.println("REHEARSAL PASS: resumed V2, explicit baseline 1 + V2 on copy, schemas equal, unchanged data/sequences, Hibernate validate both targets");
    }
}
