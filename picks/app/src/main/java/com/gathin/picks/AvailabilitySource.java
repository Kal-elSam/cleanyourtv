package com.gathin.picks;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;
import com.gathin.picks.Models.*;

public final class AvailabilitySource implements Sources.Availability {
    private final Transport transport;
    private final DiskStore store;
    private final String key;
    private final Map<String, Object> locks = new ConcurrentHashMap<>();

    public AvailabilitySource(Transport transport, DiskStore store, String key) {
        this.transport = transport;
        this.store = store;
        this.key = key;
    }

    @Override public List<Option> lookup(Title title) throws Exception {
        synchronized (locks.computeIfAbsent(title.key(), ignored -> new Object())) {
            String cacheKey = "availability:" + title.key();
            String cached = store.get(cacheKey, DiskStore.FOURTEEN_DAYS);
            if (cached != null) {
                try { return Parsers.availability(cached); }
                catch (org.json.JSONException ignored) { /* Refetch invalid cache using the daily budget. */ }
            }
            if (key.isEmpty() || !store.takeLookup()) return null;
            byte[] bytes = transport.request("GET", "https://api.movieofthenight.com/v4/shows/" + title.key(),
                Collections.singletonMap("X-API-Key", key), null);
            String json = new String(bytes, StandardCharsets.UTF_8);
            List<Option> result = Parsers.availability(json);
            try { store.put(cacheKey, json); }
            catch (java.io.IOException ignored) { /* Budget was already persisted before the request. */ }
            return result;
        }
    }
}
