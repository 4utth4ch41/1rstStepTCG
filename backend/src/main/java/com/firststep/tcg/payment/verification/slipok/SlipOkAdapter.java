package com.firststep.tcg.payment.verification.slipok;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.firststep.tcg.payment.verification.SlipVerificationProvider;
import com.firststep.tcg.payment.verification.SlipVerificationRequest;
import com.firststep.tcg.payment.verification.SlipVerificationResult;
import com.firststep.tcg.payment.verification.VerificationStatus;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Official contract: https://slipok.com/api-documentation/check-slip/
 * No live payment integration, automatic approval, redirects, HTTP fallback or
 * application-level retries. An uncertain exchange must be reconciled, not replayed.
 */
public final class SlipOkAdapter implements SlipVerificationProvider {
    private final SlipOkSettings settings;
    private final Supplier<String> apiKey;
    private final ObjectMapper mapper;
    private final SlipOkEvidencePolicy evidencePolicy;
    private final HttpClient client;

    public SlipOkAdapter(SlipOkSettings settings, Supplier<String> apiKey, ObjectMapper mapper,
            SlipOkEvidencePolicy evidencePolicy) {
        this(settings, apiKey, mapper, evidencePolicy, HttpClient.newBuilder()
                .connectTimeout(settings.connectTimeout()).followRedirects(HttpClient.Redirect.NEVER)
                .version(HttpClient.Version.HTTP_1_1).build());
    }

    // Test injection permits a local test CA; production uses platform TLS validation.
    SlipOkAdapter(SlipOkSettings settings, Supplier<String> apiKey, ObjectMapper mapper,
            SlipOkEvidencePolicy evidencePolicy, HttpClient client) {
        this.settings = Objects.requireNonNull(settings);
        this.apiKey = Objects.requireNonNull(apiKey);
        this.mapper = Objects.requireNonNull(mapper).copy()
                .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
        this.mapper.getFactory().setStreamReadConstraints(com.fasterxml.jackson.core.StreamReadConstraints.builder()
                .maxNestingDepth(32).maxNumberLength(64).maxStringLength(settings.maxResponseBytes()).build());
        this.evidencePolicy = Objects.requireNonNull(evidencePolicy);
        this.client = Objects.requireNonNull(client);
        if (client.followRedirects() != HttpClient.Redirect.NEVER || client.connectTimeout().isEmpty()) {
            throw new IllegalArgumentException("Bounded TLS client without redirects required");
        }
    }

    @Override public String id() { return "slipok"; }
    @Override public String toString() { return "SlipOkAdapter[credentials=redacted]"; }

