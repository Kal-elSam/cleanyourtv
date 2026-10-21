package com.gathin.picks;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.*;
import org.json.*;
import com.gathin.picks.Models.*;

public final class TmdbSource implements Sources.Tmdb {
    private final JsonClient client;
    private final String key;

    public TmdbSource(JsonClient client, String key) { this.client = client; this.key = key; }

    public static String encode(String value) {
        try { return URLEncoder.encode(value, "UTF-8"); }
        catch (java.io.UnsupportedEncodingException impossible) { throw new AssertionError(impossible); }
    }

    private String get(String path) throws Exception {
        if (key.isEmpty()) throw new IOException("Falta la clave de TMDB");
        String url = "https://api.themoviedb.org/3" + path + (path.contains("?") ? "&" : "?")
            + "language=es-MX&api_key=" + encode(key);
        return client.get("tmdb:" + path, url, Collections.emptyMap(), DiskStore.SIX_HOURS);
    }

    @Override public List<Title> trending() throws Exception {
        return Parsers.tmdb(get("/trending/all/week"), "");
    }

    private String providers(String type) throws Exception {
        JSONArray results = new JSONObject(get("/watch/providers/" + type + "?watch_region=MX")).getJSONArray("results");
        Set<String> ids = new LinkedHashSet<>();
        for (int i = 0; i < results.length(); i++) {
            JSONObject provider = results.optJSONObject(i);
            if (provider != null && !Rules.providerService(provider.optString("provider_name", "")).isEmpty()) {
                int id = provider.optInt("provider_id", 0);
                if (id > 0) ids.add(Integer.toString(id));
            }
        }
        return String.join("|", ids);
    }

    @Override public List<Title> popular() throws Exception {
        List<Title> result = new ArrayList<>();
        int successful = 0;
        for (String type : Arrays.asList("movie", "tv")) {
            try {
                String ids = providers(type);
                // Never run unfiltered discover if provider resolution returned no household IDs.
                if (!ids.isEmpty()) result.addAll(Parsers.tmdb(get("/discover/" + type
                    + "?watch_region=MX&with_watch_providers=" + encode(ids) + "&sort_by=popularity.desc"), type));
                successful++;
            } catch (Exception ignored) { /* Movie and TV discovery fail independently. */ }
        }
        if (successful == 0) throw new IOException("No se pudo consultar la popularidad");
        result.sort(Comparator.comparingDouble((Title title) -> title.popularity).reversed());
        return result;
    }

    @Override public List<Title> animeFallback() throws Exception {
        return Parsers.tmdb(get("/discover/tv?with_genres=16&with_original_language=ja&sort_by=popularity.desc"), "tv");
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
                        anime.score.isEmpty() ? match.score : anime.score, match.popularity);
                }
            }
        }
        return null;
    }

    @Override public List<Option> homeOptions(Title title) throws Exception {
        JSONObject countries = new JSONObject(get("/" + title.key() + "/watch/providers")).getJSONObject("results");
        JSONObject mx = countries.optJSONObject("MX");
        List<Option> options = new ArrayList<>();
        if (mx == null) return options;
        for (String category : Arrays.asList("flatrate", "free", "ads", "rent", "buy")) {
            JSONArray providers = mx.optJSONArray(category);
            if (providers == null) continue;
            for (int i = 0; i < providers.length(); i++) {
                JSONObject provider = providers.optJSONObject(i);
                if (provider == null) continue;
                String service = Rules.providerService(provider.optString("provider_name", ""));
                // TMDB's country link is not a direct service link. Launch the service app instead.
                if (!service.isEmpty()) options.add(new Option("mx", service, ""));
            }
        }
        return options;
    }

    @Override public String imdb(Title title) throws Exception {
        return new JSONObject(get("/" + title.key() + "/external_ids")).optString("imdb_id", "");
    }
}
