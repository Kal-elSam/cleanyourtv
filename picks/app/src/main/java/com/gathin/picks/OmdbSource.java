package com.gathin.picks;

import java.util.Collections;
import com.gathin.picks.Models.Title;

public final class OmdbSource implements Sources.Ratings {
    private final JsonClient client;
    private final Sources.Tmdb tmdb;
    private final String key;
    public OmdbSource(JsonClient client, Sources.Tmdb tmdb, String key) {
        this.client = client;
        this.tmdb = tmdb;
        this.key = key;
    }
    @Override public String lookup(Title title) throws Exception {
        if (key.isEmpty()) return "";
        String imdb = tmdb.imdb(title);
        if (!imdb.matches("tt[0-9]+")) return "";
        return Parsers.omdb(client.get("omdb:" + imdb, "https://www.omdbapi.com/?i=" + imdb + "&apikey="
            + TmdbSource.encode(key), Collections.emptyMap(), DiskStore.FOURTEEN_DAYS));
    }
}
