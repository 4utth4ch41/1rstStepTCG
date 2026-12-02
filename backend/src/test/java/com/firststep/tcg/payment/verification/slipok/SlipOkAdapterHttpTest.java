package com.firststep.tcg.payment.verification.slipok;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.firststep.tcg.payment.verification.BankTransactionKey;
import com.firststep.tcg.payment.verification.SlipVerificationRequest;
import com.firststep.tcg.payment.verification.VerificationStatus;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.assertj.core.api.Assertions.*;
import static com.firststep.tcg.payment.verification.slipok.LocalSlipOkServer.Reply;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SlipOkAdapterHttpTest {
    @TempDir static Path temporary;
    LocalSlipOkServer server;
    final ObjectMapper mapper = new ObjectMapper();
    final String syntheticKey = "synthetic-only-slipok-key";
    final byte[] syntheticSlip = "SYNTHETIC_PRIVATE_IMAGE_BYTES".getBytes(StandardCharsets.UTF_8);
    final SlipVerificationRequest request = new SlipVerificationRequest(1, 1, "mock-request", new BigDecimal("198.00"),
            "test-merchant", "test-enrollment", "image/png", syntheticSlip);
    // TRUST EXISTS ONLY IN THIS TEST FIXTURE. It is NOT a bank identity policy.
    final SlipOkEvidencePolicy testTrust = (e, r) -> Optional.of(new SlipOkEvidencePolicy.TrustedIdentity(
            new BankTransactionKey("synthetic-test-network", e.transactionReference()), "test-merchant"));
    static final String SUCCESS = """
        {"success":true,"data":{"success":true,"transRef":"synthetic-ref-1",
        "sendingBank":"004","receivingBank":"006","amount":198.00,
        "transTimestamp":"2026-12-02T01:00:00.000Z","paidLocalCurrency":"764","countryCode":"TH",
        "receiver":{"account":{"type":"BANKAC","value":"xxx-x-x0000-x"},"proxy":{"type":"","value":""}}}}
        """;
    @BeforeAll void start() throws Exception { server = new LocalSlipOkServer(temporary); }
    @AfterAll void stop() { if (server != null) server.close(); }
    @BeforeEach void reset() { server.reset(Reply.json(200, SUCCESS)); }
    @AfterEach void clearTransaction() { TransactionSynchronizationManager.clear(); }

    SlipOkAdapter adapter(SlipOkEvidencePolicy policy, Supplier<String> key, Duration timeout, int limit) {
        var settings = new SlipOkSettings(server.endpoint(), "123", Set.of("127.0.0.1"), Duration.ofMillis(200), timeout, limit);
        var client = HttpClient.newBuilder().sslContext(server.clientTls).connectTimeout(settings.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER).version(HttpClient.Version.HTTP_1_1).build();
        return new SlipOkAdapter(settings, key, mapper, policy, client);
    }
    SlipOkAdapter adapter() { return adapter(testTrust, () -> syntheticKey, Duration.ofSeconds(3), 65536); }

    @Test void validProviderResponseMapsOnlyWithExplicitTrustedIdentityAndSendsPrivateMultipart() {
        var result = adapter().verify(request, Duration.ofSeconds(3));
        assertThat(result.status()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(result.amount()).isEqualByComparingTo("198.00");
        assertThat(result.transaction().reference()).isEqualTo("synthetic-ref-1");
        assertThat(server.calls.get()).isEqualTo(1);
        var sent = server.received.get();
        assertThat(sent.method()).isEqualTo("POST"); assertThat(sent.path()).isEqualTo("/api/line/apikey/123");
        assertThat(sent.authorization()).isEqualTo(syntheticKey);
        assertThat(sent.contentType()).startsWith("multipart/form-data; boundary=");
        String body = new String(sent.body(), StandardCharsets.UTF_8);
        assertThat(body).contains("name=\"files\"; filename=\"slip.png\"", "Content-Type: image/png", "name=\"log\"\r\n\r\ntrue",
                "name=\"amount\"\r\n\r\n198.00", new String(syntheticSlip, StandardCharsets.UTF_8));
        assertThat(body).doesNotContain("name=\"url\"", syntheticKey, "mock-request", "test-merchant");
    }

    @ParameterizedTest
    @CsvSource({"1000,UNKNOWN,PROVIDER_REQUEST_INVALID", "1001,UNKNOWN,PROVIDER_BRANCH_INVALID",
        "1002,UNKNOWN,PROVIDER_UNAUTHORIZED", "1003,UNKNOWN,PROVIDER_PACKAGE_EXPIRED", "1004,UNKNOWN,PROVIDER_QUOTA_EXHAUSTED",
        "1005,REJECTED,INVALID_SLIP", "1006,REJECTED,INVALID_SLIP", "1007,REJECTED,MISSING_QR", "1008,REJECTED,INVALID_QR",
        "1009,UNKNOWN,BANK_UNAVAILABLE", "1010,UNKNOWN,BANK_DELAY", "1011,REJECTED,SLIP_EXPIRED_OR_NOT_FOUND",
        "1012,UNKNOWN,DUPLICATE_SLIP_RECONCILE", "1013,REJECTED,AMOUNT_MISMATCH", "1014,REJECTED,RECEIVER_MISMATCH",
        "9999,UNKNOWN,UNKNOWN_PROVIDER_CODE"})
    void documentedErrorsNeverBecomeVerifiedAndAreNotRetried(int code, VerificationStatus status, String expected) {
        server.reply.set(Reply.json(code == 1002 ? 401 : 400,
                "{\"code\":" + code + ",\"message\":\"untrusted-provider-message\",\"data\":{\"success\":true}}"));
        var result = adapter().verify(request, Duration.ofSeconds(3));
        assertThat(result.status()).isEqualTo(status); assertThat(result.code()).isEqualTo(expected);
        assertThat(result.transaction()).isNull(); assertThat(server.calls.get()).isEqualTo(1);
    }

    @Test void httpSuccessIsNotReceiverOrIdentityProof() {
        var result = adapter(SlipOkEvidencePolicy.unverified(), () -> syntheticKey, Duration.ofSeconds(3), 65536)
                .verify(request, Duration.ofSeconds(3));
        assertThat(result.status()).isEqualTo(VerificationStatus.UNKNOWN);
        assertThat(result.code()).isEqualTo("RECEIVER_OR_IDENTITY_NOT_VERIFIED");
        assertThat(result.transaction()).isNull();
    }

    @Test void providerSuccessWithWrongAmountIsRejectedLocally() {
        server.reply.set(Reply.json(200, SUCCESS.replace("198.00", "199.00")));
        assertThat(adapter().verify(request, Duration.ofSeconds(3)).code()).isEqualTo("AMOUNT_MISMATCH");
    }

    @Test void mismatchedTrustedReceiverIsRejectedLocally() {
        SlipOkEvidencePolicy wrong = (e, r) -> Optional.of(new SlipOkEvidencePolicy.TrustedIdentity(
                new BankTransactionKey("synthetic-test", e.transactionReference()), "other-merchant"));
        assertThat(adapter(wrong, () -> syntheticKey, Duration.ofSeconds(3), 65536).verify(request, Duration.ofSeconds(3)).code())
                .isEqualTo("RECEIVER_MISMATCH");
    }

    @ParameterizedTest @CsvSource({"transRef", "sendingBank", "receivingBank", "transTimestamp", "amount", "receiver", "paidLocalCurrency", "countryCode"})
    void missingEvidenceFieldsFailClosed(String field) throws Exception {
        ObjectNode root = (ObjectNode) mapper.readTree(SUCCESS); ((ObjectNode) root.get("data")).remove(field);
        server.reply.set(Reply.json(200, root.toString()));
        var result = adapter().verify(request, Duration.ofSeconds(3));
        assertThat(result.status()).isEqualTo(VerificationStatus.UNKNOWN);
        assertThat(result.transaction()).isNull();
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"not-json", "null", "[]", "{}", "{\"success\":false}",
        "{\"success\":true,\"success\":false}", "{} {}", "{\"code\":1012,\"success\":true,\"data\":{\"success\":true}}"})
    void malformedContradictoryOrUnverifiedResponsesFailClosed(String body) {
        server.reply.set(Reply.json(200, body));
        assertThat(adapter().verify(request, Duration.ofSeconds(3)).status()).isEqualTo(VerificationStatus.UNKNOWN);
    }

    @Test void wrongCurrencyAndInvalidTimestampFailClosed() {
        for (String body : new String[]{SUCCESS.replace("764", "840"), SUCCESS.replace("2026-12-02T01:00:00.000Z", "bad-time")}) {
            server.reply.set(Reply.json(200, body));
            assertThat(adapter().verify(request, Duration.ofSeconds(3)).code()).isEqualTo("MALFORMED_RESPONSE");
        }
    }

    @Test void extremeNumbersAndExcessiveJsonDepthFailClosedWithoutLargeAllocations() {
        for (String body : new String[]{SUCCESS.replace("198.00", "1e100000000"),
                SUCCESS.replace("198.00", "1.001"),
                "{\"ignored\":" + "[".repeat(40) + "0" + "]".repeat(40) + "}"}) {
            server.reply.set(Reply.json(200, body));
            assertThat(adapter().verify(request, Duration.ofSeconds(3)).code()).isEqualTo("MALFORMED_RESPONSE");
        }
    }

    @Test void responseSizeIsBoundedBeforeJsonParsing() {
        server.reply.set(Reply.json(200, "x".repeat(8192)));
        assertThat(adapter(testTrust, () -> syntheticKey, Duration.ofSeconds(3), 1024).verify(request, Duration.ofSeconds(3)).code())
                .isEqualTo("RESPONSE_TOO_LARGE");
    }

    @Test void headersTimeoutIsUnknownWithNoRetry() {
        server.reply.set(new Reply(200, SUCCESS, 2000, 0, "application/json", null, false));
        var result = adapter().verify(request, Duration.ofMillis(500));
        assertThat(result.code()).isEqualTo("PROVIDER_TIMEOUT"); assertThat(server.calls.get()).isLessThanOrEqualTo(1);
    }

    @Test void deadlineAlsoCoversSlowResponseBody() {
        server.reply.set(new Reply(200, SUCCESS, 0, 2000, "application/json", null, false));
        var result = adapter().verify(request, Duration.ofMillis(500));
        assertThat(result.code()).isEqualTo("PROVIDER_TIMEOUT"); assertThat(server.calls.get()).isEqualTo(1);
    }

    @Test void networkFailureIsNotRetriedAndCannotLeakTransportOrProviderData() {
        server.reply.set(new Reply(200, "", 0, 0, "application/json", null, true));
        var adapter = adapter(); var result = adapter.verify(request, Duration.ofSeconds(3));
        assertThat(result.code()).isEqualTo("NETWORK_FAILURE"); assertThat(server.calls.get()).isEqualTo(1);
        assertThat(result.toString() + adapter.toString() + request.toString()).doesNotContain(syntheticKey, new String(syntheticSlip, StandardCharsets.UTF_8));
    }

    @Test void redirectsAreNotFollowedEvenToAnExternalHostOrHttp() {
        for (String target : new String[]{"https://external.invalid/", "http://127.0.0.1:1/"}) {
            server.reset(new Reply(302, "redirect", 0, 0, "text/html", target, false));
            assertThat(adapter().verify(request, Duration.ofSeconds(3)).code()).isEqualTo("REDIRECT_BLOCKED");
            assertThat(server.calls.get()).isEqualTo(1);
        }
    }

    @ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(ints={201, 404, 500, 503})
    void unexpectedStatusCannotBeVerified(int status) {
        server.reply.set(Reply.json(status, SUCCESS));
        assertThat(adapter().verify(request, Duration.ofSeconds(3)).code()).isEqualTo("UNEXPECTED_HTTP_STATUS");
        assertThat(server.calls.get()).isEqualTo(1);
    }

    @Test void rateLimitAndNonJsonResponsesFailClosed() {
        server.reply.set(Reply.json(429, SUCCESS));
        assertThat(adapter().verify(request, Duration.ofSeconds(3)).code()).isEqualTo("PROVIDER_RATE_LIMIT");
        server.reply.set(new Reply(200, SUCCESS, 0, 0, "text/html", null, false));
        assertThat(adapter().verify(request, Duration.ofSeconds(3)).code()).isEqualTo("UNEXPECTED_CONTENT_TYPE");
    }

    @Test void missingKeyAndUnsafeHeaderValuesPerformNoHttpRequest() {
        for (String key : new String[]{"", "\r\nunsafe"}) {
            assertThat(adapter(testTrust, () -> key, Duration.ofSeconds(3), 65536).verify(request, Duration.ofSeconds(3)).status())
                    .isEqualTo(VerificationStatus.UNKNOWN);
        }
        assertThat(server.calls.get()).isZero();
    }

    @Test void directInvocationInsideTransactionIsRefusedBeforeReadingKeyOrMakingHttp() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        var adapter = adapter(testTrust, () -> { throw new AssertionError("Key must not be read"); }, Duration.ofSeconds(3), 65536);
        assertThatThrownBy(() -> adapter.verify(request, Duration.ofSeconds(3))).isInstanceOf(IllegalStateException.class);
        assertThat(server.calls.get()).isZero();
    }

    @Test void rawProviderMessageIsNeverReturnedInInternalResult() {
        server.reply.set(Reply.json(400, "{\"code\":1004,\"message\":\"" + syntheticKey + "\"}"));
        var result = adapter().verify(request, Duration.ofSeconds(3));
        assertThat(result.code() + result.toString()).doesNotContain(syntheticKey, "untrusted-provider-message");
    }

    @Test void productionClientDoesNotTrustTheEphemeralTestCertificate() {
        var settings = new SlipOkSettings(server.endpoint(), "123", Set.of("127.0.0.1"),
                Duration.ofSeconds(1), Duration.ofSeconds(3), 65536);
        var productionTls = new SlipOkAdapter(settings, () -> syntheticKey, mapper, testTrust);
        assertThat(productionTls.verify(request, Duration.ofSeconds(3)).code()).isEqualTo("NETWORK_FAILURE");
        assertThat(server.calls.get()).isZero();
    }
}
