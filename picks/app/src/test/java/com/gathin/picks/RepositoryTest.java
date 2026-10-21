package com.gathin.picks;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import com.gathin.picks.Models.*;

public class RepositoryTest {
    private static final int NOW = 2026;
    private static final Title TITLE = new Title(1, "tv", "Anime", "", "MAL 8.5", 1);
    private static Title title(int id, int year, double popularity) {
        return new Title(id, "tv", "T" + id, "", "TMDB 7.0", popularity, year, Collections.emptyList());
    }
    private static Sources.Availability noStreamingAvailability() {
        return title -> { throw new AssertionError("Streaming Availability must only run when a title is chosen"); };
    }
    private static Sources.Ratings noRatings() {
        return title -> { throw new AssertionError("Ratings are lazy and never part of a row load"); };
    }
    private static RowSpec spec(int kind, String service, Discover... discovers) {
        return new RowSpec("id", "Row", kind, service, Arrays.asList(discovers));
    }
    private static class FakeTmdb implements Sources.Tmdb {
        int fallbacks;
        final AtomicInteger lookups = new AtomicInteger(), running = new AtomicInteger(), peak = new AtomicInteger();
        boolean trendingFails;
        Map<String, List<Title>> byType = new HashMap<>();
        Set<String> failingTypes = new HashSet<>();
        public List<Title> trending() throws Exception {
            if (trendingFails) throw new java.io.IOException("Offline");
            return Collections.singletonList(TITLE);
        }
        public List<Title> discover(Discover discover) throws Exception {
            if (failingTypes.contains(discover.type)) throw new java.io.IOException("Offline");
            return byType.getOrDefault(discover.type, Collections.emptyList());
        }
        public List<Title> animeFallback() { fallbacks++; return Collections.singletonList(TITLE); }
        public Title match(Anime anime) { return TITLE; }
        public List<Option> watchOptions(Title title) throws Exception {
            lookups.incrementAndGet();
            int now = running.incrementAndGet();
            peak.accumulateAndGet(now, Math::max);
            try { Thread.sleep(5); } finally { running.decrementAndGet(); }
            return Collections.singletonList(new Option("mx", "prime", ""));
        }
        public String imdb(Title title) { return "tt1"; }
        public Map<Integer, String> genres() { return Collections.emptyMap(); }
        public Map<String, String> logos() { return Collections.emptyMap(); }
    }
    private static Repository repo(Sources.Tmdb tmdb, Sources.AnimeFeed... feeds) {
        return new Repository(tmdb, noStreamingAvailability(), noRatings(), Arrays.asList(feeds), () -> NOW);
    }

