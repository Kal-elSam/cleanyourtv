package com.gathin.picks;

import java.util.*;
import org.json.JSONObject;
import com.gathin.picks.Models.Anime;

public final class AnimeSources {
    private AnimeSources() {}
    public static List<Sources.AnimeFeed> create(JsonClient client) {
        return Arrays.asList(
            () -> Parsers.jikan(client.get("jikan:airing", "https://api.jikan.moe/v4/top/anime?filter=airing&limit=25",
                Collections.emptyMap(), DiskStore.SIX_HOURS)),
            () -> Parsers.kitsu(client.get("kitsu:trending", "https://kitsu.io/api/edge/trending/anime?limit=20",
                Collections.emptyMap(), DiskStore.SIX_HOURS)),
            () -> {
                String query = "{Page(perPage:25){media(type:ANIME,sort:TRENDING_DESC){title{romaji english} coverImage{large} averageScore externalLinks{site url type}}}}";
                return Parsers.anilist(client.request("anilist:trending", "POST", "https://graphql.anilist.co",
                    Collections.emptyMap(), new JSONObject().put("query", query).toString(), DiskStore.SIX_HOURS));
            });
    }
}
