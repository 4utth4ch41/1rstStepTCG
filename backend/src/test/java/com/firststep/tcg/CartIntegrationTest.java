package com.firststep.tcg;

import com.firststep.tcg.cart.*;
import com.firststep.tcg.product.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.*;
import javax.sql.DataSource;
import jakarta.persistence.EntityManagerFactory;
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
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** No application component scan/runners, PostgreSQL profile, migrations or file storage. */
@SpringBootTest(classes = CartIntegrationTest.Config.class, properties = {
        "spring.datasource.url=jdbc:h2:mem:cart-tests;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.jpa.open-in-view=false",
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "logging.level.org.hibernate.stat=OFF", "logging.level.org.hibernate.engine.internal.StatisticalLoggingSessionEventListener=OFF",
        "spring.flyway.enabled=false", "spring.liquibase.enabled=false"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class CartIntegrationTest {
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EntityScan("com.firststep.tcg")
    @EnableJpaRepositories(basePackageClasses = Accounts.class)
    @Import({CartController.class, CartService.class, SecurityConfig.class, ApiErrors.class,
            ProductService.class, ProductController.class})
    static class Config { }

    private static final String CUSTOMER = "cart-a@example.test";
    private static final String OTHER = "cart-b@example.test";
    @Autowired MockMvc mvc;
    @Autowired Accounts accounts;
    @Autowired ProductRepository products;
    @Autowired CartRepository carts;
    @Autowired CartItemRepository items;
    @Autowired CartService service;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource datasource;
    @Autowired ObjectMapper json;
    @Autowired EntityManagerFactory emf;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactions;
    private Long productId;
    private Long customerId;

    @BeforeEach void seed() throws Exception {
        try (var connection = datasource.getConnection()) {
            assertThat(connection.getMetaData().getURL()).startsWith("jdbc:h2:mem:cart-tests");
        }
        items.deleteAll(); carts.deleteAll(); products.deleteAll(); accounts.deleteAll();
        customerId = accounts.saveAndFlush(new Account(CUSTOMER, "Customer A", "test-only", "CUSTOMER")).getId();
        accounts.saveAndFlush(new Account(OTHER, "Customer B", "test-only", "CUSTOMER"));
        productId = products.saveAndFlush(new Product("Vanguard Starter Deck", "Test", new BigDecimal("99.00"), 20)).getId();
    }

    @Test void emptyGetAndClearDoNotCreateCart() throws Exception {
        mvc.perform(get("/api/customer/cart").with(user(CUSTOMER).roles("CUSTOMER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.totalQuantity").value(0)).andExpect(jsonPath("$.totalPrice").value(0));
        mvc.perform(delete("/api/customer/cart/items").with(user(CUSTOMER).roles("CUSTOMER")).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        assertThat(carts.count()).isZero();
    }

    @Test void addAndRepeatedAddMergeWithoutReducingStock() throws Exception {
        add(productId, 2).andExpect(jsonPath("$.totalQuantity").value(2))
                .andExpect(jsonPath("$.totalPrice").value(198))
                .andExpect(jsonPath("$.items[0].available").value(true));
        add(productId, 3).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].quantity").value(5))
                .andExpect(jsonPath("$.totalPrice").value(495));
        assertThat(carts.count()).isEqualTo(1); assertThat(items.count()).isEqualTo(1);
        assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(20);
    }

    @Test void updateRemoveAndClearReturnUpdatedCartAndRetainPersistentCart() throws Exception {
        Long itemId = addItem(2);
        mvc.perform(patch("/api/customer/cart/items/{id}", itemId).with(user(CUSTOMER).roles("CUSTOMER")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":3}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalPrice").value(297));
        mvc.perform(delete("/api/customer/cart/items/{id}", itemId).with(user(CUSTOMER).roles("CUSTOMER")).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        addItem(1);
        mvc.perform(delete("/api/customer/cart/items").with(user(CUSTOMER).roles("CUSTOMER")).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalQuantity").value(0));
        assertThat(carts.count()).isEqualTo(1); assertThat(items.count()).isZero();
        assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(20);
    }

    @Test void rejectsCombinedQuantityAndUpdateBeyondStockWithoutLosingPreviousQuantity() throws Exception {
        Long itemId = addItem(19);
        add(productId, 2).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").isNotEmpty());
        mvc.perform(patch("/api/customer/cart/items/{id}", itemId).with(user(CUSTOMER).roles("CUSTOMER")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":21}"))
                .andExpect(status().isBadRequest());
        assertThat(service.get(CUSTOMER).items().getFirst().quantity()).isEqualTo(19);
    }

    @Test void zeroStockAndMissingOrInactiveProductsCannotCreateCart() throws Exception {
        add(Long.MAX_VALUE, 1).andExpect(status().isNotFound());
        jdbc.update("update products set active=false where id=?", productId);
        add(productId, 1).andExpect(status().isBadRequest());
        jdbc.update("update products set active=true, stock=0 where id=?", productId);
        add(productId, 1).andExpect(status().isBadRequest());
        assertThat(carts.count()).isZero(); assertThat(items.count()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "1.5", "null", "2147483648", "\"2\""})
    void invalidQuantitiesAre400ForAddAndPatch(String quantity) throws Exception {
        Long itemId = addItem(1);
        mvc.perform(post("/api/customer/cart/items").with(user(CUSTOMER).roles("CUSTOMER")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"productId\":" + productId + ",\"quantity\":" + quantity + "}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").isNotEmpty());
        mvc.perform(patch("/api/customer/cart/items/{id}", itemId).with(user(CUSTOMER).roles("CUSTOMER")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":" + quantity + "}"))
                .andExpect(status().isBadRequest());
        assertThat(service.get(CUSTOMER).totalQuantity()).isEqualTo(1);
    }

    @Test void missingFieldsAndInvalidProductIdsAre400() throws Exception {
        for (var body : List.of("{}", "{\"quantity\":1}", "{\"productId\":1}",
                "{\"productId\":-1,\"quantity\":1}", "{\"productId\":1.5,\"quantity\":1}")) {
            mvc.perform(post("/api/customer/cart/items").with(user(CUSTOMER).roles("CUSTOMER")).with(csrf())
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        }
        assertThat(carts.count()).isZero();
    }

    @Test void unavailableItemsStayVisibleButDoNotContributeToTotalPriceAndCanBeRemoved() throws Exception {
        Long itemId = addItem(2);
        jdbc.update("update products set stock=1, price=101.25 where id=?", productId);
        mvc.perform(get("/api/customer/cart").with(user(CUSTOMER).roles("CUSTOMER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].available").value(false))
                .andExpect(jsonPath("$.items[0].unitPrice").value(101.25))
                .andExpect(jsonPath("$.items[0].subtotal").value(202.50))
                .andExpect(jsonPath("$.totalQuantity").value(2)).andExpect(jsonPath("$.totalPrice").value(0));
        jdbc.update("update products set active=false where id=?", productId);
        mvc.perform(patch("/api/customer/cart/items/{id}", itemId).with(user(CUSTOMER).roles("CUSTOMER")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":1}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/customer/cart").with(user(CUSTOMER).roles("CUSTOMER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].active").value(false));
        mvc.perform(delete("/api/customer/cart/items/{id}", itemId).with(user(CUSTOMER).roles("CUSTOMER")).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
    }

    @Test void currentDatabasePriceIsUsedAndClientPriceAndAccountIdAreNeverTrusted() throws Exception {
        mvc.perform(post("/api/customer/cart/items").with(user(CUSTOMER).roles("CUSTOMER")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"productId\":" + productId + ",\"quantity\":2,\"price\":0.01,\"accountId\":99999}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalPrice").value(198));
        assertThat(service.get(OTHER).items()).isEmpty();
        jdbc.update("update products set price=123.45 where id=?", productId);
        assertThat(service.get(CUSTOMER).totalPrice()).isEqualByComparingTo("246.90");
    }

    @Test void crossCustomerItemIdsReturn404AndCannotModifyOwnersCart() throws Exception {
        Long ownersItem = addItem(2);
        service.add(OTHER, productId, 1);
        mvc.perform(patch("/api/customer/cart/items/{id}", ownersItem).with(user(OTHER).roles("CUSTOMER")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":5}"))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/api/customer/cart/items/{id}", ownersItem).with(user(OTHER).roles("CUSTOMER")).with(csrf()))
                .andExpect(status().isNotFound());
        assertThat(service.get(CUSTOMER).totalQuantity()).isEqualTo(2);
        assertThat(service.get(OTHER).totalQuantity()).isEqualTo(1);
        service.clear(OTHER);
        assertThat(service.get(CUSTOMER).totalQuantity()).isEqualTo(2);
    }

    @Test void guestAdminAndCsrfRestrictionsApplyToAllEndpoints() throws Exception {
        var requests = List.of(
            get("/api/customer/cart"),
            post("/api/customer/cart/items").contentType(MediaType.APPLICATION_JSON).content("{\"productId\":" + productId + ",\"quantity\":1}"),
            patch("/api/customer/cart/items/1").contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":1}"),
            delete("/api/customer/cart/items/1"), delete("/api/customer/cart/items")
        );
        for (var request : requests) {
            mvc.perform(request.with(csrf())).andExpect(status().isUnauthorized());
            mvc.perform(request.with(user("admin").roles("ADMIN")).with(csrf())).andExpect(status().isForbidden());
        }
        for (var request : List.of(
                post("/api/customer/cart/items").contentType(MediaType.APPLICATION_JSON).content("{}"),
                patch("/api/customer/cart/items/1").contentType(MediaType.APPLICATION_JSON).content("{}"),
                delete("/api/customer/cart/items/1"), delete("/api/customer/cart/items"))) {
            mvc.perform(request.with(user(CUSTOMER).roles("CUSTOMER"))).andExpect(status().isForbidden());
        }
        assertThat(carts.count()).isZero();
    }

    @Test void removedAccountOrChangedRoleInDatabaseCannotUseCartWithStalePrincipal() throws Exception {
        accounts.saveAndFlush(new Account("admin@example.test", "Admin", "test-only", "ADMIN"));
        assertThatThrownBy(() -> service.add("admin@example.test", productId, 1))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        mvc.perform(get("/api/customer/cart").with(user("missing@example.test").roles("CUSTOMER")))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/customer/cart").with(user("admin@example.test").roles("CUSTOMER")))
                .andExpect(status().isForbidden());
    }

    @Test void missingCartOrItemIs404ForItemMutations() throws Exception {
        mvc.perform(delete("/api/customer/cart/items/999999").with(user(CUSTOMER).roles("CUSTOMER")).with(csrf()))
                .andExpect(status().isNotFound());
        addItem(1);
        mvc.perform(patch("/api/customer/cart/items/999999").with(user(CUSTOMER).roles("CUSTOMER")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"quantity\":2}"))
                .andExpect(status().isNotFound());
    }

    @Test void concurrentFirstAddsProduceOneCartOneItemAndNoLostQuantities() throws Exception {
        var ready = new CountDownLatch(6);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(6)) {
            var results = new ArrayList<Future<CartResponse>>();
            for (int i = 0; i < 6; i++) results.add(executor.submit(() -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("start timeout");
                return service.add(CUSTOMER, productId, 1);
            }));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue(); start.countDown();
            for (var result : results) result.get(15, TimeUnit.SECONDS);
        }
        assertThat(carts.count()).isEqualTo(1); assertThat(items.count()).isEqualTo(1);
        assertThat(service.get(CUSTOMER).totalQuantity()).isEqualTo(6);
        assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(20);
    }

    @Test void combinedQuantityCannotOverflowInteger() throws Exception {
        jdbc.update("update products set stock=? where id=?", Integer.MAX_VALUE, productId);
        add(productId, Integer.MAX_VALUE).andExpect(status().isOk());
        add(productId, 1).andExpect(status().isBadRequest());
        assertThat(service.get(CUSTOMER).totalQuantity()).isEqualTo(Integer.MAX_VALUE);
    }

    @Test void concurrentUpdateThenAddUsesCommittedQuantity() throws Exception {
        Long itemId = addItem(1);
        var updated = new CountDownLatch(1);
        var allowCommit = new CountDownLatch(1);
        var addStarted = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var update = executor.submit(() -> new org.springframework.transaction.support.TransactionTemplate(transactions)
                    .execute(tx -> {
                        service.update(CUSTOMER, itemId, 4);
                        updated.countDown();
                        try {
                            if (!allowCommit.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("commit timeout");
                        } catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new RuntimeException(ex); }
                        return null;
                    }));
            try {
                assertThat(updated.await(10, TimeUnit.SECONDS)).isTrue();
                var add = executor.submit(() -> { addStarted.countDown(); return service.add(CUSTOMER, productId, 2); });
                assertThat(addStarted.await(10, TimeUnit.SECONDS)).isTrue();
                allowCommit.countDown();
                update.get(15, TimeUnit.SECONDS); add.get(15, TimeUnit.SECONDS);
            } finally { allowCommit.countDown(); }
        }
        assertThat(service.get(CUSTOMER).totalQuantity()).isEqualTo(6);
        assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(20);
    }

    @Test void cartLoadsMultipleProductsAndImagesWithoutNPlusOne() throws Exception {
        Product first = products.findById(productId).orElseThrow();
        ReflectionTestUtils.setField(first, "imageUrls", new ArrayList<>(List.of("/api/product-images/test-a.png", "/api/product-images/test-b.png")));
        products.saveAndFlush(first);
        service.add(CUSTOMER, productId, 2);
        Long second = products.saveAndFlush(new Product("Sleeves", null, new BigDecimal("10.10"), 10)).getId();
        service.add(CUSTOMER, second, 3);
        var statistics = emf.unwrap(org.hibernate.SessionFactory.class).getStatistics();
        statistics.clear();
        CartResponse response = service.get(CUSTOMER);
        assertThat(response.items()).hasSize(2);
        assertThat(response.items().getFirst().imageUrls()).containsExactly("/api/product-images/test-a.png", "/api/product-images/test-b.png");
        assertThat(response.totalPrice()).isEqualByComparingTo("228.30");
        assertThat(statistics.getPrepareStatementCount()).isLessThanOrEqualTo(3);
    }

    @Test void databaseEnforcesPositiveQuantityUniqueCartAndUniqueProductLine() throws Exception {
        Long itemId = addItem(1);
        Long cartId = carts.findByAccountId(customerId).orElseThrow().getId();
        assertThatThrownBy(() -> jdbc.update("update cart_items set quantity=0 where id=?", itemId))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("insert into carts(account_id,created_at,updated_at) values(?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", customerId))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("insert into cart_items(cart_id,product_id,quantity) values(?,?,1)", cartId, productId))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("insert into cart_items(cart_id,product_id,quantity) values(?,?,1)", Long.MAX_VALUE, productId))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    private org.springframework.test.web.servlet.ResultActions add(Long id, int quantity) throws Exception {
        return mvc.perform(post("/api/customer/cart/items").with(user(CUSTOMER).roles("CUSTOMER")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"productId\":" + id + ",\"quantity\":" + quantity + "}"));
    }
    private Long addItem(int quantity) throws Exception {
        var result = add(productId, quantity).andExpect(status().isOk()).andReturn();
        return json.readTree(result.getResponse().getContentAsString()).get("items").get(0).get("id").asLong();
    }
}
