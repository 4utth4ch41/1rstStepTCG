package com.firststep.tcg.payment.verification.slipok;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/** No API key belongs in configuration records, application properties or logs. */
public record SlipOkSettings(URI baseUri, String branchId, Set<String> allowedHosts,
        Duration connectTimeout, Duration requestTimeout, int maxResponseBytes) {
    public SlipOkSettings {
        if (allowedHosts == null || allowedHosts.isEmpty()) throw invalid();
        allowedHosts = allowedHosts.stream().map(host -> host.toLowerCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());
        if (baseUri == null || !"https".equalsIgnoreCase(baseUri.getScheme()) || baseUri.getHost() == null
                || !allowedHosts.contains(baseUri.getHost().toLowerCase(Locale.ROOT))
                || baseUri.getRawUserInfo() != null || baseUri.getRawQuery() != null || baseUri.getRawFragment() != null
                || baseUri.getPath() == null || !baseUri.getPath().endsWith("/")
                || !baseUri.normalize().equals(baseUri) || baseUri.getPort() == 0
                || branchId == null || !branchId.matches("[0-9]{1,40}")) throw invalid();
        if (connectTimeout == null || requestTimeout == null || connectTimeout.isNegative() || connectTimeout.isZero()
                || requestTimeout.isNegative() || requestTimeout.isZero() || connectTimeout.compareTo(requestTimeout) > 0
                || requestTimeout.compareTo(Duration.ofSeconds(60)) > 0
                || maxResponseBytes < 1024 || maxResponseBytes > 1024 * 1024) throw invalid();
    }

    public URI endpoint() { return baseUri.resolve(branchId); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid SlipOK HTTPS settings"); }
    @Override public String toString() { return "SlipOkSettings[redacted]"; }
}
