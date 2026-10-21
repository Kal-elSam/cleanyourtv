package com.gathin.picks;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.*;

public final class HttpTransport implements Transport, AutoCloseable {
    private final ScheduledThreadPoolExecutor deadlines = new ScheduledThreadPoolExecutor(2);

    public HttpTransport() { deadlines.setRemoveOnCancelPolicy(true); }

    @Override public byte[] request(String method, String url, Map<String, String> headers, String body) throws IOException {
        URL endpoint = new URL(url);
        if (!"https".equalsIgnoreCase(endpoint.getProtocol())) throw new IOException("HTTPS required");
        HttpURLConnection connection = (HttpURLConnection) endpoint.openConnection();
        connection.setConnectTimeout(4000);
        connection.setReadTimeout(4000);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestMethod(method);
        connection.setRequestProperty("Accept", "application/json");
        for (Map.Entry<String, String> header : headers.entrySet()) connection.setRequestProperty(header.getKey(), header.getValue());
        // Total wall-clock guard, in addition to per-connect/read timeouts. No automatic retries.
        ScheduledFuture<?> deadline = deadlines.schedule(connection::disconnect, 9500, TimeUnit.MILLISECONDS);
        long started = System.nanoTime();
        try {
            if (body != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                byte[] payload = body.getBytes(StandardCharsets.UTF_8);
                connection.setFixedLengthStreamingMode(payload.length);
                try (OutputStream out = connection.getOutputStream()) { out.write(payload); }
            }
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) throw new IOException("Source returned HTTP " + status);
            try (InputStream in = connection.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int length;
                while ((length = in.read(buffer)) != -1) {
                    if (Thread.currentThread().isInterrupted() || System.nanoTime() - started >= TimeUnit.MILLISECONDS.toNanos(9500)) {
                        throw new IOException("Source timed out");
                    }
                    if (out.size() + length > 4 * 1024 * 1024) throw new IOException("Source response too large");
                    out.write(buffer, 0, length);
                }
                return out.toByteArray();
            }
        } finally {
            deadline.cancel(false);
            connection.disconnect();
        }
    }

    @Override public void close() { deadlines.shutdownNow(); }
}
