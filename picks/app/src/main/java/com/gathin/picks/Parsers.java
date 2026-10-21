package com.gathin.picks;

import java.util.*;
import org.json.*;
import com.gathin.picks.Models.*;

public final class Parsers {
    private Parsers() {}
    private static String text(JSONObject object, String key) {
        return object == null || object.isNull(key) ? "" : object.optString(key, "");
    }
    private static JSONObject obj(JSONObject object, String key) {
        JSONObject result = object.optJSONObject(key);
        return result == null ? new JSONObject() : result;
    }
    private static JSONArray array(JSONObject object, String key) {
        JSONArray result = object.optJSONArray(key);
        return result == null ? new JSONArray() : result;
    }
    public static List<Title> tmdb(String json, String defaultType) throws JSONException {
        JSONArray results = new JSONObject(json).getJSONArray("results");
        List<Title> titles = new ArrayList<>();
        for (int i = 0; i < results.length(); i++) {
            JSONObject item = results.optJSONObject(i);
            if (item == null) continue;
            String type = item.optString("media_type", defaultType);
            if (!type.equals("movie") && !type.equals("tv")) continue;
            String name = text(item, type.equals("movie") ? "title" : "name");
            int id = item.optInt("id", 0);
            if (id <= 0 || name.isEmpty()) continue;
            String poster = text(item, "poster_path");
            double score = item.optDouble("vote_average", 0);
            String date = text(item, type.equals("movie") ? "release_date" : "first_air_date");
            int year = 0;
            if (date.length() >= 4) {
                try { year = Integer.parseInt(date.substring(0, 4)); } catch (NumberFormatException ignored) { }
            }
            List<Integer> genres = new ArrayList<>();
            JSONArray ids = array(item, "genre_ids");
            for (int j = 0; j < ids.length(); j++) genres.add(ids.optInt(j));
            titles.add(new Title(id, type, name, poster.isEmpty() ? "" : "https://image.tmdb.org/t/p/w342" + poster,
                score > 0 ? String.format(Locale.ROOT, "TMDB %.1f", score) : "", item.optDouble("popularity", 0),
                year, genres));
        }
        return titles;
    }
    public static Map<Integer, String> genres(String json) throws JSONException {
        JSONArray items = new JSONObject(json).getJSONArray("genres");
        Map<Integer, String> result = new LinkedHashMap<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item != null && item.optInt("id", 0) > 0 && !text(item, "name").isEmpty()) result.put(item.optInt("id"), text(item, "name"));
        }
        return result;
    }
    public static List<Option> availability(String json) throws JSONException {
        JSONObject countries = new JSONObject(json).getJSONObject("streamingOptions");
        List<Option> options = new ArrayList<>();
        Iterator<String> keys = countries.keys();
        while (keys.hasNext()) {
            String country = keys.next();
            JSONArray items = array(countries, country);
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) continue;
                String service = text(obj(item, "service"), "id");
                String link = text(item, "link");
                if (!service.isEmpty()) options.add(new Option(country.toLowerCase(Locale.ROOT), service, link));
            }
        }
        return options;
    }
    public static List<Anime> jikan(String json) throws JSONException {
        JSONArray items = new JSONObject(json).getJSONArray("data");
        List<Anime> result = new ArrayList<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            List<String> aliases = new ArrayList<>();
            aliases.add(text(item, "title_english"));
            JSONArray names = array(item, "titles");
            for (int j = 0; j < names.length(); j++) {
                JSONObject name = names.optJSONObject(j);
                if (name != null) aliases.add(text(name, "title"));
            }
            String name = text(item, "title");
            if (name.isEmpty()) continue;
            double score = item.optDouble("score", 0);
            result.add(new Anime("jikan", i + 1, name,
                text(obj(obj(item, "images"), "jpg"), "large_image_url"),
                score > 0 ? String.format(Locale.ROOT, "MAL %.1f", score) : "", aliases));
        }
        return result;
    }
    public static List<Anime> kitsu(String json) throws JSONException {
        JSONArray items = new JSONObject(json).getJSONArray("data");
        List<Anime> result = new ArrayList<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            JSONObject attributes = obj(item, "attributes");
            JSONObject titles = obj(attributes, "titles");
            List<String> aliases = new ArrayList<>();
            Iterator<String> keys = titles.keys();
            while (keys.hasNext()) aliases.add(text(titles, keys.next()));
            String name = text(attributes, "canonicalTitle");
            if (name.isEmpty()) name = text(titles, "en_jp");
            if (name.isEmpty()) continue;
            String score = text(attributes, "averageRating");
            result.add(new Anime("kitsu", i + 1, name, text(obj(attributes, "posterImage"), "large"),
                score.isEmpty() ? "" : "Kitsu " + score + "%", aliases));
        }
        return result;
    }
    public static List<Anime> anilist(String json) throws JSONException {
        JSONObject root = new JSONObject(json);
        if (root.has("errors")) throw new JSONException("AniList source unavailable");
        JSONArray items = root.getJSONObject("data").getJSONObject("Page").getJSONArray("media");
        List<Anime> result = new ArrayList<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            JSONObject titles = obj(item, "title");
            String romaji = text(titles, "romaji"), english = text(titles, "english");
            String name = romaji.isEmpty() ? english : romaji;
            if (name.isEmpty()) continue;
            int score = item.optInt("averageScore", 0);
            result.add(new Anime("anilist", i + 1, name, text(obj(item, "coverImage"), "large"),
                score > 0 ? "AniList " + score + "%" : "", Arrays.asList(romaji, english)));
        }
        return result;
    }
    public static String omdb(String json) throws JSONException {
        JSONObject item = new JSONObject(json);
        List<String> ratings = new ArrayList<>();
        String imdb = text(item, "imdbRating");
        if (!imdb.isEmpty() && !imdb.equals("N/A")) ratings.add("IMDb ★ " + imdb);
        JSONArray entries = array(item, "Ratings");
        for (int i = 0; i < entries.length(); i++) {
            JSONObject rating = entries.optJSONObject(i);
            if (rating != null && "Rotten Tomatoes".equals(text(rating, "Source"))) {
                String value = text(rating, "Value");
                if (!value.isEmpty() && !value.equals("N/A")) ratings.add("RT " + value);
            }
        }
        String metacritic = text(item, "Metascore");
        if (!metacritic.isEmpty() && !metacritic.equals("N/A")) ratings.add("Metacritic " + metacritic);
        return String.join(" · ", ratings);
    }
}
