package com.firststep.tcg.payment.verification.slipok;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

/** Ephemeral localhost-only HTTPS fixture. Never disables production TLS checks. */
final class LocalSlipOkServer implements AutoCloseable {
    record Reply(int status, String body, long headerDelay, long bodyDelay, String type, String redirect, boolean disconnect) {
        static Reply json(int status, String body) { return new Reply(status, body, 0, 0, "application/json", null, false); }
    }
    record Request(String method, String path, String authorization, String contentType, byte[] body) {
        @Override public String toString() { return "MockRequest[redacted]"; }
    }
    final HttpsServer server;
    final java.util.concurrent.ExecutorService executor = Executors.newCachedThreadPool();
    final SSLContext clientTls;
    final AtomicReference<Reply> reply = new AtomicReference<>();
    final AtomicReference<Request> received = new AtomicReference<>();
    final AtomicInteger calls = new AtomicInteger();

    LocalSlipOkServer(Path temporary) throws Exception {
        Path store = temporary.resolve("localhost.p12");
        String password = UUID.randomUUID().toString();
        var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", "localhost", "-keyalg", "EC", "-groupname", "secp256r1",
                "-dname", "CN=localhost", "-ext", "SAN=dns:localhost,ip:127.0.0.1", "-validity", "2",
                "-storetype", "PKCS12", "-keystore", store.toString(), "-storepass", password, "-noprompt")
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        if (!process.waitFor(20, java.util.concurrent.TimeUnit.SECONDS)) {
            process.destroyForcibly(); throw new IllegalStateException("Local test certificate generation timed out");
        }
        if (process.exitValue() != 0) throw new IllegalStateException("Local test certificate generation failed");
        var keys = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(store)) { keys.load(input, password.toCharArray()); }
        var km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()); km.init(keys, password.toCharArray());
        var tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()); tm.init(keys);
        var serverTls = SSLContext.getInstance("TLS"); serverTls.init(km.getKeyManagers(), null, null);
        clientTls = SSLContext.getInstance("TLS"); clientTls.init(null, tm.getTrustManagers(), null);
        Files.delete(store);
        server = HttpsServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(serverTls)); server.setExecutor(executor);
        server.createContext("/", exchange -> {
            calls.incrementAndGet();
            try (exchange) {
                received.set(new Request(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                        exchange.getRequestHeaders().getFirst("x-authorization"),
                        exchange.getRequestHeaders().getFirst("Content-Type"), exchange.getRequestBody().readAllBytes()));
                var response = reply.get();
                if (response.disconnect()) return;
                if (response.headerDelay() > 0) Thread.sleep(response.headerDelay());
                exchange.getResponseHeaders().set("Content-Type", response.type());
                if (response.redirect() != null) exchange.getResponseHeaders().set("Location", response.redirect());
                byte[] body = response.body().getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(response.status(), body.length);
                if (response.bodyDelay() > 0) Thread.sleep(response.bodyDelay());
                exchange.getResponseBody().write(body);
            } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
            catch (IOException ignored) { /* Client cancellation on timeout/size limit is expected. */ }
        });
        server.start();
    }
    URI endpoint() { return URI.create("https://127.0.0.1:" + server.getAddress().getPort() + "/api/line/apikey/"); }
    void reset(Reply response) { calls.set(0); received.set(null); reply.set(response); }
    @Override public void close() { server.stop(0); executor.shutdownNow(); }
}
