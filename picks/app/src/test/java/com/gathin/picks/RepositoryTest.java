package com.gathin.picks;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;
import com.gathin.picks.Models.*;

public class RepositoryTest {
    private static final Title TITLE = new Title(1, "tv", "Anime", "", "MAL 8.5", 1);
    private static class FakeTmdb implements Sources.Tmdb {
        int fallbacks;
        boolean trendingFails;
        public List<Title> trending() throws Exception {
            if (trendingFails) throw new java.io.IOException("Offline");
            return Collections.singletonList(TITLE);
        }
        public List<Title> popular() { return Collections.singletonList(TITLE); }
        public List<Title> animeFallback() { fallbacks++; return Collections.singletonList(TITLE); }
        public Title match(Anime anime) { return TITLE; }
        public List<Option> homeOptions(Title title) { return Collections.singletonList(new Option("mx", "prime", "")); }
        public String imdb(Title title) { return "tt1"; }
        public List<Title> asianSeries() { return Collections.singletonList(TITLE); }
        public Map<Integer, String> genres() { return Collections.emptyMap(); }
    }
    @Test public void missingOrExhaustedLookupUsesOnlyTmdbMxFallback() throws Exception {
        FakeTmdb tmdb = new FakeTmdb();
        try (Repository repository = new Repository(tmdb, title -> null, title -> "", Collections.emptyList())) {
            Repository.Row row = repository.load(0, cards -> {});
            assertEquals(1, row.cards.size());
            assertEquals("Disponible aquí", row.cards.get(0).choice.label());
            assertEquals("prime", row.cards.get(0).choice.option.service);
        }
    }
    @Test public void lookedUpUnavailableTitleExcludedWithoutFallback() throws Exception {
        try (Repository repository = new Repository(new FakeTmdb(), title -> Collections.emptyList(), title -> "", Collections.emptyList())) {
            assertTrue(repository.load(0, cards -> {}).cards.isEmpty());
        }
    }
    @Test public void availabilityAndOptionalRatingsFailuresDoNotDropFallbackTitle() throws Exception {
        try (Repository repository = new Repository(new FakeTmdb(), title -> { throw new java.io.IOException(); },
                title -> { throw new java.io.IOException(); }, Collections.emptyList())) {
            Repository.Row row = repository.load(0, cards -> {});
            assertEquals(1, row.cards.size());
            assertEquals("MAL 8.5", row.cards.get(0).ratings);
        }
    }
    @Test public void allAnimeSourcesFailUsesTmdbAnimeFallback() throws Exception {
        FakeTmdb tmdb = new FakeTmdb();
        Sources.AnimeFeed broken = () -> { throw new java.io.IOException("403 or timeout"); };
        try (Repository repository = new Repository(tmdb, title -> null, title -> "", Arrays.asList(broken, broken, broken))) {
            assertEquals(1, repository.load(2, cards -> {}).cards.size());
            assertEquals(1, tmdb.fallbacks);
        }
    }
    @Test public void survivingAnimeSourceStillRendersWhenOtherSourcesFail() throws Exception {
        FakeTmdb tmdb = new FakeTmdb();
        Sources.AnimeFeed broken = () -> { throw new java.io.IOException(); };
        Sources.AnimeFeed working = () -> Collections.singletonList(new Anime("kitsu", 1, "Anime", "", "", Collections.emptyList()));
        try (Repository repository = new Repository(tmdb, title -> null, title -> "", Arrays.asList(broken, working, broken))) {
            assertEquals(1, repository.load(2, cards -> {}).cards.size());
            assertEquals(0, tmdb.fallbacks);
        }
    }
    @Test public void rowFailureDoesNotStopOtherRows() throws Exception {
        FakeTmdb tmdb = new FakeTmdb();
        tmdb.trendingFails = true;
        try (Repository repository = new Repository(tmdb, title -> null, title -> "", Collections.emptyList())) {
            assertFalse(repository.load(0, cards -> {}).message.isEmpty());
            assertEquals(1, repository.load(1, cards -> {}).cards.size());
        }
    }
    @Test public void noFallbackAvailabilityHidesUnknownTitle() throws Exception {
        FakeTmdb tmdb = new FakeTmdb() {
            @Override public List<Option> homeOptions(Title title) { return Collections.emptyList(); }
        };
        try (Repository repository = new Repository(tmdb, title -> null, title -> "", Collections.emptyList())) {
            assertTrue(repository.load(0, cards -> {}).cards.isEmpty());
        }
    }
    @Test public void animeFallbackRunsAfterPrimaryMatchesAreFilteredOut() throws Exception {
        Title fallback = new Title(2, "tv", "Watchable fallback", "", "", 1);
        FakeTmdb tmdb = new FakeTmdb() {
            @Override public List<Title> animeFallback() { fallbacks++; return Collections.singletonList(fallback); }
        };
        Sources.AnimeFeed working = () -> Collections.singletonList(new Anime("kitsu", 1, "Unavailable anime", "", "", Collections.emptyList()));
        try (Repository repository = new Repository(tmdb,
                title -> title.id == 2 ? Collections.singletonList(new Option("mx", "netflix", "")) : Collections.emptyList(),
                title -> "", Collections.singletonList(working))) {
            Repository.Row row = repository.load(2, cards -> {});
            assertEquals(1, row.cards.size());
            assertEquals(2, row.cards.get(0).title.id);
            assertEquals(1, tmdb.fallbacks);
        }
    }
}
