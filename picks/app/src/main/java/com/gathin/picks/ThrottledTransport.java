package com.gathin.picks;

import java.io.*;
import java.util.Map;
import java.util.concurrent.Semaphore;

/** Caps how many requests are on the wire at once, so many rows loading together stay within API rate limits. */
public final class ThrottledTransport implements Transport {
    private final Transport delegate;
    private final Semaphore permits;

    public ThrottledTransport(Transport delegate, int maxConcurrent) {
        this.delegate = delegate;
        this.permits = new Semaphore(maxConcurrent, true);
    }

    @Override public byte[] request(String method, String url, Map<String, String> headers, String body) throws IOException {
        try { permits.acquire(); }
        catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Request cancelled");
        }
        try { return delegate.request(method, url, headers, body); }
        finally { permits.release(); }
    }
}
