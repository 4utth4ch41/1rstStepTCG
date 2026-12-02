package com.firststep.tcg.payment.verification.slipok;

import com.firststep.tcg.payment.verification.SlipVerificationProvider;
import java.net.URI;
import java.time.Duration;
import java.util.Set;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.support.ResourcePropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import static org.assertj.core.api.Assertions.*;

class SlipOkConfigurationTest {
    final ApplicationContextRunner context = new ApplicationContextRunner().withUserConfiguration(SlipOkConfiguration.class);

    @Test void disabledByDefaultWithoutAnyCredentialsOrDataSource() {
        context.run(ctx -> {
            assertThat(ctx).hasNotFailed().doesNotHaveBean(SlipVerificationProvider.class);
            assertThat(ctx).doesNotHaveBean(javax.sql.DataSource.class);
        });
    }

    @Test void explicitFalseDoesNotEvenReadInvalidProviderSettings() {
        context.withPropertyValues("app.payments.slipok.enabled=false", "app.payments.slipok.base-uri=http://invalid/")
                .run(ctx -> assertThat(ctx).hasNotFailed().doesNotHaveBean(SlipVerificationProvider.class));
    }

    @Test void explicitEnableConstructsAdapterWithoutStartupCallsOrMandatoryApiKeyProperty() {
        context.withPropertyValues("app.payments.slipok.enabled=true", "app.payments.slipok.branch-id=123")
                .run(ctx -> {
                    assertThat(ctx).hasNotFailed().hasSingleBean(SlipVerificationProvider.class);
                    assertThat(ctx.getBean(SlipVerificationProvider.class).id()).isEqualTo("slipok");
                    assertThat(ctx).doesNotHaveBean(javax.sql.DataSource.class);
                });
    }

    @Test void settingsRejectHttpUnapprovedHostCredentialsQueriesAndUnsafeBranches() {
        for (String uri : new String[]{"http://api.slipok.com/api/line/apikey/", "https://unapproved.invalid/api/",
                "https://user:password@api.slipok.com/api/", "https://api.slipok.com/api/?key=value",
                "https://api.slipok.com/api/#fragment", "https://api.slipok.com/api/../"}) {
            assertThatThrownBy(() -> settings(URI.create(uri), "123", Duration.ofSeconds(2), 65536))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> settings(URI.create("https://api.slipok.com/api/"), "../quota", Duration.ofSeconds(2), 65536))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void settingsRequireBoundedTimeoutAndResponseSize() {
        var uri = URI.create("https://api.slipok.com/api/");
        assertThatThrownBy(() -> settings(uri, "123", Duration.ZERO, 65536)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> settings(uri, "123", Duration.ofSeconds(61), 65536)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> settings(uri, "123", Duration.ofSeconds(2), 10)).isInstanceOf(IllegalArgumentException.class);
        assertThat(settings(uri, "123", Duration.ofSeconds(2), 65536).toString()).isEqualTo("SlipOkSettings[redacted]");
    }

    @Test void applicationPropertiesKeepAdapterDisabledWhenEnvironmentAliasesAreAbsent() {
        withApplicationProperties(Map.of()).run(ctx -> {
            assertThat(ctx).hasNotFailed().doesNotHaveBean(SlipVerificationProvider.class);
            assertThat(ctx.getEnvironment().getProperty("app.payments.slipok.enabled")).isEqualTo("false");
            assertThat(ctx).doesNotHaveBean(javax.sql.DataSource.class);
        });
    }

    @Test void environmentAliasesEnableExistingConfigurationWithoutStartupVerification() {
        withApplicationProperties(Map.of("SLIPOK_ENABLED", "true", "SLIPOK_BRANCH_ID", "123")).run(ctx -> {
            assertThat(ctx).hasNotFailed().hasSingleBean(SlipVerificationProvider.class);
            assertThat(ctx.getEnvironment().getProperty("app.payments.slipok.branch-id")).isEqualTo("123");
            assertThat(ctx.getEnvironment().containsProperty("app.payments.slipok.api-key")).isFalse();
            assertThat(ctx).doesNotHaveBean(javax.sql.DataSource.class);
        });
    }

    @Test void disabledEnvironmentAliasIgnoresUnpreparedBranchAndRequiresNoKey() {
        withApplicationProperties(Map.of("SLIPOK_ENABLED", "false", "SLIPOK_BRANCH_ID", "not-ready"))
                .run(ctx -> assertThat(ctx).hasNotFailed().doesNotHaveBean(SlipVerificationProvider.class));
    }

    @Test void existingExplicitPropertyNamesStillOverrideAliasDefaults() {
        withApplicationProperties(Map.of("SLIPOK_ENABLED", "true", "SLIPOK_BRANCH_ID", "123"))
                .withPropertyValues("app.payments.slipok.enabled=false")
                .run(ctx -> assertThat(ctx).hasNotFailed().doesNotHaveBean(SlipVerificationProvider.class));
    }

    private ApplicationContextRunner withApplicationProperties(Map<String, Object> environment) {
        return context.withInitializer(ctx -> {
            var sources = ctx.getEnvironment().getPropertySources();
            // Context-local isolation: do not read/mutate the developer's real env/credentials.
            sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
            sources.addFirst(new SystemEnvironmentPropertySource("synthetic-slipok-environment", environment));
            try {
                sources.addLast(new ResourcePropertySource("classpath:application.properties"));
            } catch (java.io.IOException ex) { throw new IllegalStateException("Cannot load test configuration", ex); }
        });
    }

    SlipOkSettings settings(URI uri, String branch, Duration timeout, int limit) {
        return new SlipOkSettings(uri, branch, Set.of("api.slipok.com"), Duration.ofSeconds(1), timeout, limit);
    }
}
