package com.gathin.picks;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.*;
import java.util.Properties;

public final class DiskStore {
    public static final long SIX_HOURS = 6L * 60 * 60 * 1000;
    public static final long SEVEN_DAYS = 7L * 24 * 60 * 60 * 1000;
    public static final long FOURTEEN_DAYS = 14L * 24 * 60 * 60 * 1000;
    private final File root;
    private final Clock clock;
    private static final java.util.concurrent.ConcurrentHashMap<File, Object> QUOTA_LOCKS = new java.util.concurrent.ConcurrentHashMap<>();
    private final Object quotaLock;

    public DiskStore(File root, Clock clock) {
        this.root = root;
        this.clock = clock;
        File identity;
        try { identity = root.getCanonicalFile(); }
        catch (IOException ignored) { identity = root.getAbsoluteFile(); }
        quotaLock = QUOTA_LOCKS.computeIfAbsent(identity, ignored -> new Object());
    }

    public static String hash(String value) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder();
            for (byte b : bytes) out.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
            return out.toString();
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private File file(String key) { return new File(root, hash(key) + ".cache"); }

    public synchronized String get(String key, long ttl) {
        File file = file(key);
        if (!file.isFile() || file.length() > 5 * 1024 * 1024) return null;
        try (BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            long written = Long.parseLong(in.readLine());
            long age = clock.millis() - written;
            if (age < 0 || age >= ttl) return null;
            StringBuilder result = new StringBuilder();
            char[] buffer = new char[4096];
            int count;
            while ((count = in.read(buffer)) != -1) result.append(buffer, 0, count);
            return result.toString();
        } catch (IOException | RuntimeException ignored) { return null; }
    }

    public synchronized void put(String key, String value) throws IOException {
        atomicWrite(file(key), clock.millis() + "\n" + value);
    }

    public long now() { return clock.millis(); }

    public synchronized long expiresAt(String key, long ttl) {
        try (BufferedReader in = new BufferedReader(new FileReader(file(key)))) {
            return Long.parseLong(in.readLine()) + ttl;
        } catch (IOException | RuntimeException ignored) { return 0; }
    }

    private void atomicWrite(File target, String value) throws IOException {
        if (!root.isDirectory() && !root.mkdirs()) throw new IOException("Cache directory unavailable");
        File temp = File.createTempFile("pending-", ".tmp", root);
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(value.getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally { temp.delete(); }
    }

    // Reserve before sending, including failed requests. One shared store is used by all rows.
    // This file lives in filesDir, not the OS-evictable response cache directory.
    public boolean takeLookup() throws IOException {
        synchronized (quotaLock) {
            return reserveLookup();
        }
    }

    private boolean reserveLookup() throws IOException {
        File file = new File(root, "availability-quota.properties");
        LocalDate today = LocalDate.now(clock);
        int count = 0;
        if (file.exists()) {
            Properties state = new Properties();
            try (InputStream in = new FileInputStream(file)) { state.load(in); }
            try {
                LocalDate saved = LocalDate.parse(state.getProperty("day", ""));
                count = Integer.parseInt(state.getProperty("count", ""));
                if (count < 0 || count > 30 || saved.isAfter(today)) return false;
                if (saved.isBefore(today)) count = 0;
            } catch (RuntimeException invalidState) { return false; }
        }
        if (count >= 30) return false;
        atomicWrite(file, "day=" + today + "\ncount=" + (count + 1) + "\n");
        return true;
    }
}
