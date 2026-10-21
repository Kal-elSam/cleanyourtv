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
import java.util.function.Consumer;

/**
 * Bounded image loading: downsampled RGB_565 bitmaps in a size-capped memory cache, raw bytes in a private disk
 * cache, URL-bound recycled views, all decoding on two background threads.
 */
public final class BitmapLoader implements AutoCloseable {
    private static final long DISK_LIMIT = 96L * 1024 * 1024;
    private final LruCache<String, Bitmap> memory = new LruCache<String, Bitmap>(
            (int) Math.min(40L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 6)) {
        @Override protected int sizeOf(String key, Bitmap bitmap) { return bitmap.getByteCount(); }
    };
    // Decoding never competes with the UI thread for CPU: background priority, and the hero has a lane of its own
    // so a flood of card art cannot delay (or be delayed by) the backdrop.
    private static final ThreadFactory BACKGROUND = task -> new Thread(() -> {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
        task.run();
    }, "images");
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(3, 3, 0, TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(120), BACKGROUND, new ThreadPoolExecutor.DiscardOldestPolicy());
    private final ThreadPoolExecutor wide = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
        new LinkedBlockingQueue<>(), BACKGROUND);
    private final Map<ImageView, Future<?>> pending = new WeakHashMap<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final File directory;
    private final Transport transport;
    private volatile boolean closed;

    public BitmapLoader(File directory, Transport transport) { this.directory = directory; this.transport = transport; }

    private static String key(String url, int maxWidth) { return url + "@" + maxWidth; }

    /** Loads into a view, fading the picture in when it had to be fetched or decoded. */
    public void load(String url, ImageView view, int maxWidth, int maxHeight) {
        view.animate().cancel();
        view.setTag(url);
        view.setImageDrawable(null);
        view.setAlpha(1f);
        if (url.isEmpty() || closed) return;
        Bitmap cached = memory.get(key(url, maxWidth));
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        cancel(view);
        pending.put(view, fetch(workers, url, maxWidth, maxHeight, bitmap -> {
            if (!url.equals(view.getTag())) return;
            view.setAlpha(0f);
            view.setImageBitmap(bitmap);
            view.animate().alpha(1f).setDuration(160).start();
        }));
    }

    /** Drops a queued or running load for a view that was recycled; its result would be thrown away anyway. */
    public void cancel(ImageView view) {
        Future<?> task = pending.remove(view);
        if (task != null) task.cancel(true);
    }

    /** Delivers the bitmap on the main thread, immediately when it is already in memory. */
    public Future<?> load(String url, int maxWidth, int maxHeight, Consumer<Bitmap> done) {
        if (url.isEmpty() || closed) return null;
        Bitmap cached = memory.get(key(url, maxWidth));
        if (cached != null) { done.accept(cached); return null; }
        return fetch(wide, url, maxWidth, maxHeight, done);
    }

    private Future<?> fetch(ExecutorService lane, String url, int maxWidth, int maxHeight, Consumer<Bitmap> done) {
        return lane.submit(() -> {
            try {
                if (!directory.isDirectory() && !directory.mkdirs()) return;
                File file = new File(directory, DiskStore.hash(url));
                long written = file.lastModified();
                byte[] bytes;
                boolean fromDisk = file.isFile() && file.length() <= 4 * 1024 * 1024
                    && written <= System.currentTimeMillis() && System.currentTimeMillis() - written < DiskStore.SEVEN_DAYS;
                if (fromDisk) bytes = Files.readAllBytes(file.toPath());
                else bytes = transport.request("GET", url, Collections.emptyMap(), null);
                Bitmap bitmap = decode(bytes, maxWidth, maxHeight);
                if (bitmap == null) { file.delete(); return; }
                if (closed) return;
                if (!fromDisk) {
                    File temp = File.createTempFile("image-", ".tmp", directory);
                    try {
                        Files.write(temp.toPath(), bytes);
                        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
                        trim();
                    } catch (IOException ignored) { /* Still display the downloaded picture. */ }
                    finally { temp.delete(); }
                }
                memory.put(key(url, maxWidth), bitmap);
                main.post(() -> { if (!closed) done.accept(bitmap); });
            } catch (Exception ignored) { /* The title remains usable without artwork. */ }
        });
    }

    /** Power-of-two downsampling while the result stays at least the wanted size, then an exact scale if still wide. */
    static Bitmap decode(byte[] bytes, int maxWidth, int maxHeight) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inPreferredConfig = Bitmap.Config.RGB_565;
        options.inSampleSize = 1;
        while (bounds.outWidth / (options.inSampleSize * 2) >= maxWidth && bounds.outHeight / (options.inSampleSize * 2) >= maxHeight) {
            options.inSampleSize *= 2;
        }
        Bitmap decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        if (decoded == null || decoded.getWidth() <= maxWidth * 5 / 4) return decoded;
        int height = Math.max(1, Math.round(decoded.getHeight() * (maxWidth / (float) decoded.getWidth())));
        Bitmap scaled = Bitmap.createScaledBitmap(decoded, maxWidth, height, true);
        if (scaled != decoded) decoded.recycle();
        return scaled;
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
        wide.shutdownNow();
        main.removeCallbacksAndMessages(null);
        memory.evictAll();
    }
}
