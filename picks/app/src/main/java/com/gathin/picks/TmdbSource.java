package com.gathin.picks;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.*;
import org.json.*;
import com.gathin.picks.Models.*;

public final class TmdbSource implements Sources.Tmdb {
    private final JsonClient client;
    private final String key;

    private final java.util.function.IntSupplier currentYear;

    public TmdbSource(JsonClient client, String key) { this(client, key, () -> java.time.LocalDate.now().getYear()); }

    public TmdbSource(JsonClient client, String key, java.util.function.IntSupplier currentYear) {
        this.client = client;
        this.key = key;
        this.currentYear = currentYear;
    }

    /** Every list source is fetched this many pages deep (20 titles per page). */
    static final int PAGES = 3;

    /**
     * Popularity-sorted discover returns mostly older titles, so a second query restricted to the current
     * year runs too; its results lead. Each query is cached and fails on its own.
     */
    @Override public List<Title> discover(Discover discover) throws Exception {
        String base = "/discover/" + discover.type + "?";
        List<Title> recent = Collections.emptyList(), popular = Collections.emptyList();
        Exception failure = null;
        try { recent = paged(base + discover.query(currentYear.getAsInt()), discover.type); }
        catch (Exception e) { failure = e; }
        if (discover.currentYearOnly) {
            if (failure != null) throw failure;
            return recent;
        }
        try { popular = paged(base + discover.query(0), discover.type); }
        catch (Exception e) { if (failure != null) throw e; }
        return mergeRecentFirst(recent, popular);
    }

    /** Pages 1..PAGES of one list; a later page failing keeps the earlier ones, a failing first page fails. */
    private List<Title> paged(String path, String type) throws Exception {
        Map<String, Title> found = new LinkedHashMap<>();
        for (int page = 1; page <= PAGES; page++) {
            List<Title> titles;
            try { titles = Parsers.tmdb(get(path + (path.contains("?") ? "&" : "?") + "page=" + page), type); }
            catch (Exception e) {
                if (found.isEmpty()) throw e;
                break;
            }
            if (titles.isEmpty()) break;
            for (Title title : titles) found.putIfAbsent(title.key(), title);
        }
        return new ArrayList<>(found.values());
    }

    /** Current-year results first, then the rest, without repeating a TMDB title. */
    static List<Title> mergeRecentFirst(List<Title> recent, List<Title> popular) {
        Map<String, Title> merged = new LinkedHashMap<>();
        for (Title title : recent) merged.putIfAbsent(title.key(), title);
        for (Title title : popular) merged.putIfAbsent(title.key(), title);
        return new ArrayList<>(merged.values());
    }

    public static String encode(String value) {
        try { return URLEncoder.encode(value, "UTF-8"); }
        catch (java.io.UnsupportedEncodingException impossible) { throw new AssertionError(impossible); }
    }

    private String get(String path) throws Exception { return get(path, DiskStore.SIX_HOURS); }

    private String get(String path, long ttl) throws Exception {
        if (key.isEmpty()) throw new IOException("Falta la clave de TMDB");
        String url = "https://api.themoviedb.org/3" + path + (path.contains("?") ? "&" : "?")
            + "language=es-MX&api_key=" + encode(key);
        return client.get("tmdb:" + path, url, Collections.emptyMap(), ttl);
    }

    @Override public List<Title> trending() throws Exception {
        return paged("/trending/all/week", "");
    }

    @Override public List<Title> animeFallback() throws Exception {
        return discover(new Discover("tv").genre(16).languages("ja"));
    }

    @Override public Map<Integer, String> genres() {
        Map<Integer, String> names = new HashMap<>();
        for (String type : Arrays.asList("movie", "tv")) {
            try { names.putAll(Genres.localize(Parsers.genres(get("/genre/" + type + "/list")))); }
            catch (Exception ignored) { /* Genre names are cosmetic; the filter falls back to the id. */ }
        }
        return names;
    }

    @Override public Map<String, String> logos() {
        Map<String, String> logos = new HashMap<>();
        for (String type : Arrays.asList("movie", "tv")) {
            try {
                for (Map.Entry<String, String> logo : WatchProviders.logos(
                        get("/watch/providers/" + type + "?watch_region=MX", DiskStore.SEVEN_DAYS)).entrySet()) {
                    logos.putIfAbsent(logo.getKey(), logo.getValue());
                }
            } catch (Exception ignored) { /* A missing logo falls back to the colour dot. */ }
        }
        return logos;
    }

    @Override public Title match(Anime anime) throws Exception {
        List<String> queries = new ArrayList<>();
        queries.add(anime.name);
        queries.addAll(anime.aliases);
        Set<String> tried = new HashSet<>();
        // Search canonical and English/romaji aliases, preserving API rank within each search.
        for (String query : queries) {
            if (query.isEmpty() || !tried.add(Rules.normalize(query))) continue;
            JSONObject result = new JSONObject(get("/search/tv?query=" + encode(query)));
            JSONArray results = result.getJSONArray("results");
            for (int i = 0; i < results.length(); i++) {
                JSONObject candidate = results.optJSONObject(i);
                if (candidate == null) continue;
                JSONArray genres = candidate.optJSONArray("genre_ids");
                boolean animation = false;
                if (genres != null) for (int j = 0; j < genres.length(); j++) if (genres.optInt(j) == 16) animation = true;
                if (!animation) continue;
                JSONObject wrapper = new JSONObject().put("results", new JSONArray().put(candidate));
                List<Title> parsed = Parsers.tmdb(wrapper.toString(), "tv");
                if (!parsed.isEmpty()) {
                    Title match = parsed.get(0);
                    return new Title(match.id, "tv", match.name, match.poster.isEmpty() ? anime.poster : match.poster,
                        anime.score.isEmpty() ? match.score : anime.score, match.popularity, match.year, match.genres);
                }
            }
        }
        return null;
    }

    @Override public List<Option> watchOptions(Title title) throws Exception {
        // TMDB's country link is not a direct service link: the options carry none and the app is launched instead.
        return WatchProviders.options(get("/" + title.key() + "/watch/providers", DiskStore.SEVEN_DAYS));
    }

    @Override public String imdb(Title title) throws Exception {
        return new JSONObject(get("/" + title.key() + "/external_ids", DiskStore.FOURTEEN_DAYS)).optString("imdb_id", "");
    }
}
