package com.gathin.picks;

import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.JSONObject;

public final class JsonClient {
    private final Transport transport;
    private final DiskStore cache;
    private final java.util.concurrent.atomic.AtomicLong nextRefresh = new java.util.concurrent.atomic.AtomicLong(Long.MAX_VALUE);

    public JsonClient(Transport transport, DiskStore cache) {
        this.transport = transport;
        this.cache = cache;
    }

    public String get(String cacheKey, String url, Map<String, String> headers, long ttl) throws Exception {
        return request(cacheKey, "GET", url, headers, null, ttl);
    }

    public long nextRefreshAt() { return nextRefresh.get(); }
    public void resetRefreshWindow() { nextRefresh.set(Long.MAX_VALUE); }
    private void track(String key, long ttl) {
        long expiry = cache.expiresAt(key, ttl);
        if (expiry <= cache.now()) expiry = cache.now() + 60000;
        nextRefresh.accumulateAndGet(expiry, Math::min);
    }

    public String request(String cacheKey, String method, String url, Map<String, String> headers, String body, long ttl) throws Exception {
        String cached = cache.get(cacheKey, ttl);
        if (cached != null) {
            try { new JSONObject(cached); track(cacheKey, ttl); return cached; }
            catch (org.json.JSONException ignored) { /* Corrupt responses are refetched. */ }
        }
        String result = new String(transport.request(method, url, headers, body), StandardCharsets.UTF_8);
        new JSONObject(result);
        try { cache.put(cacheKey, result); }
        catch (java.io.IOException ignored) { /* A response-cache write must not discard valid network data. */ }
        track(cacheKey, ttl);
        return result;
    }
}
