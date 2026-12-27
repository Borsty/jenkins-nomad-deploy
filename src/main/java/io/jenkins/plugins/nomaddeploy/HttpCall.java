package io.jenkins.plugins.nomaddeploy;

import hudson.remoting.VirtualChannel;
import hudson.util.Secret;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.Serializable;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.time.Duration;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import jenkins.MasterToSlaveFileCallable;

/** One HTTP request to Nomad, sent from the agent the step runs on. */
class HttpCall extends MasterToSlaveFileCallable<HttpCall.Response> {
    private static final long serialVersionUID = 1L;
    private static final int MAX_BODY = 32 * 1024 * 1024;

    private final String url;
    private final Secret token;
    private final String caCertificate;
    private final String body;

    /** @param body JSON for a POST, {@code null} for a GET */
    HttpCall(String url, Secret token, String caCertificate, String body) {
        this.url = url;
        this.token = token;
        this.caCertificate = caCertificate;
        this.body = body;
    }

    @Override
    public Response invoke(File workspace, VirtualChannel channel) throws IOException {
        return send();
    }

    Response send() throws IOException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30));
        if (token != null) {
            request.header("X-Nomad-Token", token.getPlainText());
        }
        if (body != null) {
            request.header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        }
        // No redirects: the token header would follow to the other host
        HttpClient.Builder client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10));
        if (caCertificate != null) {
            client.sslContext(trusting(caCertificate));
        }
        try {
            HttpResponse<InputStream> response =
                    client.build().send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = response.body()) {
                byte[] bytes = in.readNBytes(MAX_BODY + 1);
                if (bytes.length > MAX_BODY) {
                    throw new IOException("Response of " + url + " is larger than " + MAX_BODY + " bytes");
                }
                return new Response(response.statusCode(), new String(bytes, StandardCharsets.UTF_8));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted", e);
        }
    }

    /** Verifies certificates and host names as usual, only against the given CA. */
    @SuppressWarnings("lgtm[jenkins/unsafe-calls]")
    private static SSLContext trusting(String pem) throws IOException {
        try {
            KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
            store.load(null, null);
            int i = 0;
            for (Certificate c : CertificateFactory.getInstance("X.509")
                    .generateCertificates(new ByteArrayInputStream(pem.getBytes(StandardCharsets.US_ASCII)))) {
                store.setCertificateEntry("ca" + i++, c);
            }
            TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init(store);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, tmf.getTrustManagers(), null);
            return context;
        } catch (GeneralSecurityException e) {
            throw new IOException("Cannot use the CA certificate of the Nomad cluster: " + e.getMessage(), e);
        }
    }

    record Response(int status, String body) implements Serializable {}
}