    @Override public SlipVerificationResult verify(SlipVerificationRequest request, Duration timeout) {
        Objects.requireNonNull(request);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("External verification must run outside database transactions");
        }
        if (timeout == null || timeout.isZero() || timeout.isNegative()) throw new IllegalArgumentException("Positive timeout required");
        Duration budget = timeout.compareTo(settings.requestTimeout()) < 0 ? timeout : settings.requestTimeout();
        CompletableFuture<HttpResponse<byte[]>> pending = null;
        try {
            String key = apiKey.get();
            if (key == null || key.isBlank()) return unknown("MISSING_API_KEY");
            if (key.length() > 512 || key.chars().anyMatch(c -> c < 33 || c > 126)) return unknown("INVALID_API_KEY_CONFIGURATION");
            String boundary = "firststep-" + UUID.randomUUID();
            var http = HttpRequest.newBuilder(settings.endpoint()).timeout(budget)
                    .header("x-authorization", key).header("Accept", "application/json")
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(multipart(request, boundary))).build();
            pending = client.sendAsync(http, info -> new LimitedBody(settings.maxResponseBytes()));
            // Includes the entire bounded body, not just response headers.
            HttpResponse<byte[]> response = pending.get(budget.toNanos(), TimeUnit.NANOSECONDS);
            return map(response, request);
        } catch (TimeoutException ex) {
            if (pending != null) pending.cancel(true);
            return unknown("PROVIDER_TIMEOUT");
        } catch (InterruptedException ex) {
            if (pending != null) pending.cancel(true);
            Thread.currentThread().interrupt();
            return unknown("PROVIDER_INTERRUPTED");
        } catch (ExecutionException ex) {
            if (hasCause(ex, ResponseTooLarge.class)) return unknown("RESPONSE_TOO_LARGE");
            if (hasCause(ex, HttpTimeoutException.class)) return unknown("PROVIDER_TIMEOUT");
            return unknown("NETWORK_FAILURE");
        } catch (RuntimeException ex) {
            // Never log/persist raw HTTP exception messages, headers or response bodies.
            return unknown("PROVIDER_PROTOCOL_ERROR");
        }
    }

    private byte[] multipart(SlipVerificationRequest request, String boundary) {
        var body = new ByteArrayOutputStream();
        field(body, boundary, "log", "true");
        field(body, boundary, "amount", request.expectedAmount().toPlainString());
        text(body, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"files\"; filename=\"slip."
                + (request.contentType().equals("image/png") ? "png" : "jpg") + "\"\r\nContent-Type: " + request.contentType() + "\r\n\r\n");
        body.writeBytes(request.slip());
        text(body, "\r\n--" + boundary + "--\r\n");
        return body.toByteArray();
    }
    private void field(ByteArrayOutputStream out, String boundary, String name, String value) {
        text(out, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n");
    }
    private void text(ByteArrayOutputStream out, String text) { out.writeBytes(text.getBytes(StandardCharsets.UTF_8)); }

    private SlipVerificationResult map(HttpResponse<byte[]> response, SlipVerificationRequest request) {
        int status = response.statusCode();
        if (status >= 300 && status < 400) return unknown("REDIRECT_BLOCKED");
        if (status != 200 && status != 400 && status != 401 && status != 403 && status != 429) return unknown("UNEXPECTED_HTTP_STATUS");
        if (status == 429) return unknown("PROVIDER_RATE_LIMIT");
        String type = response.headers().firstValue("Content-Type").orElse("").split(";", 2)[0].strip();
        if (!type.equalsIgnoreCase("application/json")) return unknown("UNEXPECTED_CONTENT_TYPE");
        try {
            JsonNode root = mapper.readTree(response.body());
            if (root == null || !root.isObject()) return unknown("MALFORMED_RESPONSE");
            if (root.has("code")) {
                if (!root.get("code").isIntegralNumber() || !root.get("code").canConvertToInt()) return unknown("MALFORMED_RESPONSE");
                if (status == 200) return unknown("CONTRADICTORY_RESPONSE");
                return providerError(root.get("code").intValue());
            }
            if (status == 401 || status == 403) return unknown("PROVIDER_UNAUTHORIZED");
            if (status != 200) return unknown("UNEXPECTED_HTTP_STATUS");
            JsonNode data = root.get("data");
            if (!isTrue(root.get("success")) || data == null || !data.isObject() || !isTrue(data.get("success"))) {
                return unknown("PROVIDER_NOT_VERIFIED");
            }
            var evidence = evidence(data);
            if (evidence.amount().compareTo(request.expectedAmount()) != 0) return rejected("AMOUNT_MISMATCH");
            var trusted = evidencePolicy.identify(evidence, request);
            if (trusted.isEmpty()) return unknown("RECEIVER_OR_IDENTITY_NOT_VERIFIED");
            var identity = trusted.get();
            return new SlipVerificationResult(VerificationStatus.VERIFIED, "SLIPOK_VERIFIED", identity.transaction(),
                    evidence.amount(), "THB", identity.receiverId(), evidence.transferredAt()).checkedAgainst(request);
        } catch (IOException | IllegalArgumentException | java.time.DateTimeException | ArithmeticException ex) {
            return unknown("MALFORMED_RESPONSE");
        }
    }

    private SlipOkEvidencePolicy.Evidence evidence(JsonNode data) {
        String reference = requiredText(data, "transRef", 25);
        String sending = requiredText(data, "sendingBank", 3), receiving = requiredText(data, "receivingBank", 3);
        if (!sending.matches("[0-9]{3}") || !receiving.matches("[0-9]{3}")) throw invalid();
        if (!requiredText(data, "paidLocalCurrency", 3).equals("764") || !requiredText(data, "countryCode", 2).equals("TH")) throw invalid();
        if (!data.path("amount").isNumber()) throw invalid();
        BigDecimal amount = data.get("amount").decimalValue();
        // Reject extreme exponents BEFORE setScale could allocate a huge integer.
        if (amount.signum() < 0 || (long) amount.precision() - amount.scale() > 28
                || amount.stripTrailingZeros().scale() > 2) throw invalid();
        amount = amount.setScale(2, java.math.RoundingMode.UNNECESSARY);
        // The schema marks transTimestamp mandatory, but older examples omit it.
        // Do not guess timezone from transDate/transTime until that contract is agreed.
        Instant time = Instant.parse(requiredText(data, "transTimestamp", 40));
        JsonNode receiver = data.get("receiver");
        if (receiver == null || !receiver.isObject()) throw invalid();
        JsonNode account = receiver.get("account"), proxy = receiver.get("proxy");
        if (account == null || !account.isObject() || proxy == null || !proxy.isObject()) throw invalid();
        return new SlipOkEvidencePolicy.Evidence(sending, receiving, reference, amount, time,
                requiredText(account, "type", 12), requiredText(account, "value", 40),
                optionalText(proxy, "type", 12), optionalText(proxy, "value", 128));
    }
    private String requiredText(JsonNode object, String name, int max) {
        String value = optionalText(object, name, max);
        if (value.isBlank() || !value.equals(value.strip())) throw invalid();
        return value;
    }
    private String optionalText(JsonNode object, String name, int max) {
        JsonNode node = object.get(name);
        if (node == null || node.isNull()) return "";
        if (!node.isTextual()) throw invalid();
        String value = node.textValue();
        if (value.length() > max || value.chars().anyMatch(Character::isISOControl)) throw invalid();
        return value;
    }
    private boolean isTrue(JsonNode value) { return value != null && value.isBoolean() && value.booleanValue(); }
    private IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid SlipOK evidence"); }

    private SlipVerificationResult providerError(int code) {
        return switch (code) {
            case 1000 -> unknown("PROVIDER_REQUEST_INVALID");
            case 1001 -> unknown("PROVIDER_BRANCH_INVALID");
            case 1002 -> unknown("PROVIDER_UNAUTHORIZED");
            case 1003 -> unknown("PROVIDER_PACKAGE_EXPIRED");
            case 1004 -> unknown("PROVIDER_QUOTA_EXHAUSTED");
            case 1005, 1006 -> rejected("INVALID_SLIP");
            case 1007 -> rejected("MISSING_QR");
            case 1008 -> rejected("INVALID_QR");
            case 1009 -> unknown("BANK_UNAVAILABLE");
            case 1010 -> unknown("BANK_DELAY");
            // UNKNOWN deliberately blocks automatic retries: bank minimum delay,
            // quota and duplicate reconciliation are not represented in V8 yet.
            case 1011 -> rejected("SLIP_EXPIRED_OR_NOT_FOUND");
            case 1012 -> unknown("DUPLICATE_SLIP_RECONCILE");
            case 1013 -> rejected("AMOUNT_MISMATCH");
            case 1014 -> rejected("RECEIVER_MISMATCH");
            default -> unknown("UNKNOWN_PROVIDER_CODE");
        };
    }
    private SlipVerificationResult unknown(String code) { return SlipVerificationResult.failure(VerificationStatus.UNKNOWN, code); }
    private SlipVerificationResult rejected(String code) { return SlipVerificationResult.failure(VerificationStatus.REJECTED, code); }
    private boolean hasCause(Throwable ex, Class<? extends Throwable> type) {
        for (Throwable t = ex; t != null; t = t.getCause()) if (type.isInstance(t)) return true;
        return false;
    }

    private static final class ResponseTooLarge extends IOException { }
    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final int limit;
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> body = new CompletableFuture<>();
        private Flow.Subscription subscription;
        LimitedBody(int limit) { this.limit = limit; }
        @Override public CompletionStage<byte[]> getBody() { return body; }
        @Override public void onSubscribe(Flow.Subscription subscription) { this.subscription = subscription; subscription.request(1); }
        @Override public void onNext(List<ByteBuffer> chunks) {
            for (ByteBuffer buffer : chunks) {
                if (buffer.remaining() > limit - bytes.size()) {
                    subscription.cancel(); body.completeExceptionally(new ResponseTooLarge()); return;
                }
                byte[] chunk = new byte[buffer.remaining()]; buffer.get(chunk); bytes.writeBytes(chunk);
            }
            subscription.request(1);
        }
        @Override public void onError(Throwable error) { body.completeExceptionally(error); }
        @Override public void onComplete() { body.complete(bytes.toByteArray()); }
    }
}
