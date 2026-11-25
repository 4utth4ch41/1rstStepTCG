package com.firststep.tcg.cart;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Types;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import static org.assertj.core.api.Assertions.*;

/** Smoke-test the new SQL itself on disposable H2, not PostgreSQL/Flyway certification. */
class CartMigrationSqlTest {
    @Test void v3CreatesCartSchemaWithExpectedConstraintsOnDisposableH2() throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:h2:mem:cart-migration-sql;MODE=PostgreSQL", "sa", "")) {
            assertThat(connection.getMetaData().getURL()).startsWith("jdbc:h2:mem:");
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migration/V1__initial_schema.sql"));
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migration/V3__create_carts.sql"));
            try (var statement = connection.createStatement()) {
                statement.executeUpdate("insert into accounts(email,display_name,password_hash,role) values('migration@example.test','Test','test-only','CUSTOMER')");
                statement.executeUpdate("insert into products(name,price,stock,active) values('Test',99,10,true)");
                statement.executeUpdate("insert into carts(account_id,created_at,updated_at) values(1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
                statement.executeUpdate("insert into cart_items(cart_id,product_id,quantity) values(1,1,2)");
                for (String sql : new String[] {
                        "insert into carts(account_id,created_at,updated_at) values(1,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
                        "insert into cart_items(cart_id,product_id,quantity) values(1,1,1)",
                        "update cart_items set quantity=0",
                        "update cart_items set quantity=-1",
                        "insert into cart_items(cart_id,product_id,quantity) values(999,1,1)",
                        "insert into cart_items(cart_id,product_id,quantity) values(1,999,1)"
                }) {
                    assertThatThrownBy(() -> statement.executeUpdate(sql)).isInstanceOf(SQLException.class);
                }
            }
            try (var column = connection.getMetaData().getColumns(null, "PUBLIC", "CARTS", "CREATED_AT")) {
                assertThat(column.next()).isTrue();
                assertThat(column.getInt("DATA_TYPE")).isEqualTo(Types.TIMESTAMP_WITH_TIMEZONE);
                assertThat(column.getInt("NULLABLE")).isZero();
            }
            try (var indexes = connection.getMetaData().getIndexInfo(null, "PUBLIC", "CART_ITEMS", false, false)) {
                boolean productIndex = false;
                while (indexes.next()) productIndex |= "IX_CART_ITEMS_PRODUCT".equals(indexes.getString("INDEX_NAME"));
                assertThat(productIndex).isTrue();
            }
        }
    }
}
