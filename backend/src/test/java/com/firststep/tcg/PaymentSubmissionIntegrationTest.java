package com.firststep.tcg;

import com.firststep.tcg.order.OrderRepository;
import com.firststep.tcg.cart.*;
import com.firststep.tcg.order.*;
import com.firststep.tcg.payment.*;
import com.firststep.tcg.product.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.math.BigDecimal;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.*;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = PaymentSubmissionIntegrationTest.Config.class, properties = {
        "spring.datasource.url=jdbc:h2:mem:payment-submission-tests;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
        "spring.datasource.username=sa", "spring.datasource.password=", "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect", "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.open-in-view=false", "spring.flyway.enabled=false", "spring.liquibase.enabled=false",
        "app.orders.expiration-enabled=false", "logging.level.root=WARN", "logging.level.org.hibernate.SQL=WARN"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class PaymentSubmissionIntegrationTest {
    static final Instant BASE = Instant.parse("2030-01-01T00:00:00Z");
    static final String A = "payment-a@example.test", B = "payment-b@example.test";
    static class MutableClock extends Clock {
        final AtomicReference<Instant> now = new AtomicReference<>(BASE);
        void set(Instant instant) { now.set(instant); }
        @Override public Instant instant() { return now.get(); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
    }
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EntityScan("com.firststep.tcg")
    @EnableJpaRepositories(basePackageClasses = Accounts.class)
    @Import({OrderService.class, OrderController.class, CartService.class, PaymentService.class, PaymentController.class,
            PrivateSlipStorage.class, ProductImageStorage.class, ProductImageController.class, SecurityConfig.class, ApiErrors.class})
    static class Config { @Bean @Primary MutableClock testClock() { return new MutableClock(); } }

    @TempDir static Path directory;
    @DynamicPropertySource static void paths(DynamicPropertyRegistry registry) {
        registry.add("app.payment-slips.directory", () -> directory.resolve("private-slips").toString());
        registry.add("app.product-images.directory", () -> directory.resolve("public-images").toString());
    }
    @Autowired MockMvc mvc;
    @Autowired MutableClock clock;
    @Autowired Accounts accounts;
    @Autowired ProductRepository products;
    @Autowired CartRepository carts;
    @Autowired CartItemRepository cartItems;
    @Autowired OrderRepository orders;
    @Autowired OrderItemRepository orderItems;
    @Autowired OrderService orderService;
    @Autowired OrderLifecycleService lifecycle;
    @Autowired CartService cart;
    @Autowired PaymentService service;
    @Autowired PaymentRepository payments;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired DataSource datasource;
    private Long productId, orderId;

    @BeforeEach void seed() throws Exception {
        try (var connection = datasource.getConnection()) {
            assertThat(connection.getMetaData().getURL()).startsWith("jdbc:h2:mem:payment-submission-tests");
        }
        clock.set(BASE);
        payments.deleteAll(); orderItems.deleteAll(); orders.deleteAll(); cartItems.deleteAll(); carts.deleteAll(); products.deleteAll(); accounts.deleteAll();
        if (Files.isDirectory(slips())) try (var files = Files.list(slips())) { for (var file : files.toList()) Files.delete(file); }
        accounts.saveAndFlush(new Account(A, "A", "test-only", "CUSTOMER"));
        accounts.saveAndFlush(new Account(B, "B", "test-only", "CUSTOMER"));
        productId = products.saveAndFlush(new Product("Payment test", null, new BigDecimal("99.00"), 10)).getId();
        cart.add(A, productId, 2);
        orderId = orderService.checkout(A, new CheckoutRequest("Test", "0812345678", "Bangkok", "payment-key", cart.get(A).items().stream().map(com.firststep.tcg.cart.CartItemResponse::id).toList())).order().id();
    }
    private static Path slips() { return directory.resolve("private-slips"); }
    private long files() throws IOException { if (!Files.isDirectory(slips())) return 0; try (var files = Files.list(slips())) { return files.count(); } }
    private MockMultipartFile image(String format) throws IOException {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), format, output);
        return new MockMultipartFile("slip", "../../public/unsafe." + format, "image/" + format, output.toByteArray());
    }
    private PaymentSubmissionRequest request() throws IOException {
        var request = new PaymentSubmissionRequest();
        request.setSlip(image("png")); request.setAmount(new BigDecimal("198.00")); request.setTransferTime(BASE);
        return request;
    }
    private org.springframework.test.web.servlet.ResultActions submit(MockMultipartFile slip, String amount, String time) throws Exception {
        return mvc.perform(multipart("/api/customer/orders/{id}/payment", orderId).file(slip)
                .param("amount", amount).param("transferTime", time).with(user(A).roles("CUSTOMER")).with(csrf()));
    }

    @Test void submitsMultipartAndReturnsPrivateMetadataOnly() throws Exception {
        var response = submit(image("png"), "198.00", BASE.toString()).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING_REVIEW"))
                .andExpect(jsonPath("$.orderStatus").value("PAYMENT_REVIEW"))
                .andExpect(jsonPath("$.amount").value(198))
                .andExpect(jsonPath("$.hasSlip").value(true))
                .andExpect(jsonPath("$.slipContentType").value("image/png"))
                .andExpect(jsonPath("$.slipKey").doesNotExist()).andExpect(jsonPath("$.slipUrl").doesNotExist()).andReturn();
        assertThat(response.getResponse().getContentAsString()).doesNotContain("private-slips", "slip-");
        assertThat(payments.count()).isEqualTo(1); assertThat(files()).isEqualTo(1);
        assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(8);
        mvc.perform(get("/api/customer/orders/{id}/payment", orderId).with(user(A).roles("CUSTOMER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.orderId").value(orderId));
    }
    @Test void privatePermissionsAndPublicImageEndpointCannotExposeSlip() throws Exception {
        service.submit(A, orderId, request());
        Path file; try (var stream = Files.list(slips())) { file = stream.findFirst().orElseThrow(); }
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(slips()))).isEqualTo("rwx------");
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file))).isEqualTo("rw-------");
        assertThat(ImageIO.read(file.toFile())).isNotNull();
        assertThat(file.getFileName().toString()).startsWith("slip-").doesNotContain("unsafe");
        mvc.perform(get("/api/product-images/{name}", file.getFileName().toString())).andExpect(status().isNotFound());
        assertThat(Files.exists(directory.resolve("public-images").resolve(file.getFileName()))).isFalse();
        assertThatThrownBy(() -> new PrivateSlipStorage(directory.resolve("public-images/sub").toString(), directory.resolve("public-images").toString()))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void jpegBytesAreAcceptedWithoutTrustingClientFilenameOrMime() throws Exception {
        byte[] data = image("jpeg").getBytes();
        submit(new MockMultipartFile("slip", "file.txt", "application/octet-stream", data), "198", BASE.toString())
                .andExpect(status().isCreated()).andExpect(jsonPath("$.slipContentType").value("image/jpeg"));
    }
    @Test void sensitiveSlipProcessingDoesNotUseImageIoGlobalDiskCache() throws Exception {
        var request = request();
        Path cache = Files.createDirectory(directory.resolve("imageio-cache"));
        boolean originalUseCache = ImageIO.getUseCache();
        File originalCache = ImageIO.getCacheDirectory();
        try (var watch = FileSystems.getDefault().newWatchService()) {
            cache.register(watch, StandardWatchEventKinds.ENTRY_CREATE);
            ImageIO.setUseCache(true); ImageIO.setCacheDirectory(cache.toFile());
            service.submit(A, orderId, request);
            assertThat(watch.poll(200, TimeUnit.MILLISECONDS)).as("No unmanaged ImageIO cache file created").isNull();
        } finally {
            ImageIO.setUseCache(originalUseCache); ImageIO.setCacheDirectory(originalCache);
        }
        assertThat(files()).isEqualTo(1);
    }
    @Test void wrongAmountFutureTimeAndMalformedFieldsAreRejectedWithoutFiles() throws Exception {
        for (String amount : List.of("197.99", "198.01", "-1", "198.001", "not-money")) {
            submit(image("png"), amount, BASE.toString()).andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").isNotEmpty());
        }
        submit(image("png"), "198", BASE.plusSeconds(1).toString()).andExpect(status().isBadRequest());
        submit(image("png"), "198", "not-a-time").andExpect(status().isBadRequest());
        mvc.perform(multipart("/api/customer/orders/{id}/payment", orderId).with(user(A).roles("CUSTOMER")).with(csrf()))
                .andExpect(status().isBadRequest());
        assertThat(files()).isZero(); assertThat(payments.count()).isZero();
        assertThat(orders.findById(orderId).orElseThrow().getStatus()).isEqualTo(OrderStatus.PENDING_PAYMENT);
    }
    @Test void invalidContentEmptyAndOversizeSlipsAreRejected() throws Exception {
        for (var file : List.of(new MockMultipartFile("slip", "fake.png", "image/png", "invalid".getBytes()),
                new MockMultipartFile("slip", "empty.png", "image/png", new byte[0]),
                new MockMultipartFile("slip", "large.png", "image/png", new byte[5 * 1024 * 1024 + 1]), image("gif"),
                new MockMultipartFile("slip", "truncated.png", "image/png", Arrays.copyOf(image("png").getBytes(), 20)))) {
            submit(file, "198", BASE.toString()).andExpect(status().isBadRequest());
            assertThat(files()).isZero();
        }
        assertThat(payments.count()).isZero();
    }
    @Test void ownershipRoleAndCsrfApplyToBothEndpoints() throws Exception {
        mvc.perform(get("/api/customer/orders/{id}/payment", orderId).with(user(B).roles("CUSTOMER"))).andExpect(status().isNotFound());
        mvc.perform(multipart("/api/customer/orders/{id}/payment", orderId).file(image("png")).param("amount", "198").param("transferTime", BASE.toString())
                .with(user(B).roles("CUSTOMER")).with(csrf())).andExpect(status().isNotFound());
        for (var operation : List.of(get("/api/customer/orders/{id}/payment", orderId),
                multipart("/api/customer/orders/{id}/payment", orderId).file(image("png")).param("amount", "198").param("transferTime", BASE.toString()))) {
            mvc.perform(operation.with(csrf())).andExpect(status().isUnauthorized());
            mvc.perform(operation.with(user("admin").roles("ADMIN")).with(csrf())).andExpect(status().isForbidden());
        }
        mvc.perform(multipart("/api/customer/orders/{id}/payment", orderId).file(image("png")).param("amount", "198").param("transferTime", BASE.toString())
                .with(user(A).roles("CUSTOMER"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/customer/orders/{id}/payment", orderId).with(user(A).roles("CUSTOMER"))).andExpect(status().isNotFound());
        assertThat(files()).isZero();
    }
    @Test void duplicateSubmissionIs409WithoutExtraFilesOrStockChanges() throws Exception {
        service.submit(A, orderId, request());
        submit(image("png"), "198", BASE.toString()).andExpect(status().isConflict());
        assertThat(files()).isEqualTo(1); assertThat(payments.count()).isEqualTo(1);
        assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(8);
    }
    @Test void pendingReviewDoesNotExpireOrCancelAndKeepsStockReserved() throws Exception {
        service.submit(A, orderId, request()); clock.set(BASE.plusSeconds(601));
        assertThat(lifecycle.expire(orderId)).isFalse();
        mvc.perform(post("/api/customer/orders/{id}/cancel", orderId).with(user(A).roles("CUSTOMER")).with(csrf())).andExpect(status().isConflict());
        assertThat(orderService.detail(A, orderId).status()).isEqualTo(OrderStatus.PAYMENT_REVIEW);
        assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(8);
    }
    @Test void exactDeadlineRejectsAndCommitsStockRecoveryWithoutScheduler() throws Exception {
        clock.set(BASE.plusSeconds(600));
        submit(image("png"), "198", BASE.toString()).andExpect(status().isConflict());
        assertThat(orders.findById(orderId).orElseThrow().getStatus()).isEqualTo(OrderStatus.EXPIRED);
        assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(10);
        assertThat(files()).isZero(); assertThat(payments.count()).isZero();
    }
    @Test void deadlineCrossedWhileDecodingCommitsExpiryButRemovesUnusedSlip() throws Exception {
        var request = request(); byte[] png = image("png").getBytes();
        request.setSlip(new MockMultipartFile("slip", "slow.png", "image/png", png) {
            @Override public InputStream getInputStream() {
                clock.set(BASE.plusSeconds(600)); return new ByteArrayInputStream(png);
            }
        });
        assertThatThrownBy(() -> service.submit(A, orderId, request)).isInstanceOf(OrderNotPayableException.class);
        assertThat(orders.findById(orderId).orElseThrow().getStatus()).isEqualTo(OrderStatus.EXPIRED);
        assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(10);
        assertThat(files()).isZero(); assertThat(payments.count()).isZero();
    }
    @Test void oneNanosecondBeforeDeadlineIsAccepted() throws Exception {
        clock.set(BASE.plusSeconds(600).minusNanos(1));
        assertThat(service.submit(A, orderId, request()).orderStatus()).isEqualTo(OrderStatus.PAYMENT_REVIEW);
    }
    @Test void cancelledOrdersRejectSubmission() throws Exception {
        lifecycle.cancel(A, orderId);
        submit(image("png"), "198", BASE.toString()).andExpect(status().isConflict());
        assertThat(files()).isZero(); assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(10);
    }
    @Test void rollbackRemovesSlipAndRestoresPendingStateThenRetryWorks() throws Exception {
        var request = request();
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            service.submit(A, orderId, request);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) { throw new IllegalStateException("simulated payment commit failure"); }
            });
        })).isInstanceOf(IllegalStateException.class);
        assertThat(files()).isZero(); assertThat(payments.count()).isZero();
        assertThat(orders.findById(orderId).orElseThrow().getStatus()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(8);
        service.submit(A, orderId, request()); assertThat(files()).isEqualTo(1);
    }
    @Test void concurrentSubmissionsCreateExactlyOnePaymentAndFile() throws Exception {
        try (var executor = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1); var futures = new ArrayList<Future<Boolean>>();
            for (int i = 0; i < 2; i++) futures.add(executor.submit(() -> {
                var request = request(); start.await();
                try { service.submit(A, orderId, request); return true; }
                catch (ResponseStatusException ex) { assertThat(ex.getStatusCode().value()).isEqualTo(409); return false; }
            }));
            start.countDown(); int accepted = 0;
            for (var future : futures) if (future.get(15, TimeUnit.SECONDS)) accepted++;
            assertThat(accepted).isEqualTo(1);
        }
        assertThat(files()).isEqualTo(1); assertThat(payments.count()).isEqualTo(1);
    }
    @Test void unknownTransactionOutcomeDoesNotDestroyPotentialPaymentEvidence() throws Exception {
        var request = request();
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            service.submit(A, orderId, request);
            var callbacks = TransactionSynchronizationManager.getSynchronizations().stream()
                    .filter(callback -> callback.getClass().getEnclosingClass() == PaymentService.class).toList();
            assertThat(callbacks).hasSize(1);
            callbacks.getFirst().afterCompletion(TransactionSynchronization.STATUS_UNKNOWN);
            try { assertThat(files()).isEqualTo(1); } catch (IOException ex) { throw new RuntimeException(ex); }
        });
        assertThat(files()).isEqualTo(1); assertThat(payments.count()).isEqualTo(1);
    }
    @Test void submissionAndExpiryBeforeDeadlineCannotReleaseReservedStock() throws Exception {
        clock.set(BASE.plusSeconds(599));
        try (var executor = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var submit = executor.submit(() -> { var r = request(); start.await(); return service.submit(A, orderId, r); });
            var expire = executor.submit(() -> { start.await(); return lifecycle.expire(orderId); });
            start.countDown(); submit.get(15, TimeUnit.SECONDS); assertThat(expire.get(15, TimeUnit.SECONDS)).isFalse();
        }
        assertThat(orders.findById(orderId).orElseThrow().getStatus()).isEqualTo(OrderStatus.PAYMENT_REVIEW);
        assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(8);
    }
    @Test void cancellationAndSubmissionHaveOneConsistentWinner() throws Exception {
        try (var executor = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var submit = executor.submit(() -> {
                var r = request(); start.await();
                try { service.submit(A, orderId, r); return true; } catch (ResponseStatusException ex) { assertThat(ex.getStatusCode().value()).isEqualTo(409); return false; }
            });
            var cancel = executor.submit(() -> {
                start.await();
                try { lifecycle.cancel(A, orderId); return true; } catch (ResponseStatusException ex) { assertThat(ex.getStatusCode().value()).isEqualTo(409); return false; }
            });
            start.countDown(); boolean submitted = submit.get(15, TimeUnit.SECONDS), cancelled = cancel.get(15, TimeUnit.SECONDS);
            assertThat(submitted).isNotEqualTo(cancelled);
            assertThat(files()).isEqualTo(submitted ? 1 : 0); assertThat(payments.count()).isEqualTo(submitted ? 1 : 0);
            assertThat(products.findById(productId).orElseThrow().getStock()).isEqualTo(submitted ? 8 : 10);
        }
    }
}
