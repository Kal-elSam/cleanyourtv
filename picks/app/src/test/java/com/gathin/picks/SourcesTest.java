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
    @Test public void listSourcesFetchThreePagesAndDropRepeatedTitles() throws Exception {
        List<String> urls = new ArrayList<>();
        Transport http = (method, url, headers, body) -> {
            urls.add(url);
            int page = Integer.parseInt(url.replaceAll(".*[?&]page=(\\d+).*", "$1"));
            return ("{\"results\":[{\"id\":" + page + ",\"media_type\":\"movie\",\"title\":\"P" + page
                + "\"},{\"id\":99,\"media_type\":\"movie\",\"title\":\"Always\"}]}").getBytes(StandardCharsets.UTF_8);
        };
        List<Title> titles = new TmdbSource(new JsonClient(http, new DiskStore(folder.getRoot(), clock)), "key").trending();
        assertEquals(3, urls.size());
        for (int page = 1; page <= 3; page++) assertTrue(urls.get(page - 1).contains("/trending/all/week?page=" + page));
        assertEquals(4, titles.size());
    }
    @Test public void aFailingLaterPageKeepsTheEarlierPagesButAFailingFirstPageFails() throws Exception {
        Transport second = (method, url, headers, body) -> {
            if (url.contains("page=2")) throw new java.io.IOException("Offline");
            return "{\"results\":[{\"id\":5,\"media_type\":\"tv\",\"name\":\"Kept\"}]}".getBytes(StandardCharsets.UTF_8);
        };
        assertEquals(1, new TmdbSource(new JsonClient(second, new DiskStore(folder.newFolder(), clock)), "key").trending().size());
        Transport dead = (method, url, headers, body) -> { throw new java.io.IOException("Offline"); };
        try {
            new TmdbSource(new JsonClient(dead, new DiskStore(folder.newFolder(), clock)), "key").trending();
            fail("Expected failure");
        } catch (java.io.IOException expected) { }
    }
    @Test public void householdDiscoverUnionsEveryProviderIdInMexicoWithFlatrateOnly() throws Exception {
        FakeTransport http = new FakeTransport();
        http.response = "{\"results\":[]}";
        new TmdbSource(new JsonClient(http, new DiskStore(folder.getRoot(), clock)), "key")
            .discover(new Discover("movie").service(WatchProviders.HOUSEHOLD));
        assertTrue(http.url.contains("/discover/movie?"));
        assertTrue(http.url.contains("watch_region=MX"));
        assertTrue(http.url.contains("with_watch_providers=8%7C1796%7C119"));
        assertTrue(http.url.contains("with_watch_monetization_types=flatrate"));
        assertTrue(http.url.contains("sort_by=popularity.desc"));
        assertTrue(http.url.contains("language=es-MX"));
    }
    @Test public void unknownServiceNeverDiscoversUnfiltered() {
        try {
            new Discover("movie").service("mubi");
            fail("Expected rejection");
        } catch (IllegalArgumentException expected) { }
    }
    @Test public void asianLanguagesDiscoverIsLiveActionWithoutProviderFilter() throws Exception {
        FakeTransport http = new FakeTransport();
        http.response = "{\"results\":[]}";
        new TmdbSource(new JsonClient(http, new DiskStore(folder.getRoot(), clock)), "key")
            .discover(new Discover("tv").languages("ko|zh|ja|th").liveAction());
        assertTrue(http.url.contains("/discover/tv?"));
        assertTrue(http.url.contains("with_original_language=ko%7Czh%7Cja%7Cth"));
        assertTrue(http.url.contains("without_genres=16"));
        assertFalse(http.url.contains("with_watch_providers"));
    }
    @Test public void discoverRunsACurrentYearQueryAndAPopularityQueryPerType() throws Exception {
        List<String> urls = new ArrayList<>();
        Transport http = (method, url, headers, body) -> { urls.add(url); return "{\"results\":[]}".getBytes(StandardCharsets.UTF_8); };
        TmdbSource source = new TmdbSource(new JsonClient(http, new DiskStore(folder.getRoot(), clock)), "key", () -> 2031);
        source.discover(new Discover("movie"));
        source.discover(new Discover("tv"));
        source.animeFallback();
        assertEquals(1, urls.stream().filter(u -> u.contains("/discover/movie?") && u.contains("primary_release_year=2031")).count());
        assertEquals(1, urls.stream().filter(u -> u.contains("/discover/movie?") && !u.contains("primary_release_year=")).count());
        assertEquals(2, urls.stream().filter(u -> u.contains("/discover/tv?") && u.contains("first_air_date_year=2031")).count());
        assertEquals(2, urls.stream().filter(u -> u.contains("/discover/tv?") && !u.contains("first_air_date_year=")).count());
    }
    @Test public void currentYearOnlyDiscoverSkipsThePopularityQuery() throws Exception {
        List<String> urls = new ArrayList<>();
        Transport http = (method, url, headers, body) -> { urls.add(url); return "{\"results\":[]}".getBytes(StandardCharsets.UTF_8); };
        new TmdbSource(new JsonClient(http, new DiskStore(folder.getRoot(), clock)), "key", () -> 2031)
            .discover(new Discover("movie").currentYearOnly());
        assertEquals(1, urls.size());
        assertTrue(urls.get(0).contains("primary_release_year=2031"));
    }
    @Test public void perServiceRowMergesCurrentYearFirstWithoutRepeats() throws Exception {
        List<String> urls = new ArrayList<>();
        Transport http = (method, url, headers, body) -> {
            urls.add(url);
            boolean recent = url.contains("first_air_date_year=2031");
            boolean first = url.contains("page=1");
            String json = !first ? "{\"results\":[]}" : recent
                ? "{\"results\":[{\"id\":3,\"name\":\"C\"},{\"id\":2,\"name\":\"B\"}]}"
                : "{\"results\":[{\"id\":1,\"name\":\"A\"},{\"id\":2,\"name\":\"B\"},{\"id\":5,\"name\":\"E\"}]}";
            return json.getBytes(StandardCharsets.UTF_8);
        };
        List<Title> titles = new TmdbSource(new JsonClient(http, new DiskStore(folder.getRoot(), clock)), "key", () -> 2031)
            .discover(new Discover("tv").service("netflix"));
        List<Integer> ids = new ArrayList<>();
        for (Title title : titles) ids.add(title.id);
        assertEquals(Arrays.asList(3, 2, 1, 5), ids);
        assertTrue(urls.stream().allMatch(u -> u.contains("with_watch_providers=8%7C1796") && u.contains("watch_region=MX")));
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
        List<Title> kept = new TmdbSource(new JsonClient(http, new DiskStore(folder.getRoot(), clock)), "key")
            .discover(new Discover("tv").languages("ko"));
        assertEquals(1, kept.size());
    }
    @Test public void watchOptionsReadTmdbProvidersAcrossCountriesAndCacheSevenDays() throws Exception {
        MutableClock now = new MutableClock();
        FakeTransport http = new FakeTransport();
        http.response = "{\"results\":{\"MX\":{\"flatrate\":[{\"provider_id\":119,\"provider_name\":\"Amazon Prime Video\"}]},"
            + "\"US\":{\"flatrate\":[{\"provider_id\":8,\"provider_name\":\"Netflix\"}],\"rent\":[{\"provider_id\":337,\"provider_name\":\"Disney Plus\"}]}}}";
        TmdbSource source = new TmdbSource(new JsonClient(http, new DiskStore(folder.getRoot(), now)), "key");
        List<Option> options = source.watchOptions(TITLE);
        assertTrue(http.url.contains("/3/tv/12/watch/providers?"));
        assertEquals(2, options.size());
        assertEquals("mx", options.get(0).country);
        assertEquals("prime", options.get(0).service);
        assertEquals("", options.get(0).link);
        now.millis = 6L * 24 * 3600 * 1000;
        source.watchOptions(TITLE);
        assertEquals(1, http.calls);
        now.millis = 8L * 24 * 3600 * 1000;
        source.watchOptions(TITLE);
        assertEquals(2, http.calls);
    }
    @Test public void externalIdsAreCachedForFourteenDays() throws Exception {
        MutableClock now = new MutableClock();
        FakeTransport http = new FakeTransport();
        http.response = "{\"imdb_id\":\"tt1\"}";
        TmdbSource source = new TmdbSource(new JsonClient(http, new DiskStore(folder.getRoot(), now)), "key");
        assertEquals("tt1", source.imdb(TITLE));
        now.millis = 13L * 24 * 3600 * 1000;
        source.imdb(TITLE);
        assertEquals(1, http.calls);
    }
    private static final class MutableClock extends Clock {
        long millis;
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return Instant.ofEpochMilli(millis); }
    }
    @Test public void genresComeBackInSpanishAndMergeMovieAndTv() throws Exception {
        Transport http = (method, url, headers, body) -> (url.contains("/genre/movie/list")
            ? "{\"genres\":[{\"id\":18,\"name\":\"Drama\"},{\"id\":878,\"name\":\"Ciencia ficción\"}]}"
            : "{\"genres\":[{\"id\":18,\"name\":\"Drama\"},{\"id\":10765,\"name\":\"Sci-Fi & Fantasy\"}]}").getBytes(StandardCharsets.UTF_8);
        Map<Integer, String> names = new TmdbSource(new JsonClient(http, new DiskStore(folder.getRoot(), clock)), "key").genres();
        assertEquals("Ciencia ficción y fantasía", names.get(10765));
        assertEquals("Drama", names.get(18));
        assertEquals(3, names.size());
    }
    @Test public void providerLogosAreReadForMovieAndTvInMexico() throws Exception {
        List<String> urls = new ArrayList<>();
        Transport http = (method, url, headers, body) -> {
            urls.add(url);
            String json = url.contains("/watch/providers/movie")
                ? "{\"results\":[{\"provider_id\":8,\"logo_path\":\"/n.jpg\"}]}"
                : "{\"results\":[{\"provider_id\":8,\"logo_path\":\"/x.jpg\"},{\"provider_id\":337,\"logo_path\":\"/d.jpg\"}]}";
            return json.getBytes(StandardCharsets.UTF_8);
        };
        Map<String, String> logos = new TmdbSource(new JsonClient(http, new DiskStore(folder.getRoot(), clock)), "key").logos();
        assertEquals("https://image.tmdb.org/t/p/w92/n.jpg", logos.get("netflix"));
        assertEquals("https://image.tmdb.org/t/p/w92/d.jpg", logos.get("disney"));
        assertTrue(urls.stream().allMatch(u -> u.contains("watch_region=MX")));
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
