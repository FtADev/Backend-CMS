package com.cms.support;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A real local HTTPS server for webhook tests. A self-signed certificate is generated once
 * per JVM with {@code keytool}; the test profile trusts it only through the documented
 * test-only TLS switch. No outbound internet request is ever made.
 */
public final class HttpsMockServer implements AutoCloseable {

    private static final AtomicInteger PORT = new AtomicInteger();
    private static volatile SSLContext context;

    private final SSLServerSocket serverSocket;
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final BlockingQueue<Integer> responses = new LinkedBlockingQueue<>();
    private final List<Request> requests = java.util.Collections.synchronizedList(new ArrayList<>());
    private volatile boolean running = true;

    private HttpsMockServer() throws Exception {
        this.serverSocket = (SSLServerSocket) sslContext()
                .getServerSocketFactory()
                .createServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        this.serverSocket.setSoTimeout(500);
        pool.submit(this::acceptLoop);
    }

    public static HttpsMockServer start() {
        try {
            return new HttpsMockServer();
        } catch (Exception ex) {
            throw new IllegalStateException("Could not start the mock HTTPS server.", ex);
        }
    }

    public String url(String path) {
        return "https://127.0.0.1:" + serverSocket.getLocalPort() + path;
    }

    /** Queues the next response status; the default is 200. */
    public void enqueue(int status) {
        responses.add(status);
    }

    public List<Request> requests() {
        synchronized (requests) {
            return List.copyOf(requests);
        }
    }

    public Request lastRequest() {
        synchronized (requests) {
            return requests.isEmpty() ? null : requests.get(requests.size() - 1);
        }
    }

    public void clear() {
        synchronized (requests) {
            requests.clear();
        }
        responses.clear();
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket socket = serverSocket.accept();
                pool.submit(() -> handle(socket));
            } catch (java.net.SocketTimeoutException ignored) {
                // Poll for shutdown.
            } catch (IOException ex) {
                if (running) {
                    // Keep accepting after a single failed handshake.
                }
            }
        }
    }

    private void handle(Socket socket) {
        try (Socket open = socket) {
            open.setSoTimeout(5_000);
            InputStream input = new BufferedInputStream(open.getInputStream());
            String requestLine = readLine(input);
            if (requestLine == null || requestLine.isEmpty()) {
                return;
            }
            String[] parts = requestLine.split(" ");
            Map<String, String> headers = new LinkedHashMap<>();
            String line;
            while ((line = readLine(input)) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    headers.put(line.substring(0, colon).trim().toLowerCase(Locale.ROOT),
                            line.substring(colon + 1).trim());
                }
            }
            int length = headers.containsKey("content-length")
                    ? Integer.parseInt(headers.get("content-length")) : 0;
            byte[] body = input.readNBytes(length);
            requests.add(new Request(parts[0], parts.length > 1 ? parts[1] : "/", headers, body));

            Integer queued = responses.poll();
            int status = queued == null ? 200 : queued;
            OutputStream output = open.getOutputStream();
            byte[] payload = "ok".getBytes(StandardCharsets.UTF_8);
            String response = "HTTP/1.1 " + status + " " + reason(status) + "\r\n"
                    + "Content-Type: text/plain\r\n"
                    + "Content-Length: " + payload.length + "\r\n"
                    + "Connection: close\r\n\r\n";
            output.write(response.getBytes(StandardCharsets.ISO_8859_1));
            output.write(payload);
            output.flush();
        } catch (IOException ignored) {
            // Connection-level failure; the test asserts on recorded requests.
        }
    }

    private static String readLine(InputStream input) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int value;
        while ((value = input.read()) != -1) {
            if (value == '\n') {
                break;
            }
            if (value != '\r') {
                line.write(value);
            }
        }
        if (value == -1 && line.size() == 0) {
            return null;
        }
        return line.toString(StandardCharsets.ISO_8859_1);
    }

    private static String reason(int status) {
        return switch (status) {
            case 200 -> "OK";
            case 201 -> "Created";
            case 302 -> "Found";
            case 400 -> "Bad Request";
            case 403 -> "Forbidden";
            case 500 -> "Internal Server Error";
            default -> "Status";
        };
    }

    private static SSLContext sslContext() throws Exception {
        if (context != null) {
            return context;
        }
        synchronized (HttpsMockServer.class) {
            if (context != null) {
                return context;
            }
            Path directory = Files.createTempDirectory("cms-webhook-tls");
            Path store = directory.resolve("server.p12");
            String keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
            ProcessBuilder builder = new ProcessBuilder(keytool,
                    "-genkeypair", "-alias", "mock", "-keyalg", "RSA", "-keysize", "2048",
                    "-validity", "2", "-storetype", "PKCS12", "-keystore", store.toString(),
                    "-storepass", "changeit", "-keypass", "changeit", "-dname", "CN=localhost",
                    "-ext", "SAN=dns:localhost,ip:127.0.0.1");
            builder.redirectErrorStream(true);
            Process process = builder.start();
            byte[] output = process.getInputStream().readAllBytes();
            int code = process.waitFor();
            if (code != 0) {
                throw new IllegalStateException("keytool failed: "
                        + new String(output, StandardCharsets.UTF_8));
            }
            KeyStore keyStore = KeyStore.getInstance("PKCS12");
            try (var stream = Files.newInputStream(store)) {
                keyStore.load(stream, "changeit".toCharArray());
            }
            KeyManagerFactory keyManagers =
                    KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            keyManagers.init(keyStore, "changeit".toCharArray());
            SSLContext created = SSLContext.getInstance("TLS");
            created.init(keyManagers.getKeyManagers(), null, null);
            context = created;
            return created;
        }
    }

    @Override
    public void close() {
        running = false;
        try {
            serverSocket.close();
        } catch (IOException ignored) {
            // Already closed.
        }
        pool.shutdownNow();
        try {
            pool.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    public record Request(String method, String path, Map<String, String> headers, byte[] body) {

        public String bodyText() {
            return new String(body, StandardCharsets.UTF_8);
        }

        public String header(String name) {
            return headers.get(name.toLowerCase(Locale.ROOT));
        }
    }
}
