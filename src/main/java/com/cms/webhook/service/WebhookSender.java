package com.cms.webhook.service;

import com.cms.config.properties.WebhookProperties;
import org.springframework.stereotype.Component;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.Map;

/**
 * Minimal, explicit HTTPS client for webhook delivery.
 *
 * <p>It connects to the exact {@link InetAddress} the SSRF guard validated (pinning the
 * address), performs the TLS handshake with SNI and hostname verification, sends one
 * request, and never follows a redirect. Response bodies are read only to bound them at
 * 16 KB and are discarded. This deliberately avoids a pooled client whose resolver could
 * re-resolve to a different address.
 */
@Component
public class WebhookSender {

    public static final int MAX_RESPONSE_BYTES = 16 * 1024;
    private static final int MAX_HEADER_BYTES = 32 * 1024;

    private final SSLContext sslContext;
    private final boolean trustAll;
    private final int connectTimeoutMs;
    private final int requestTimeoutMs;

    public WebhookSender(WebhookProperties properties) {
        this.sslContext = properties.trustAllTls() ? trustAllContext() : defaultContext();
        this.trustAll = properties.trustAllTls();
        this.connectTimeoutMs = (int) Math.max(1, properties.connectTimeout().toMillis());
        this.requestTimeoutMs = (int) Math.max(1, properties.requestTimeout().toMillis());
    }

    public Result send(SsrfGuard.Target target, byte[] body, Map<String, String> headers) {
        long started = System.nanoTime();
        Socket raw = new Socket();
        try {
            InetAddress address = target.addresses().getFirst();
            raw.connect(new InetSocketAddress(address, target.port()), connectTimeoutMs);
            raw.setSoTimeout(requestTimeoutMs);

            SSLSocket socket = (SSLSocket) sslContext.getSocketFactory()
                    .createSocket(raw, target.host(), target.port(), true);
            SSLParameters parameters = socket.getSSLParameters();
            parameters.setServerNames(List.of(new SNIHostName(target.host())));
            if (!trustAll) {
                parameters.setEndpointIdentificationAlgorithm("HTTPS");
            }
            socket.setSSLParameters(parameters);
            socket.setSoTimeout(requestTimeoutMs);
            socket.startHandshake();

            write(socket.getOutputStream(), target, body, headers);
            int status = readStatus(socket.getInputStream());
            socket.close();
            long duration = (System.nanoTime() - started) / 1_000_000;
            if (status < 200 || status > 299) {
                return new Result(status, false, duration,
                        status < 0 ? "Invalid HTTP response" : "HTTP " + status);
            }
            return new Result(status, true, duration, null);
        } catch (IOException | RuntimeException ex) {
            long duration = (System.nanoTime() - started) / 1_000_000;
            return new Result(-1, false, duration, sanitize(ex));
        } finally {
            try {
                raw.close();
            } catch (IOException ignored) {
                // Already closed or never connected.
            }
        }
    }

    private void write(OutputStream output, SsrfGuard.Target target, byte[] body,
                       Map<String, String> headers) throws IOException {
        StringBuilder head = new StringBuilder(256);
        head.append("POST ").append(target.requestTarget()).append(" HTTP/1.1\r\n");
        head.append("Host: ").append(target.hostHeader()).append("\r\n");
        head.append("User-Agent: FormaCMS-Webhook/1.0\r\n");
        head.append("Content-Type: application/json\r\n");
        head.append("Content-Length: ").append(body.length).append("\r\n");
        head.append("Connection: close\r\n");
        headers.forEach((name, value) ->
                head.append(name).append(": ").append(value).append("\r\n"));
        head.append("\r\n");
        output.write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
        output.write(body);
        output.flush();
    }

    /** Reads the status line and discards headers and a bounded body. */
    private int readStatus(InputStream input) throws IOException {
        BufferedInputStream in = new BufferedInputStream(input);
        String statusLine = readLine(in, 8192);
        if (statusLine == null) {
            return -1;
        }
        int status = parseStatus(statusLine);
        int headerBytes = 0;
        while (true) {
            String line = readLine(in, 8192);
            if (line == null || line.isEmpty()) {
                break;
            }
            headerBytes += line.length();
            if (headerBytes > MAX_HEADER_BYTES) {
                break;
            }
        }
        byte[] buffer = new byte[4096];
        int total = 0;
        while (total < MAX_RESPONSE_BYTES) {
            int read = in.read(buffer, 0, Math.min(buffer.length, MAX_RESPONSE_BYTES - total));
            if (read < 0) {
                break;
            }
            total += read;
        }
        return status;
    }

    private static int parseStatus(String statusLine) {
        String[] parts = statusLine.split(" ", 3);
        if (parts.length < 2 || !parts[0].startsWith("HTTP/")) {
            return -1;
        }
        try {
            return Integer.parseInt(parts[1]);
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    private static String readLine(InputStream input, int max) throws IOException {
        StringBuilder line = new StringBuilder();
        int value;
        while ((value = input.read()) != -1) {
            if (value == '\n') {
                break;
            }
            if (value != '\r') {
                line.append((char) value);
            }
            if (line.length() >= max) {
                return line.toString();
            }
        }
        if (value == -1 && line.isEmpty()) {
            return null;
        }
        return line.toString();
    }

    /** Only the exception type is stored; messages can contain environment details. */
    private static String sanitize(Exception ex) {
        String name = ex.getClass().getSimpleName();
        return name == null || name.isBlank() ? "Delivery failed" : name;
    }

    private static SSLContext defaultContext() {
        try {
            return SSLContext.getDefault();
        } catch (Exception ex) {
            throw new IllegalStateException("The default TLS context is unavailable.", ex);
        }
    }

    /** Test-only: accepts the local mock server's self-signed certificate. */
    private static SSLContext trustAllContext() {
        try {
            TrustManager[] managers = {new X509TrustManager() {
                @Override
                public void checkClientTrusted(X509Certificate[] chain, String authType) {
                }

                @Override
                public void checkServerTrusted(X509Certificate[] chain, String authType) {
                }

                @Override
                public X509Certificate[] getAcceptedIssuers() {
                    return new X509Certificate[0];
                }
            }};
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, managers, new SecureRandom());
            return context;
        } catch (Exception ex) {
            throw new IllegalStateException("Could not build the test TLS context.", ex);
        }
    }

    public record Result(int statusCode, boolean succeeded, long durationMs, String error) {
    }
}
