package com.firststep.tcg.product;

import com.firststep.tcg.Accounts;
import com.firststep.tcg.ApiErrors;
import com.firststep.tcg.SecurityConfig;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.imageio.ImageIO;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.fasterxml.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = ProductManagementIntegrationTest.Config.class, properties = {
        "spring.datasource.url=jdbc:h2:mem:product-management-tests;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.flyway.enabled=false", "spring.liquibase.enabled=false"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class ProductManagementIntegrationTest {
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EntityScan("com.firststep.tcg")
    @EnableJpaRepositories(basePackageClasses = Accounts.class)
    @Import({ProductService.class, ProductManagementService.class, ProductImageStorage.class,
            ProductController.class, AdminProductController.class, AdminProductManagementController.class,
            ProductImageController.class, SecurityConfig.class, ApiErrors.class})
    static class Config { }

    @TempDir static Path directory;
    @DynamicPropertySource static void storage(DynamicPropertyRegistry registry) {
        registry.add("app.product-images.directory", () -> directory.toString());
    }
    @Autowired MockMvc mvc;
    @Autowired ProductRepository products;
    @Autowired ProductManagementService service;
    @Autowired PlatformTransactionManager transactions;
    @Autowired ObjectMapper json;
    @Autowired DataSource datasource;
    private Long id;

    @BeforeEach void seed() throws Exception {
        try (var connection = datasource.getConnection()) {
            assertThat(connection.getMetaData().getURL()).startsWith("jdbc:h2:mem:product-management-tests");
        }
        products.deleteAll();
        try (var paths = Files.list(directory)) {
            for (Path path : paths.toList()) Files.delete(path);
        }
        id = products.saveAndFlush(new Product("Original", "Description", new BigDecimal("100.00"), 3)).getId();
    }

    @Test void updatesMetadataAndPreservesImagesAndStatus() throws Exception {
        String url = upload(id);
        mvc.perform(put("/api/admin/products/{id}", id).with(user("admin").roles("ADMIN")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(validUpdate()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Updated"))
                .andExpect(jsonPath("$.description").value("New description"))
                .andExpect(jsonPath("$.price").value(350.50)).andExpect(jsonPath("$.stock").value(9))
                .andExpect(jsonPath("$.active").value(true)).andExpect(jsonPath("$.imageUrls[0]").value(url));
        assertThat(products.findById(id).orElseThrow().getName()).isEqualTo("Updated");
    }

    @Test void descriptionNullIsAllowedButOmissionIsRejected() throws Exception {
        mvc.perform(put("/api/admin/products/{id}", id).with(user("admin").roles("ADMIN")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(validUpdate().replace("\"New description\"", "null")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.description").isEmpty());
        assertThat(products.findById(id).orElseThrow().getDescription()).isNull();
        mvc.perform(put("/api/admin/products/{id}", id).with(user("admin").roles("ADMIN")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"X\",\"price\":1,\"stock\":0}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").isNotEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"name\":\" \",\"description\":null,\"price\":1,\"stock\":0}",
        "{\"name\":\"X\",\"description\":null,\"price\":-1,\"stock\":0}",
        "{\"name\":\"X\",\"description\":null,\"price\":1.001,\"stock\":0}",
        "{\"name\":\"X\",\"description\":null,\"price\":10000000000,\"stock\":0}",
        "{\"name\":\"X\",\"description\":null,\"price\":1,\"stock\":-1}",
        "{\"name\":\"X\",\"description\":null,\"price\":null,\"stock\":null}",
        "{\"name\":\"X\",\"description\":null,\"price\":1,\"stock\":0,\"imageUrls\":[]}",
        "{broken"
    })
    void invalidUpdatesReturn400AndPreserveData(String body) throws Exception {
        mvc.perform(put("/api/admin/products/{id}", id).with(user("admin").roles("ADMIN")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").isNotEmpty());
        assertThat(products.findById(id).orElseThrow().getName()).isEqualTo("Original");
    }

    @Test void inactiveIsVisibleToAdminButHiddenFromEveryPublicApiAndCanReactivate() throws Exception {
        String url = upload(id);
        mvc.perform(patch("/api/admin/products/{id}/status", id).with(user("admin").roles("ADMIN")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false));
        mvc.perform(get("/api/admin/products/{id}", id).with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false));
        mvc.perform(get("/api/admin/products").with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(id));
        mvc.perform(get("/api/products/{id}", id)).andExpect(status().isNotFound());
        mvc.perform(get("/api/products")).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/products/search")).andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get(url)).andExpect(status().isOk());
        assertThat(products.count()).isEqualTo(1);
        mvc.perform(patch("/api/admin/products/{id}/status", id).with(user("admin").roles("ADMIN")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"active\":true}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/products/{id}", id)).andExpect(status().isOk());
    }

    @Test void missingProductsAndMissingStatusAreRejected() throws Exception {
        mvc.perform(get("/api/admin/products/999999").with(user("admin").roles("ADMIN"))).andExpect(status().isNotFound());
        mvc.perform(put("/api/admin/products/999999").with(user("admin").roles("ADMIN")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(validUpdate())).andExpect(status().isNotFound());
        mvc.perform(patch("/api/admin/products/999999/status").with(user("admin").roles("ADMIN")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}")).andExpect(status().isNotFound());
        mvc.perform(patch("/api/admin/products/{id}/status", id).with(user("admin").roles("ADMIN")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{}" )).andExpect(status().isBadRequest());
        mvc.perform(multipart("/api/admin/products/999999/images").file(png()).with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/api/admin/products/999999/images/{file}", "00000000-0000-0000-0000-000000000000.png")
                .with(user("admin").roles("ADMIN")).with(csrf())).andExpect(status().isNotFound());
        assertThat(fileCount()).isZero();
    }

    @Test void securityProtectsEveryNewEndpointAndRequiresCsrf() throws Exception {
        var requests = List.of(
            get("/api/admin/products/" + id),
            put("/api/admin/products/" + id).contentType(MediaType.APPLICATION_JSON).content(validUpdate()),
            patch("/api/admin/products/" + id + "/status").contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"),
            multipart("/api/admin/products/" + id + "/images").file(png()),
            delete("/api/admin/products/" + id + "/images/00000000-0000-0000-0000-000000000000.png")
        );
        for (var request : requests) {
            mvc.perform(request.with(csrf())).andExpect(status().isUnauthorized());
            mvc.perform(request.with(user("customer").roles("CUSTOMER")).with(csrf())).andExpect(status().isForbidden());
        }
        mvc.perform(put("/api/admin/products/{id}", id).with(user("admin").roles("ADMIN"))
                .contentType(MediaType.APPLICATION_JSON).content(validUpdate())).andExpect(status().isForbidden());
        mvc.perform(patch("/api/admin/products/{id}/status", id).with(user("admin").roles("ADMIN"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}")).andExpect(status().isForbidden());
        mvc.perform(multipart("/api/admin/products/{id}/images", id).file(png()).with(user("admin").roles("ADMIN")))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/admin/products/{id}/images/file.png", id).with(user("admin").roles("ADMIN")))
                .andExpect(status().isForbidden());
        assertThat(fileCount()).isZero();
    }

    @Test void uploadsDeletesAndRejectsAnotherProductsImage() throws Exception {
        String url = upload(id);
        Long other = products.saveAndFlush(new Product("Other", null, BigDecimal.ONE, 1)).getId();
        mvc.perform(delete("/api/admin/products/{id}/images/{file}", other, filename(url))
                .with(user("admin").roles("ADMIN")).with(csrf())).andExpect(status().isNotFound());
        assertThat(Files.exists(directory.resolve(filename(url)))).isTrue();
        mvc.perform(delete("/api/admin/products/{id}/images/{file}", id, filename(url))
                .with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.imageUrls").isEmpty());
        assertThat(fileCount()).isZero();
        assertThat(products.findById(id).orElseThrow().getImageUrls()).isEmpty();
    }

    @Test void invalidFilesEmptyUploadAndTotalImageLimitLeaveNoOrphans() throws Exception {
        mvc.perform(multipart("/api/admin/products/{id}/images", id).with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isBadRequest());
        for (var file : List.of(
                new MockMultipartFile("images", "fake.png", "image/png", "invalid".getBytes()),
                new MockMultipartFile("images", "empty.png", "image/png", new byte[0]),
                new MockMultipartFile("images", "large.png", "image/png", new byte[5 * 1024 * 1024 + 1]))) {
            mvc.perform(multipart("/api/admin/products/{id}/images", id).file(png()).file(file)
                    .with(user("admin").roles("ADMIN")).with(csrf())).andExpect(status().isBadRequest());
            assertThat(fileCount()).isZero();
        }
        for (int i = 0; i < 5; i++) upload(id);
        mvc.perform(multipart("/api/admin/products/{id}/images", id).file(png()).with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isBadRequest());
        assertThat(fileCount()).isEqualTo(5);
        assertThat(products.findById(id).orElseThrow().getImageUrls()).hasSize(5);
    }

    @Test void rollbackRemovesNewFilesButKeepsOldFilesAndDatabaseReferences() throws Exception {
        var transaction = new TransactionTemplate(transactions);
        transaction.executeWithoutResult(tx -> {
            try { service.addImages(id, List.of(png())); } catch (Exception ex) { throw new RuntimeException(ex); }
            tx.setRollbackOnly();
        });
        assertThat(fileCount()).isZero();
        assertThat(products.findById(id).orElseThrow().getImageUrls()).isEmpty();
        String url = upload(id);
        transaction.executeWithoutResult(tx -> {
            service.removeImage(id, filename(url));
            tx.setRollbackOnly();
        });
        assertThat(fileCount()).isEqualTo(1);
        assertThat(products.findById(id).orElseThrow().getImageUrls()).containsExactly(url);
        assertThatThrownBy(() -> transaction.executeWithoutResult(tx -> {
            try { service.addImages(id, List.of(png())); } catch (Exception ex) { throw new RuntimeException(ex); }
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                new org.springframework.transaction.support.TransactionSynchronization() {
                    @Override public void beforeCommit(boolean readOnly) { throw new IllegalStateException("simulated commit failure"); }
                });
        })).isInstanceOf(IllegalStateException.class);
        assertThat(fileCount()).isEqualTo(1);
        assertThat(products.findById(id).orElseThrow().getImageUrls()).containsExactly(url);
    }

    @Test void sharedLegacyFileIsNotDeletedAndTraversalIsRejected() throws Exception {
        String url = upload(id);
        Product other = new Product("Shared legacy", null, BigDecimal.ONE, 1);
        other.addImages(List.of(url));
        products.saveAndFlush(other);
        service.removeImage(id, filename(url));
        assertThat(Files.exists(directory.resolve(filename(url)))).isTrue();
        assertThatThrownBy(() -> service.removeImage(other.getId(), "../outside.png"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(products.findById(other.getId()).orElseThrow().getImageUrls()).containsExactly(url);
    }

    @Test void existingJsonAndMultipartCreationStillReturnDto() throws Exception {
        mvc.perform(post("/api/admin/products").with(user("admin").roles("ADMIN")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(validUpdate()))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.name").value("Updated"));
        var part = new MockMultipartFile("product", "product.json", "application/json", validUpdate().getBytes());
        mvc.perform(multipart("/api/admin/products").file(part).file(png()).with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.imageUrls.length()").value(1));
    }

    @Test void excessiveNameAndDescriptionLengthsReturn400() throws Exception {
        for (var body : List.of(
                validUpdate().replace(" Updated ", "X".repeat(201)),
                validUpdate().replace("New description", "X".repeat(5001)))) {
            mvc.perform(put("/api/admin/products/{id}", id).with(user("admin").roles("ADMIN")).with(csrf())
                    .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").isNotEmpty());
        }
        assertThat(products.findById(id).orElseThrow().getName()).isEqualTo("Original");
    }

    @Test void jpegIsAcceptedButGifIsRejectedByActualBytes() throws Exception {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "jpeg", bytes);
        mvc.perform(multipart("/api/admin/products/{id}/images", id)
                .file(new MockMultipartFile("images", "../photo.jpg", "image/jpeg", bytes.toByteArray()))
                .with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.imageUrls[0]").value(org.hamcrest.Matchers.endsWith(".jpg")));
        bytes.reset();
        ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "gif", bytes);
        mvc.perform(multipart("/api/admin/products/{id}/images", id)
                .file(new MockMultipartFile("images", "fake.png", "image/png", bytes.toByteArray()))
                .with(user("admin").roles("ADMIN")).with(csrf())).andExpect(status().isBadRequest());
        assertThat(fileCount()).isEqualTo(1);
    }

    @Test void deletingFirstImagePreservesRemainingOrder() throws Exception {
        String first = upload(id);
        String second = upload(id);
        String third = upload(id);
        mvc.perform(delete("/api/admin/products/{id}/images/{file}", id, filename(first))
                .with(user("admin").roles("ADMIN")).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imageUrls[0]").value(second))
                .andExpect(jsonPath("$.imageUrls[1]").value(third));
        assertThat(products.findById(id).orElseThrow().getImageUrls()).containsExactly(second, third);
        assertThat(fileCount()).isEqualTo(2);
    }

    private String upload(Long productId) throws Exception {
        var result = mvc.perform(multipart("/api/admin/products/{id}/images", productId).file(png())
                .with(user("admin").roles("ADMIN")).with(csrf())).andExpect(status().isOk()).andReturn();
        var images = json.readTree(result.getResponse().getContentAsString()).get("imageUrls");
        return images.get(images.size() - 1).asText();
    }
    private MockMultipartFile png() throws Exception {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", bytes);
        return new MockMultipartFile("images", "../../unsafe.png", "image/png", bytes.toByteArray());
    }
    private static String filename(String url) { return url.substring(url.lastIndexOf('/') + 1); }
    private long fileCount() throws Exception { try (var files = Files.list(directory)) { return files.count(); } }
    private String validUpdate() {
        return "{\"name\":\" Updated \",\"description\":\"New description\",\"price\":350.50,\"stock\":9}";
    }
}
