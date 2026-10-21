package com.gathin.picks;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

public class ThrottledTransportTest {
    @Test public void neverRunsMoreRequestsAtOnceThanThePermits() throws Exception {
        AtomicInteger running = new AtomicInteger(), peak = new AtomicInteger();
        Transport slow = (method, url, headers, body) -> {
            int now = running.incrementAndGet();
            peak.accumulateAndGet(now, Math::max);
            try { Thread.sleep(20); } catch (InterruptedException e) { throw new java.io.IOException(e); }
            running.decrementAndGet();
            return new byte[0];
        };
        Transport throttled = new ThrottledTransport(slow, 3);
        ExecutorService pool = Executors.newFixedThreadPool(16);
        List<Future<byte[]>> results = new ArrayList<>();
        for (int i = 0; i < 40; i++) results.add(pool.submit(() -> throttled.request("GET", "https://x", Collections.emptyMap(), null)));
        for (Future<byte[]> result : results) result.get(10, TimeUnit.SECONDS);
        pool.shutdownNow();
        assertTrue("peak " + peak.get(), peak.get() <= 3);
        assertTrue(peak.get() >= 2);
    }
    @Test public void permitIsReleasedWhenTheRequestFails() throws Exception {
        Transport failing = (method, url, headers, body) -> { throw new java.io.IOException("Offline"); };
        Transport throttled = new ThrottledTransport(failing, 1);
        for (int i = 0; i < 3; i++) {
            try { throttled.request("GET", "https://x", Collections.emptyMap(), null); fail("Expected failure"); }
            catch (java.io.IOException expected) { }
        }
    }
}
