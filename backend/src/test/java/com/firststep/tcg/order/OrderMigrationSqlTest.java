package com.firststep.tcg.order;

import java.sql.DriverManager;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import static org.assertj.core.api.Assertions.*;

class OrderMigrationSqlTest {
    @Test void v4SqlConstraintsWorkOnDisposableH2() throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:h2:mem:order-migration-sql;MODE=PostgreSQL", "sa", "")) {
            assertThat(connection.getMetaData().getURL()).startsWith("jdbc:h2:mem:");
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migration/V1__initial_schema.sql"));
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migration/V3__create_carts.sql"));
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migration/V4__create_orders.sql"));
            try (var s = connection.createStatement()) {
                s.executeUpdate("insert into accounts(email,display_name,password_hash,role) values('order-sql@example.test','Test','test-only','CUSTOMER')");
                s.executeUpdate("insert into products(name,price,stock,active) values('Test',99,10,true)");
                String insert = "insert into orders(account_id,idempotency_key,request_fingerprint,recipient,phone,address,status,total_quantity,total_price,created_at) values(1,'key','fingerprint','Test','0812345678','Bangkok','PENDING_PAYMENT',2,198,CURRENT_TIMESTAMP)";
                s.executeUpdate(insert);
                s.executeUpdate("insert into order_items(order_id,product_id,product_name,unit_price,quantity,subtotal) values(1,1,'Test',99,2,198)");
                for (String sql : new String[]{insert, "update orders set status='PAID'", "update orders set total_price=-1",
                        "update orders set total_quantity=0", "update order_items set quantity=0", "update order_items set subtotal=1",
                        "update order_items set product_id=999"}) {
                    assertThatThrownBy(() -> s.executeUpdate(sql)).isInstanceOf(SQLException.class);
                }
            }
        }
    }
}
