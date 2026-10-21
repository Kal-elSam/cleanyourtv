package com.gathin.picks;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Bounded image loading with URL-bound recycled views and private memory/disk caches. */
public final class BitmapLoader implements AutoCloseable {
    private static final long DISK_LIMIT = 24L * 1024 * 1024;
    private static final class Entry {
        final Bitmap bitmap;
        final long written;
        Entry(Bitmap bitmap, long written) { this.bitmap = bitmap; this.written = written; }
    }
    private final LruCache<String, Entry> memory = new LruCache<String, Entry>(8 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Entry entry) { return entry.bitmap.getByteCount(); }
    };
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(2, 2, 0, TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(80), new ThreadPoolExecutor.DiscardOldestPolicy());
    private final Handler main = new Handler(Looper.getMainLooper());
    private final File directory;
    private final Transport transport;
    private volatile boolean closed;

    public BitmapLoader(File directory, Transport transport) { this.directory = directory; this.transport = transport; }

    public void load(String url, ImageView view) {
        view.setTag(url);
        view.setImageDrawable(null);
        if (url.isEmpty() || closed) return;
        Entry cached = memory.get(url);
        if (cached != null && System.currentTimeMillis() - cached.written < DiskStore.SIX_HOURS) {
            view.setImageBitmap(cached.bitmap);
            return;
        }
        workers.execute(() -> {
            try {
                if (!directory.isDirectory() && !directory.mkdirs()) return;
                File file = new File(directory, DiskStore.hash(url));
                long written = file.lastModified();
                byte[] bytes;
                boolean fromDisk = file.isFile() && file.length() <= 4 * 1024 * 1024
                    && written <= System.currentTimeMillis() && System.currentTimeMillis() - written < DiskStore.SIX_HOURS;
                if (fromDisk) bytes = Files.readAllBytes(file.toPath());
                else {
                    bytes = transport.request("GET", url, Collections.emptyMap(), null);
                    written = System.currentTimeMillis();
                }
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) { file.delete(); return; }
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inSampleSize = 1;
                while (bounds.outWidth / options.inSampleSize > 684 || bounds.outHeight / options.inSampleSize > 1024) options.inSampleSize *= 2;
                Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
                if (bitmap == null || closed) return;
                if (!fromDisk) {
                    File temp = File.createTempFile("poster-", ".tmp", directory);
                    try {
                        Files.write(temp.toPath(), bytes);
                        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
                        trim();
                    } catch (IOException ignored) { /* Still display the downloaded poster. */ }
                    finally { temp.delete(); }
                }
                memory.put(url, new Entry(bitmap, written));
                main.post(() -> {
                    if (!closed && url.equals(view.getTag())) view.setImageBitmap(bitmap);
                });
            } catch (Exception ignored) { /* The title remains usable without artwork. */ }
        });
    }

    private synchronized void trim() {
        File[] files = directory.listFiles((dir, name) -> !name.endsWith(".tmp"));
        if (files == null) return;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        long total = 0;
        for (File file : files) total += file.length();
        for (File file : files) {
            if (total <= DISK_LIMIT) break;
            long length = file.length();
            if (file.delete()) total -= length;
        }
    }

    @Override public void close() {
        closed = true;
        workers.shutdownNow();
        main.removeCallbacksAndMessages(null);
        memory.evictAll();
    }
}
