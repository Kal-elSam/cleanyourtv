package com.gathin.picks;

import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.IntSupplier;
import com.gathin.picks.Models.*;

/** Combines independent feeds without depending on Android or BuildConfig. */
public final class Repository implements AutoCloseable {
    /** At most this many TMDB availability lookups run at once. */
    static final int LOOKUP_THREADS = 8;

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
    private final IntSupplier currentYear;
    private final ExecutorService animeWorkers = Executors.newFixedThreadPool(3);
    private final ExecutorService lookups = Executors.newFixedThreadPool(LOOKUP_THREADS);
    // One lookup per title for the whole session, shared by every row that shows it.
    private final Map<String, Future<List<Option>>> offers = new ConcurrentHashMap<>();

    public Repository(Sources.Tmdb tmdb, Sources.Availability availability, Sources.Ratings ratings,
                      List<Sources.AnimeFeed> animeFeeds) {
        this(tmdb, availability, ratings, animeFeeds, () -> LocalDate.now().getYear());
    }

    public Repository(Sources.Tmdb tmdb, Sources.Availability availability, Sources.Ratings ratings,
                      List<Sources.AnimeFeed> animeFeeds, IntSupplier currentYear) {
        this.tmdb = tmdb;
        this.availability = availability;
        this.ratings = ratings;
        this.animeFeeds = new ArrayList<>(animeFeeds);
        this.currentYear = currentYear;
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

    public Map<String, String> logos() { return tmdb.logos(); }

    private List<Title> discover(RowSpec spec) throws Exception {
        List<List<Title>> lists = new ArrayList<>();
        Exception failure = new java.io.IOException("Fila sin consultas");
        for (Discover discover : spec.discovers) {
            try { lists.add(tmdb.discover(discover)); }
            catch (InterruptedException cancelled) { throw cancelled; }
            catch (Exception e) { failure = e; }
        }
        if (lists.isEmpty()) throw failure;
        return Tabs.merge(lists, currentYear.getAsInt());
    }

    public Row load(RowSpec spec, Progress progress) {
        List<Card> cards = new ArrayList<>();
        try {
            Candidates candidates;
            switch (spec.kind) {
                case RowSpec.TRENDING: candidates = new Candidates(tmdb.trending(), false); break;
                case RowSpec.ANIME: candidates = anime(); break;
                default: candidates = new Candidates(discover(spec), false);
            }
            Set<String> seen = new HashSet<>();
            fillCards(spec, candidates.titles, cards, seen, progress);
            if (spec.kind == RowSpec.ANIME && cards.isEmpty() && !candidates.fallback) {
                // A merged match may exist on TMDB but be unavailable in every household service.
                fillCards(spec, tmdb.animeFallback(), cards, seen, progress);
            }
            return new Row(cards, cards.isEmpty() ? "No hay títulos disponibles en tus servicios por ahora." : "", false);
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            return new Row(cards, "Carga cancelada.", true);
        } catch (Exception failed) {
            return new Row(cards, "No se pudo cargar esta fila. Vuelve a intentarlo más tarde.", true);
        }
    }

    private Future<List<Option>> offersOf(Title title) {
        return offers.computeIfAbsent(title.key(), key -> lookups.submit(() -> tmdb.watchOptions(title)));
    }

    private void fillCards(RowSpec spec, List<Title> candidates, List<Card> cards, Set<String> seen, Progress progress)
            throws InterruptedException {
        List<Title> fresh = new ArrayList<>();
        for (Title title : candidates) if (seen.add(title.key())) fresh.add(title);
        if (!spec.service.isEmpty()) {
            // A per-service discover only returns titles streaming on that service in Mexico: nothing to look up.
            for (Title title : fresh) {
                Option option = new Option("mx", spec.service, "");
                cards.add(new Card(title, new Choice(option), title.score, Collections.singletonList(option)));
            }
            if (!cards.isEmpty()) progress.update(new ArrayList<>(cards));
            return;
        }
        // Start every lookup first, then collect in source order so cards appear in a stable order.
        List<Future<List<Option>>> pending = new ArrayList<>();
        for (Title title : fresh) pending.add(offersOf(title));
        for (int i = 0; i < fresh.size(); i++) {
            Title title = fresh.get(i);
            List<Option> options;
            try { options = pending.get(i).get(); }
            catch (ExecutionException failed) {
                // Unknown availability hides the title; the next load asks again.
                offers.remove(title.key(), pending.get(i));
                continue;
            }
            Choice choice = Rules.choose(options);
            if (choice == null) continue;
            cards.add(new Card(title, choice, title.score, options));
            progress.update(new ArrayList<>(cards));
        }
    }

    /** Streaming Availability deep links for a title the user picked; null when none could be fetched. */
    public List<Option> links(Title title) {
        try { return availability.lookup(title); }
        catch (Exception unavailable) { return null; }
    }

    /** OMDb ratings line for a title on screen; "" when unavailable. */
    public String ratings(Title title) {
        try { return ratings.lookup(title); }
        catch (Exception unavailable) { return ""; }
    }

    @Override public void close() {
        animeWorkers.shutdownNow();
        lookups.shutdownNow();
    }
}
