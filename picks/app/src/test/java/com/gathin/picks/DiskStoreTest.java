package com.gathin.picks;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
import java.time.*;
import java.util.concurrent.*;

public class DiskStoreTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();
    private Clock clock(long millis) { return Clock.fixed(Instant.ofEpochMilli(millis), ZoneOffset.UTC); }
    @Test public void responseSurvivesRestartAndExpiresAtSixHours() throws Exception {
        DiskStore cache = new DiskStore(folder.getRoot(), clock(1000));
        cache.put("trending", "response");
        assertEquals("response", new DiskStore(folder.getRoot(), clock(1001)).get("trending", DiskStore.SIX_HOURS));
        assertNotNull(new DiskStore(folder.getRoot(), clock(1000 + DiskStore.SIX_HOURS - 1)).get("trending", DiskStore.SIX_HOURS));
        assertNull(new DiskStore(folder.getRoot(), clock(1000 + DiskStore.SIX_HOURS)).get("trending", DiskStore.SIX_HOURS));
    }
    @Test public void availabilityAndRatingsExpireAtFourteenDays() throws Exception {
        new DiskStore(folder.getRoot(), clock(0)).put("show", "available");
        assertNotNull(new DiskStore(folder.getRoot(), clock(DiskStore.FOURTEEN_DAYS - 1)).get("show", DiskStore.FOURTEEN_DAYS));
        assertNull(new DiskStore(folder.getRoot(), clock(DiskStore.FOURTEEN_DAYS)).get("show", DiskStore.FOURTEEN_DAYS));
    }
    @Test public void missingCorruptOrFutureCacheIsNotFresh() throws Exception {
        DiskStore cache = new DiskStore(folder.getRoot(), clock(1000));
        assertNull(cache.get("missing", DiskStore.SIX_HOURS));
        cache.put("future", "future");
        assertNull(new DiskStore(folder.getRoot(), clock(999)).get("future", DiskStore.SIX_HOURS));
    }
    @Test public void dailyLimitPersistsAndResetsOnlyNextCalendarDay() throws Exception {
        DiskStore cache = new DiskStore(folder.getRoot(), clock(23 * 3600000L));
        for (int i = 0; i < 30; i++) assertTrue(cache.takeLookup());
        assertFalse(cache.takeLookup());
        assertFalse(new DiskStore(folder.getRoot(), clock(23 * 3600000L + 1)).takeLookup());
        assertTrue(new DiskStore(folder.getRoot(), clock(24 * 3600000L)).takeLookup());
        assertFalse(new DiskStore(folder.getRoot(), clock(22 * 3600000L)).takeLookup());
    }
    @Test public void concurrentRowsCannotExceedThirty() throws Exception {
        DiskStore cache = new DiskStore(folder.getRoot(), clock(0));
        ExecutorService workers = Executors.newFixedThreadPool(3);
        try {
            java.util.List<Future<Boolean>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < 90; i++) futures.add(workers.submit(cache::takeLookup));
            int allowed = 0;
            for (Future<Boolean> f : futures) if (f.get()) allowed++;
            assertEquals(30, allowed);
        } finally { workers.shutdownNow(); }
    }
    @Test public void concurrentActivityStoresShareOnePersistedBudget() throws Exception {
        ExecutorService workers = Executors.newFixedThreadPool(6);
        try {
            java.util.List<Future<Boolean>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < 90; i++) {
                DiskStore separateActivityStore = new DiskStore(folder.getRoot(), clock(0));
                futures.add(workers.submit(separateActivityStore::takeLookup));
            }
            int allowed = 0;
            for (Future<Boolean> f : futures) if (f.get()) allowed++;
            assertEquals(30, allowed);
        } finally { workers.shutdownNow(); }
    }
    @Test public void corruptLedgerCannotResetBudget() throws Exception {
        java.nio.file.Files.write(new java.io.File(folder.getRoot(), "availability-quota.properties").toPath(),
            "not-a-valid-ledger".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertFalse(new DiskStore(folder.getRoot(), clock(0)).takeLookup());
    }
}
