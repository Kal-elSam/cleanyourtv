package com.gathin.picks;

import java.util.*;
import java.util.concurrent.*;
import com.gathin.picks.Models.*;

/** Combines independent feeds without depending on Android or BuildConfig. */
public final class Repository implements AutoCloseable {
    public interface Progress { void update(List<Card> cards); }
    public static final class Row {
        public final List<Card> cards;
        public final String message;
        public final boolean failed;
        Row(List<Card> cards, String message, boolean failed) {
            this.cards = Collections.unmodifiableList(new ArrayList<>(cards));
            this.message = message;
            this.failed = failed;
        }
    }
    private final Sources.Tmdb tmdb;
    private final Sources.Availability availability;
    private final Sources.Ratings ratings;
    private final List<Sources.AnimeFeed> animeFeeds;
    private final ExecutorService animeWorkers = Executors.newFixedThreadPool(3);

    public Repository(Sources.Tmdb tmdb, Sources.Availability availability, Sources.Ratings ratings,
                      List<Sources.AnimeFeed> animeFeeds) {
        this.tmdb = tmdb;
        this.availability = availability;
        this.ratings = ratings;
        this.animeFeeds = new ArrayList<>(animeFeeds);
    }

    private static final class Candidates {
        final List<Title> titles;
        final boolean fallback;
        Candidates(List<Title> titles, boolean fallback) { this.titles = titles; this.fallback = fallback; }
    }

    private Candidates anime() throws Exception {
        List<Callable<List<Anime>>> tasks = new ArrayList<>();
        for (Sources.AnimeFeed feed : animeFeeds) tasks.add(feed::fetch);
        List<Anime> entries = new ArrayList<>();
        // Independent calls start together; 403, timeout and malformed data only remove one feed.
        List<Future<List<Anime>>> results = animeWorkers.invokeAll(tasks, 10, TimeUnit.SECONDS);
        for (Future<List<Anime>> result : results) {
            try { entries.addAll(result.get()); }
            catch (ExecutionException | CancellationException ignored) { }
        }
        if (entries.isEmpty()) return new Candidates(tmdb.animeFallback(), true);
        List<Title> titles = new ArrayList<>();
        for (Anime entry : Rules.merge(entries)) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            try {
                Title title = tmdb.match(entry);
                if (title != null) titles.add(title);
            } catch (Exception ignored) { /* A failed search does not discard other anime. */ }
        }
        return titles.isEmpty() ? new Candidates(tmdb.animeFallback(), true) : new Candidates(titles, false);
    }

    public Map<Integer, String> genres() { return tmdb.genres(); }

    public Row load(int index, Progress progress) {
        List<Card> cards = new ArrayList<>();
        try {
            Candidates candidates;
            switch (index) {
                case 0: candidates = new Candidates(tmdb.trending(), false); break;
                case 1: candidates = new Candidates(tmdb.popular(), false); break;
                case 2: candidates = anime(); break;
                case 3: candidates = new Candidates(tmdb.asianSeries(), false); break;
                default: throw new IllegalArgumentException("Unknown row");
            }
            Set<String> seen = new HashSet<>();
            fillCards(candidates.titles, cards, seen, progress);
            if (index == 2 && cards.isEmpty() && !candidates.fallback) {
                // A merged match may exist on TMDB but be unavailable in every household service.
                fillCards(tmdb.animeFallback(), cards, seen, progress);
            }
            return new Row(cards, cards.isEmpty() ? "No hay títulos disponibles en tus servicios por ahora." : "", false);
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            return new Row(cards, "Carga cancelada.", true);
        } catch (Exception failed) {
            return new Row(cards, "No se pudo cargar esta fila. Vuelve a intentarlo más tarde.", true);
        }
    }

    private void fillCards(List<Title> candidates, List<Card> cards, Set<String> seen, Progress progress) throws InterruptedException {
        for (Title title : candidates) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            if (!seen.add(title.key())) continue;
            List<Option> options = null;
            try { options = availability.lookup(title); }
            catch (Exception ignored) { /* Unknown availability must use the conservative MX fallback. */ }
            if (options == null) {
                try { options = tmdb.homeOptions(title); }
                catch (Exception ignored) { continue; }
            }
            Choice choice = Rules.choose(options);
            if (choice == null) continue;
            cards.add(new Card(title, choice, title.score, options));
            progress.update(new ArrayList<>(cards));
            try {
                String extra = ratings.lookup(title);
                if (!extra.isEmpty()) {
                    String line = extra + (title.score.isEmpty() ? "" : " · " + title.score);
                    cards.set(cards.size() - 1, new Card(title, choice, line, options));
                    progress.update(new ArrayList<>(cards));
                }
            } catch (Exception ignored) { /* Ratings are optional; title stays visible. */ }
        }
    }

    @Override public void close() { animeWorkers.shutdownNow(); }
}
