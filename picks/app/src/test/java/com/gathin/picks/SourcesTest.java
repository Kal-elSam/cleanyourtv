package com.gathin.picks;

import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import com.gathin.picks.Models.*;

public class SourcesTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();
    private final Clock clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
    private static final Title TITLE = new Title(12, "tv", "Show", "", "", 1);

    private static final class FakeTransport implements Transport {
        int calls;
        String url, method, body;
        Map<String, String> headers;
        String response = "{}";
        boolean fail;
        @Override public byte[] request(String method, String url, Map<String, String> headers, String body) throws java.io.IOException {
            calls++;
            this.method = method;
            this.url = url;
            this.headers = headers;
            this.body = body;
            if (fail) throw new java.io.IOException("Offline");
            return response.getBytes(StandardCharsets.UTF_8);
        }
    }
    @Test public void availabilityCachedFourteenDaysAndCounterReservesBeforeFailure() throws Exception {
        FakeTransport http = new FakeTransport();
        http.response = "{\"streamingOptions\":{\"mx\":[{\"service\":{\"id\":\"netflix\"},\"link\":\"https://netflix.com/a\"}]}}";
        DiskStore store = new DiskStore(folder.getRoot(), clock);
        AvailabilitySource source = new AvailabilitySource(http, store, "fixture-key");
        assertEquals(1, source.lookup(TITLE).size());
        assertEquals("https://api.movieofthenight.com/v4/shows/tv/12", http.url);
        assertEquals("fixture-key", http.headers.get("X-API-Key"));
        source.lookup(TITLE);
        assertEquals(1, http.calls);
        new AvailabilitySource(http, new DiskStore(folder.getRoot(), clock), "fixture-key").lookup(TITLE);
        assertEquals(1, http.calls);
        for (int i = 0; i < 29; i++) assertTrue(store.takeLookup());
        assertNull(source.lookup(new Title(13, "movie", "Other", "", "", 1)));
        assertEquals(1, http.calls);
    }
    @Test public void failedLookupsStillSpendQuotaAndNeverCacheUnavailability() throws Exception {
        FakeTransport http = new FakeTransport();
        http.fail = true;
        DiskStore store = new DiskStore(folder.getRoot(), clock);
        AvailabilitySource source = new AvailabilitySource(http, store, "fixture-key");
        for (int i = 0; i < 30; i++) {
            try { source.lookup(TITLE); fail("Expected source failure"); }
            catch (java.io.IOException expected) { }
        }
        assertNull(source.lookup(TITLE));
        assertEquals(30, http.calls);
        assertNull(store.get("availability:tv/12", DiskStore.FOURTEEN_DAYS));
    }
    @Test public void noAvailabilityKeyMakesNoRequestAndSpendsNoBudget() throws Exception {
        FakeTransport http = new FakeTransport();
        DiskStore store = new DiskStore(folder.getRoot(), clock);
        assertNull(new AvailabilitySource(http, store, "").lookup(TITLE));
        assertEquals(0, http.calls);
        for (int i = 0; i < 30; i++) assertTrue(store.takeLookup());
    }
    @Test public void tmdbUsesV3QueryKeyAndSpanishLanguage() throws Exception {
        FakeTransport http = new FakeTransport();
        http.response = "{\"results\":[]}";
        TmdbSource source = new TmdbSource(new JsonClient(http, new DiskStore(folder.getRoot(), clock)), "fixture-key");
        source.trending();
        assertTrue(http.url.contains("/3/trending/all/week?"));
        assertTrue(http.url.contains("language=es-MX"));
        assertTrue(http.url.contains("api_key=fixture-key"));
        assertTrue(http.headers.isEmpty());
        source.trending();
        assertEquals(1, http.calls);
    }
    @Test public void missingTmdbKeyFailsWithoutNetwork() throws Exception {
        FakeTransport http = new FakeTransport();
        try {
            new TmdbSource(new JsonClient(http, new DiskStore(folder.getRoot(), clock)), "").trending();
            fail("Expected missing-key state");
        } catch (java.io.IOException expected) { assertEquals(0, http.calls); }
    }
    @Test public void animeSearchSkipsNonAnimationAndKeepsSourceScore() throws Exception {
        FakeTransport http = new FakeTransport();
        http.response = "{\"results\":[{\"id\":1,\"name\":\"Live action\",\"genre_ids\":[18]},{\"id\":2,\"name\":\"Anime\",\"genre_ids\":[16]}]}";
        Title match = new TmdbSource(new JsonClient(http, new DiskStore(folder.getRoot(), clock)), "key")
            .match(new Anime("jikan", 1, "Anime", "https://example.com/a.jpg", "MAL 8.5", Collections.emptyList()));
        assertNotNull(match);
        assertEquals(2, match.id);
        assertEquals("MAL 8.5", match.score);
        assertTrue(http.url.contains("/search/tv?query=Anime"));
    }
    @Test public void providerDiscoveryUsesHouseholdOrAndIsolatesMovieFailure() throws Exception {
        List<String> urls = new ArrayList<>();
        Transport http = (method, url, headers, body) -> {
            urls.add(url);
            if (url.contains("/watch/providers/movie")) throw new java.io.IOException("Offline");
            if (url.contains("/watch/providers/tv")) return "{\"results\":[{\"provider_name\":\"Netflix\",\"provider_id\":8},{\"provider_name\":\"Amazon Prime Video\",\"provider_id\":119},{\"provider_name\":\"Mubi\",\"provider_id\":11}]}".getBytes(StandardCharsets.UTF_8);
            return "{\"results\":[{\"id\":12,\"name\":\"Show\"}]}".getBytes(StandardCharsets.UTF_8);
        };
        List<Title> titles = new TmdbSource(new JsonClient(http, new DiskStore(folder.getRoot(), clock)), "key").popular();
        assertEquals(1, titles.size());
        String url = urls.get(urls.size() - 1);
        assertTrue(url.contains("/discover/tv?watch_region=MX"));
        assertTrue(url.contains("with_watch_providers=8%7C119"));
        assertTrue(url.contains("sort_by=popularity.desc"));
    }
    @Test public void asianSeriesDiscoverUsesFourLanguagesAndExcludesAnimation() throws Exception {
        FakeTransport http = new FakeTransport();
        http.response = "{\"results\":[]}";
        new TmdbSource(new JsonClient(http, new DiskStore(folder.getRoot(), clock)), "key").asianSeries();
        assertTrue(http.url.contains("/discover/tv?"));
        assertTrue(http.url.contains("with_original_language=ko%7Czh%7Cja%7Cth"));
        assertTrue(http.url.contains("without_genres=16"));
        assertTrue(http.url.contains("sort_by=popularity.desc"));
        assertTrue(http.url.contains("language=es-MX"));
    }
    @Test public void discoverRowsAddACurrentYearQueryForMoviesAndSeries() throws Exception {
        List<String> urls = new ArrayList<>();
        Transport http = (method, url, headers, body) -> {
            urls.add(url);
            if (url.contains("/watch/providers/")) return "{\"results\":[{\"provider_name\":\"Netflix\",\"provider_id\":8}]}".getBytes(StandardCharsets.UTF_8);
            return "{\"results\":[]}".getBytes(StandardCharsets.UTF_8);
        };
        TmdbSource source = new TmdbSource(new JsonClient(http, new DiskStore(folder.getRoot(), clock)), "key", () -> 2031);
        source.popular();
        source.asianSeries();
        source.animeFallback();
        assertTrue(urls.stream().anyMatch(u -> u.contains("/discover/movie?") && u.contains("primary_release_year=2031")
            && u.contains("with_watch_providers=8")));
        assertEquals(3, urls.stream().filter(u -> u.contains("/discover/tv?") && u.contains("first_air_date_year=2031")).count());
        assertEquals(3, urls.stream().filter(u -> u.contains("/discover/tv?") && !u.contains("first_air_date_year=")).count());
    }
    @Test public void currentYearResultsLeadAndRepeatsAreDroppedAndOneFailingQueryKeepsTheOther() throws Exception {
        Title a = new Title(1, "tv", "A", "", "", 1), b = new Title(2, "tv", "B", "", "", 1), c = new Title(3, "tv", "C", "", "", 1);
        List<Title> merged = TmdbSource.mergeRecentFirst(Arrays.asList(c, b), Arrays.asList(a, b));
        assertEquals(Arrays.asList(3, 2, 1), Arrays.asList(merged.get(0).id, merged.get(1).id, merged.get(2).id));
        assertEquals(3, merged.size());
        Transport http = (method, url, headers, body) -> {
            if (url.contains("first_air_date_year=")) throw new java.io.IOException("Offline");
            return "{\"results\":[{\"id\":7,\"name\":\"Kept\"}]}".getBytes(StandardCharsets.UTF_8);
        };
        List<Title> kept = new TmdbSource(new JsonClient(http, new DiskStore(folder.getRoot(), clock)), "key").asianSeries();
        assertEquals(1, kept.size());
    }
    @Test public void emptyProviderResolutionNeverDiscoversUnfiltered() throws Exception {
        FakeTransport http = new FakeTransport();
        http.response = "{\"results\":[]}";
        assertTrue(new TmdbSource(new JsonClient(http, new DiskStore(folder.getRoot(), clock)), "key").popular().isEmpty());
        assertEquals(2, http.calls);
        assertFalse(http.url.contains("/discover/"));
    }
    @Test public void tmdbFallbackRequiresMxHouseholdProviderAndHasNoInventedDeepLink() throws Exception {
        FakeTransport http = new FakeTransport();
        http.response = "{\"results\":{\"US\":{\"flatrate\":[{\"provider_name\":\"Netflix\"}]},\"MX\":{\"flatrate\":[{\"provider_name\":\"Mubi\"},{\"provider_name\":\"Amazon Prime Video\"}]}}}";
        List<Option> options = new TmdbSource(new JsonClient(http, new DiskStore(folder.getRoot(), clock)), "key").homeOptions(TITLE);
        assertEquals(1, options.size());
        assertEquals("prime", options.get(0).service);
        assertEquals("mx", options.get(0).country);
        assertEquals("", options.get(0).link);
    }
    @Test public void optionalOmdbSkipsAllNetworkWithoutKey() throws Exception {
        FakeTransport http = new FakeTransport();
        JsonClient client = new JsonClient(http, new DiskStore(folder.getRoot(), clock));
        assertEquals("", new OmdbSource(client, new TmdbSource(client, "tmdb"), "").lookup(TITLE));
        assertEquals(0, http.calls);
    }
    @Test public void animeFeedsUseGetGetPostAndCacheResponses() throws Exception {
        FakeTransport http = new FakeTransport();
        JsonClient client = new JsonClient(http, new DiskStore(folder.getRoot(), clock));
        List<Sources.AnimeFeed> feeds = AnimeSources.create(client);
        http.response = "{\"data\":[]}";
        feeds.get(0).fetch();
        assertEquals("GET", http.method);
        assertTrue(http.url.contains("filter=airing&limit=25"));
        feeds.get(1).fetch();
        assertTrue(http.url.contains("trending/anime?limit=20"));
        http.response = "{\"data\":{\"Page\":{\"media\":[]}}}";
        feeds.get(2).fetch();
        assertEquals("POST", http.method);
        assertTrue(http.body.contains("TRENDING_DESC"));
        assertTrue(http.body.contains("externalLinks"));
        assertEquals(3, http.calls);
    }
}
