package com.firststep.tcg;

import com.firststep.tcg.cart.*;
import com.firststep.tcg.order.*;
import com.firststep.tcg.product.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.*;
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
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes=SelectiveCheckoutIntegrationTest.Config.class, properties={
    "spring.datasource.url=jdbc:h2:mem:selective-checkout;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
    "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false", "spring.jpa.open-in-view=false",
    "app.orders.expiration-enabled=false", "logging.level.root=WARN", "debug=false"
})
@ActiveProfiles("test") @AutoConfigureMockMvc
class SelectiveCheckoutIntegrationTest {
    @Configuration(proxyBeanMethods=false) @EnableAutoConfiguration
    @EntityScan("com.firststep.tcg") @EnableJpaRepositories(basePackageClasses=Accounts.class)
    @Import({CartService.class,OrderService.class,OrderController.class,SecurityConfig.class,ApiErrors.class})
    static class Config { }
    @Autowired DataSource ds;
    @Autowired Accounts accounts;
    @Autowired ProductRepository products;
    @Autowired CartService cart;
    @Autowired CartItemRepository items;
    @Autowired OrderItemRepository orderItems;
    @Autowired OrderRepository orders;
    @Autowired CartRepository carts;
    @Autowired OrderService service;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager tx;
    List<Long> productIds,selected;
    final String a="select-a@example.test",b="select-b@example.test";
    @BeforeEach void seed() throws Exception {
        try(var c=ds.getConnection()){ assertThat(c.getMetaData().getURL()).startsWith("jdbc:h2:mem:selective-checkout"); }
        orderItems.deleteAll();orders.deleteAll();items.deleteAll();carts.deleteAll();products.deleteAll();accounts.deleteAll();
        accounts.saveAndFlush(new Account(a,"Synthetic A","unused","CUSTOMER"));accounts.saveAndFlush(new Account(b,"Synthetic B","unused","CUSTOMER"));
        productIds=new ArrayList<>();
        for(int i=0;i<5;i++){long id=products.saveAndFlush(new Product("Synthetic "+i,null,BigDecimal.TEN,20)).getId();productIds.add(id);cart.add(a,id,i+1);}
        var lines=cart.get(a).items();selected=List.of(lines.get(1).id(),lines.get(3).id());
    }
    CheckoutRequest request(List<Long> ids,String key){return new CheckoutRequest("Synthetic","0000000000","Synthetic address",key,ids);}
    void invalid(List<Long> ids) throws Exception {
        mvc.perform(post("/api/customer/orders/checkout").with(user(a).roles("CUSTOMER")).with(csrf()).contentType("application/json").content(json.writeValueAsString(request(ids,"bad")))).andExpect(status().isBadRequest());
        assertThat(orders.count()).isZero();assertThat(cart.get(a).items()).hasSize(5);
    }
    @Test void fiveLinesOnlyTwoPurchasedAndThreeRetained(){
        var result=service.checkout(a,request(selected,"partial"));
        assertThat(result.created()).isTrue();assertThat(result.order().items()).hasSize(2);
        assertThat(result.order().items()).extracting(OrderResponse.Item::productId).containsExactly(productIds.get(1),productIds.get(3));
        assertThat(result.order().totalQuantity()).isEqualTo(6);assertThat(result.order().totalPrice()).isEqualByComparingTo("60.00");
        assertThat(cart.get(a).items()).extracting(CartItemResponse::productId).containsExactly(productIds.get(0),productIds.get(2),productIds.get(4));
        for(int i=0;i<5;i++)assertThat(products.findById(productIds.get(i)).orElseThrow().getStock()).isEqualTo(i==1?18:i==3?16:20);
    }
    @Test void missingEmptyDuplicateAndUnknownSelectionRejected() throws Exception {
        invalid(null);invalid(List.of());invalid(List.of(selected.get(0),selected.get(0)));invalid(List.of(999999L));invalid(Arrays.asList((Long)null));invalid(List.of(-1L));
        var body=json.createObjectNode().put("recipient","Synthetic").put("phone","0000000000").put("address","Synthetic").put("idempotencyKey","missing");
        mvc.perform(post("/api/customer/orders/checkout").with(user(a).roles("CUSTOMER")).with(csrf()).contentType("application/json").content(body.toString())).andExpect(status().isBadRequest());
    }
    @Test void foreignSelectionIsRejectedWithoutTouchingEitherCart() throws Exception {
        cart.add(b,productIds.get(0),1);long foreign=cart.get(b).items().getFirst().id();invalid(List.of(selected.getFirst(),foreign));assertThat(cart.get(b).items()).hasSize(1);
    }
    @Test void canonicalRetryAfterRowsDeletedAndConflictOnChangedPayload(){
        var original=service.checkout(a,request(selected,"retry"));
        var reversed=List.of(selected.get(1),selected.get(0));
        var retried=service.checkout(a,request(reversed,"retry"));assertThat(retried.created()).isFalse();assertThat(retried.order().id()).isEqualTo(original.order().id());
        assertThat(orders.count()).isEqualTo(1);assertThat(products.findById(productIds.get(1)).orElseThrow().getStock()).isEqualTo(18);
        assertThatThrownBy(()->service.checkout(a,request(List.of(selected.get(0)),"retry"))).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(409));
        assertThatThrownBy(()->service.checkout(a,new CheckoutRequest("Other","0000000000","Synthetic address","retry",selected))).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(409));
    }
    @Test void unselectedUnavailableProductDoesNotBlockCheckout(){
        jdbc.update("UPDATE products SET stock=0,active=false WHERE id=?",productIds.get(0));
        service.checkout(a,request(selected,"available"));assertThat(cart.get(a).items()).hasSize(3);
    }
    @Test void selectedStockErrorRollsBackAndSameExactRequestCanRetry(){
        jdbc.update("UPDATE products SET stock=1 WHERE id=?",productIds.get(3));
        var req=request(selected,"stock");assertThatThrownBy(()->service.checkout(a,req)).isInstanceOf(ResponseStatusException.class);
        assertThat(orders.count()).isZero();assertThat(cart.get(a).items()).hasSize(5);assertThat(products.findById(productIds.get(1)).orElseThrow().getStock()).isEqualTo(20);
        jdbc.update("UPDATE products SET stock=20 WHERE id=?",productIds.get(3));assertThat(service.checkout(a,req).created()).isTrue();
    }
    @Test void rollbackPreservesAllRowsAndStock(){
        assertThatThrownBy(()->new TransactionTemplate(tx).executeWithoutResult(s->{service.checkout(a,request(selected,"rollback"));throw new IllegalStateException("Synthetic rollback");})).isInstanceOf(IllegalStateException.class);
        assertThat(orders.count()).isZero();assertThat(cart.get(a).items()).hasSize(5);assertThat(products.findById(productIds.get(1)).orElseThrow().getStock()).isEqualTo(20);
    }
    @Test void concurrentRetryCreatesOnlyOneOrder() throws Exception {
        var req=request(selected,"concurrent");
        try(var pool=Executors.newFixedThreadPool(2)){
            var gate=new CountDownLatch(1);var first=pool.submit(()->{gate.await();return service.checkout(a,req);});var second=pool.submit(()->{gate.await();return service.checkout(a,req);});gate.countDown();
            var results=List.of(first.get(15,TimeUnit.SECONDS),second.get(15,TimeUnit.SECONDS));assertThat(results.stream().filter(OrderService.CheckoutResult::created).count()).isEqualTo(1);
            assertThat(results.get(0).order().id()).isEqualTo(results.get(1).order().id());
        }
        assertThat(orders.count()).isEqualTo(1);assertThat(cart.get(a).items()).hasSize(3);
    }
}