    @Test public void rowTitlesComeFromTmdbWatchProvidersAndNeverStreamingAvailability() throws Exception {
        FakeTmdb tmdb = new FakeTmdb();
        try (Repository repository = repo(tmdb)) {
            Repository.Row row = repository.load(spec(RowSpec.TRENDING, ""), cards -> {});
            assertEquals(1, row.cards.size());
            assertEquals("Disponible aquí", row.cards.get(0).choice.label());
            assertEquals("prime", row.cards.get(0).choice.option.service);
        }
    }
    @Test public void titleWithoutHouseholdProviderIsHidden() throws Exception {
        FakeTmdb tmdb = new FakeTmdb() {
            @Override public List<Option> watchOptions(Title title) { return Collections.emptyList(); }
        };
        try (Repository repository = repo(tmdb)) {
            assertTrue(repository.load(spec(RowSpec.TRENDING, ""), cards -> {}).cards.isEmpty());
        }
    }
    @Test public void failedProviderLookupHidesOnlyThatTitle() throws Exception {
        FakeTmdb tmdb = new FakeTmdb() {
            @Override public List<Title> trending() { return Arrays.asList(title(1, 2026, 1), title(2, 2026, 1)); }
            @Override public List<Option> watchOptions(Title title) throws Exception {
                if (title.id == 1) throw new java.io.IOException("Offline");
                return super.watchOptions(title);
            }
        };
        try (Repository repository = repo(tmdb)) {
            Repository.Row row = repository.load(spec(RowSpec.TRENDING, ""), cards -> {});
            assertEquals(1, row.cards.size());
            assertEquals(2, row.cards.get(0).title.id);
        }
    }
    @Test public void perServiceRowKnowsItsServiceInMexicoWithoutAnyLookup() throws Exception {
        FakeTmdb tmdb = new FakeTmdb();
        tmdb.byType.put("movie", Arrays.asList(title(1, 2026, 5), title(2, 2025, 4)));
        try (Repository repository = repo(tmdb)) {
            Repository.Row row = repository.load(spec(RowSpec.DISCOVER, "disney", new Discover("movie").service("disney")), cards -> {});
            assertEquals(2, row.cards.size());
            for (Card card : row.cards) {
                assertEquals("disney", card.choice.option.service);
                assertEquals("mx", card.choice.option.country);
            }
            assertEquals(0, tmdb.lookups.get());
        }
    }
    @Test public void discoverRowMergesTypesDropsRepeatsAndLeadsWithTheCurrentYear() throws Exception {
        FakeTmdb tmdb = new FakeTmdb();
        tmdb.byType.put("movie", Arrays.asList(title(1, 2024, 90), title(2, 2026, 10)));
        tmdb.byType.put("tv", Arrays.asList(title(3, 2026, 50), title(1, 2024, 90)));
        try (Repository repository = repo(tmdb)) {
            Repository.Row row = repository.load(spec(RowSpec.DISCOVER, "", new Discover("movie"), new Discover("tv")), cards -> {});
            List<Integer> ids = new ArrayList<>();
            for (Card card : row.cards) ids.add(card.title.id);
            assertEquals(Arrays.asList(3, 2, 1), ids);
        }
    }
    @Test public void oneFailingDiscoverKeepsTheOtherButAllFailingFailsTheRow() throws Exception {
        FakeTmdb tmdb = new FakeTmdb();
        tmdb.byType.put("tv", Collections.singletonList(title(3, 2026, 50)));
        tmdb.failingTypes.add("movie");
        try (Repository repository = repo(tmdb)) {
            RowSpec both = spec(RowSpec.DISCOVER, "", new Discover("movie"), new Discover("tv"));
            assertEquals(1, repository.load(both, cards -> {}).cards.size());
            tmdb.failingTypes.add("tv");
            Repository.Row failed = repository.load(both, cards -> {});
            assertTrue(failed.failed);
            assertFalse(failed.message.isEmpty());
        }
    }
    @Test public void rowFailureDoesNotStopOtherRows() throws Exception {
        FakeTmdb tmdb = new FakeTmdb();
        tmdb.trendingFails = true;
        tmdb.byType.put("tv", Collections.singletonList(title(3, 2026, 50)));
        try (Repository repository = repo(tmdb)) {
            assertTrue(repository.load(spec(RowSpec.TRENDING, ""), cards -> {}).failed);
            assertEquals(1, repository.load(spec(RowSpec.DISCOVER, "", new Discover("tv")), cards -> {}).cards.size());
        }
    }
    @Test public void progressReportsCardsInSourceOrderAsTheyResolve() throws Exception {
        FakeTmdb tmdb = new FakeTmdb();
        tmdb.byType.put("tv", Arrays.asList(title(1, 2026, 9), title(2, 2026, 8), title(3, 2026, 7)));
        List<Integer> sizes = new ArrayList<>();
        try (Repository repository = repo(tmdb)) {
            repository.load(spec(RowSpec.DISCOVER, "", new Discover("tv")), cards -> {
                sizes.add(cards.size());
                for (int i = 0; i < cards.size(); i++) assertEquals(i + 1, cards.get(i).title.id);
            });
        }
        assertEquals(Arrays.asList(1, 2, 3), sizes);
    }
    @Test public void sameTitleInTwoRowsIsLookedUpOnce() throws Exception {
        FakeTmdb tmdb = new FakeTmdb();
        tmdb.byType.put("tv", Collections.singletonList(title(3, 2026, 50)));
        try (Repository repository = repo(tmdb)) {
            repository.load(spec(RowSpec.DISCOVER, "", new Discover("tv")), cards -> {});
            repository.load(spec(RowSpec.DISCOVER, "", new Discover("tv").currentYearOnly()), cards -> {});
        }
        assertEquals(1, tmdb.lookups.get());
    }
    @Test public void providerLookupsRunInParallelButNeverAboveEight() throws Exception {
        FakeTmdb tmdb = new FakeTmdb();
        List<Title> many = new ArrayList<>();
        for (int i = 1; i <= 60; i++) many.add(title(i, 2026, 100 - i));
        tmdb.byType.put("tv", many);
        try (Repository repository = repo(tmdb)) {
            assertEquals(60, repository.load(spec(RowSpec.DISCOVER, "", new Discover("tv")), cards -> {}).cards.size());
        }
        assertTrue("peak " + tmdb.peak.get(), tmdb.peak.get() <= 8);
        assertTrue("peak " + tmdb.peak.get(), tmdb.peak.get() >= 2);
    }
    @Test public void streamingAvailabilityRunsOnlyWhenATitleIsChosenAndFailureMeansNoLinks() throws Exception {
        List<Option> found = Collections.singletonList(new Option("mx", "prime", "https://primevideo.com/detail/1"));
        AtomicInteger calls = new AtomicInteger();
        try (Repository repository = new Repository(new FakeTmdb(), title -> { calls.incrementAndGet(); return found; },
                noRatings(), Collections.emptyList(), () -> NOW)) {
            assertEquals(0, calls.get());
            assertSame(found, repository.links(TITLE));
            assertEquals(1, calls.get());
        }
        try (Repository repository = new Repository(new FakeTmdb(), title -> { throw new java.io.IOException(); },
                noRatings(), Collections.emptyList(), () -> NOW)) {
            assertNull(repository.links(TITLE));
        }
        try (Repository repository = new Repository(new FakeTmdb(), title -> null, noRatings(), Collections.emptyList(), () -> NOW)) {
            assertNull(repository.links(TITLE));
        }
    }
    @Test public void ratingsAreLazyAndAFailureYieldsNoRating() throws Exception {
        try (Repository repository = new Repository(new FakeTmdb(), noStreamingAvailability(), title -> "★ IMDb 8.1",
                Collections.emptyList(), () -> NOW)) {
            assertEquals("★ IMDb 8.1", repository.ratings(TITLE));
        }
        try (Repository repository = new Repository(new FakeTmdb(), noStreamingAvailability(),
                title -> { throw new java.io.IOException(); }, Collections.emptyList(), () -> NOW)) {
            assertEquals("", repository.ratings(TITLE));
        }
    }
    @Test public void allAnimeSourcesFailUsesTmdbAnimeFallback() throws Exception {
        FakeTmdb tmdb = new FakeTmdb();
        Sources.AnimeFeed broken = () -> { throw new java.io.IOException("403 or timeout"); };
        try (Repository repository = repo(tmdb, broken, broken, broken)) {
            assertEquals(1, repository.load(spec(RowSpec.ANIME, ""), cards -> {}).cards.size());
            assertEquals(1, tmdb.fallbacks);
        }
    }
    @Test public void survivingAnimeSourceStillRendersWhenOtherSourcesFail() throws Exception {
        FakeTmdb tmdb = new FakeTmdb();
        Sources.AnimeFeed broken = () -> { throw new java.io.IOException(); };
        Sources.AnimeFeed working = () -> Collections.singletonList(new Anime("kitsu", 1, "Anime", "", "", Collections.emptyList()));
        try (Repository repository = repo(tmdb, broken, working, broken)) {
            assertEquals(1, repository.load(spec(RowSpec.ANIME, ""), cards -> {}).cards.size());
            assertEquals(0, tmdb.fallbacks);
        }
    }
    @Test public void animeFallbackRunsAfterPrimaryMatchesAreFilteredOut() throws Exception {
        Title fallback = new Title(2, "tv", "Watchable fallback", "", "", 1);
        FakeTmdb tmdb = new FakeTmdb() {
            @Override public List<Title> animeFallback() { fallbacks++; return Collections.singletonList(fallback); }
            @Override public List<Option> watchOptions(Title title) {
                return title.id == 2 ? Collections.singletonList(new Option("mx", "netflix", "")) : Collections.emptyList();
            }
        };
        Sources.AnimeFeed working = () -> Collections.singletonList(new Anime("kitsu", 1, "Unavailable anime", "", "", Collections.emptyList()));
        try (Repository repository = repo(tmdb, working)) {
            Repository.Row row = repository.load(spec(RowSpec.ANIME, ""), cards -> {});
            assertEquals(1, row.cards.size());
            assertEquals(2, row.cards.get(0).title.id);
            assertEquals(1, tmdb.fallbacks);
        }
    }
}
