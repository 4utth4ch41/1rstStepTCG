package com.firststep.tcg.payment.verification.slipok;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.firststep.tcg.payment.verification.SlipVerificationProvider;
import java.net.URI;
import java.time.Duration;
import java.util.Arrays;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/** Disabled by default. Construction performs no HTTP, quota or database calls. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "app.payments.slipok.enabled", havingValue = "true", matchIfMissing = false)
public class SlipOkConfiguration {
    @Bean
    @ConditionalOnMissingBean(SlipVerificationProvider.class)
    SlipOkAdapter slipOkAdapter(Environment env, ObjectProvider<ObjectMapper> mappers,
            ObjectProvider<SlipOkEvidencePolicy> policies) {
        var hosts = Arrays.stream(env.getProperty("app.payments.slipok.allowed-hosts", "api.slipok.com").split(","))
                .map(String::strip).filter(s -> !s.isEmpty()).collect(Collectors.toSet());
        var settings = new SlipOkSettings(
                URI.create(env.getProperty("app.payments.slipok.base-uri", "https://api.slipok.com/api/line/apikey/")),
                env.getProperty("app.payments.slipok.branch-id", ""), hosts,
                Duration.parse(env.getProperty("app.payments.slipok.connect-timeout", "PT2S")),
                Duration.parse(env.getProperty("app.payments.slipok.request-timeout", "PT5S")),
                env.getProperty("app.payments.slipok.max-response-bytes", Integer.class, 65536));
        // No Spring property binding for credentials; a Secret Manager can supply
        // a custom adapter bean instead. Key is fetched lazily and never logged.
        return new SlipOkAdapter(settings, () -> System.getenv("SLIPOK_API_KEY"),
                mappers.getIfAvailable(ObjectMapper::new), policies.getIfAvailable(SlipOkEvidencePolicy::unverified));
    }
}
