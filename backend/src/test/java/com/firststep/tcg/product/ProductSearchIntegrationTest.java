package com.firststep.tcg.product;

import com.firststep.tcg.Accounts;
import com.firststep.tcg.ApiErrors;
import com.firststep.tcg.SecurityConfig;
import java.math.BigDecimal;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real JPA and security chain, isolated from application runners and PostgreSQL. */
@SpringBootTest(classes = ProductSearchIntegrationTest.TestConfig.class, properties = {
        "spring.datasource.url=jdbc:h2:mem:product-search-tests;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.flyway.enabled=false",
        "spring.liquibase.enabled=false"
})
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Transactional
class ProductSearchIntegrationTest {

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    @EntityScan(basePackages = "com.firststep.tcg")
    @EnableJpaRepositories(basePackageClasses = Accounts.class)
    @Import({ProductController.class, ProductService.class, SecurityConfig.class, ApiErrors.class})
    static class TestConfig { }

    @Autowired MockMvc mvc;
    @Autowired ProductRepository repository;
    @Autowired ProductService service;
    @Autowired DataSource dataSource;
    private Product first;
    private Product second;
    private Product third;
    private Product inactive;

    @BeforeEach
    void seedH2Only() throws Exception {
        try (var connection = dataSource.getConnection()) {
            assertThat(connection.getMetaData().getURL())
                    .startsWith("jdbc:h2:mem:product-search-tests");
        }
        first = save("Vanguard Alpha", true);
        second = save("Sleeves", true);
        third = save("vAnGuArD Beta", true);
        inactive = save("Vanguard Hidden", false);
    }

    @Test
    void anonymousSearchShouldBeCaseInsensitiveTrimmedAndActiveOnly() throws Exception {
        mvc.perform(get("/api/products/search").param("keyword", "  VANGUARD  "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.content[0].id").value(third.getId()))
                .andExpect(jsonPath("$.content[1].id").value(first.getId()))
                .andExpect(jsonPath("$.content[0].active").value(true))
                .andExpect(jsonPath("$.content[1].active").value(true));
    }

    @Test
    void omittedKeywordShouldUseDefaultPageAndSize() throws Exception {
        mvc.perform(get("/api/products/search"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.number").value(0))
                .andExpect(jsonPath("$.size").value(12))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content", hasSize(3)));
    }

    @Test
    void blankKeywordShouldPaginateAllActiveProductsInDescendingIdOrder() throws Exception {
        mvc.perform(get("/api/products/search").param("keyword", " ").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.content", hasSize(2)))
                .andExpect(jsonPath("$.content[0].id").value(third.getId()))
                .andExpect(jsonPath("$.content[1].id").value(second.getId()));
        mvc.perform(get("/api/products/search").param("keyword", "").param("size", "2").param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.number").value(1))
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].id").value(first.getId()));
    }

    @Test
    void nullKeywordAtServiceShouldReturnAllActiveProducts() {
        assertThat(service.searchAvailableProducts(null, 0, 100).getContent())
                .extracting(Product::getId)
                .containsExactly(third.getId(), second.getId(), first.getId());
    }

    @ParameterizedTest
    @CsvSource({"-1,12", "0,0", "0,101"})
    void invalidPaginationShouldReturn400(int page, int size) throws Exception {
        mvc.perform(get("/api/products/search")
                        .param("page", String.valueOf(page)).param("size", String.valueOf(size)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").isNotEmpty());
    }

    @Test
    void unmatchedKeywordAndOutOfRangePageShouldReturnEmptyContent() throws Exception {
        mvc.perform(get("/api/products/search").param("keyword", "nonexistent"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.content", hasSize(0)));
        mvc.perform(get("/api/products/search").param("page", "99").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content", hasSize(0)));
    }

    @Test
    void originalListAndDetailShouldRemainPublicAndActiveOnly() throws Exception {
        mvc.perform(get("/api/products"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)));
        mvc.perform(get("/api/products/{id}", first.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Vanguard Alpha"))
                .andExpect(jsonPath("$.price").value(250))
                .andExpect(jsonPath("$.active").value(true));
        mvc.perform(get("/api/products/{id}", inactive.getId()))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/products/{id}", Long.MAX_VALUE))
                .andExpect(status().isNotFound());
    }

    @Test
    void realSecurityChainShouldStillRejectAnonymousAdminRequest() throws Exception {
        mvc.perform(get("/api/admin/products")).andExpect(status().isUnauthorized());
    }

    private Product save(String name, boolean active) {
        Product product = new Product(name, "Test only", new BigDecimal("250.00"), 10);
        ReflectionTestUtils.setField(product, "active", active);
        return repository.saveAndFlush(product);
    }
}
