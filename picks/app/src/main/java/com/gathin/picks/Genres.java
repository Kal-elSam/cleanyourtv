package com.gathin.picks;

import java.util.*;

/** Genre names for the filter screen: Spanish for every one, and one tile per name across movies and series. */
public final class Genres {
    private Genres() {}

    /** One selectable genre; a name that exists for both movies and series carries both TMDB ids. */
    public static final class Tile {
        public final String name;
        public final List<Integer> ids;
        Tile(String name, List<Integer> ids) {
            this.name = name;
            this.ids = Collections.unmodifiableList(ids);
        }
    }

    // TMDB leaves some series genres in English even with language=es-MX.
    private static final Map<String, String> SPANISH = new HashMap<>();
    static {
        SPANISH.put("Action & Adventure", "Acción y aventura");
        SPANISH.put("Sci-Fi & Fantasy", "Ciencia ficción y fantasía");
        SPANISH.put("War & Politics", "Bélica y política");
        SPANISH.put("Kids", "Infantil");
        SPANISH.put("News", "Noticias");
        SPANISH.put("Reality", "Reality");
        SPANISH.put("Soap", "Telenovela");
        SPANISH.put("Talk", "Entrevistas");
    }

    public static String spanish(String name) { return SPANISH.getOrDefault(name, name); }

    public static Map<Integer, String> localize(Map<Integer, String> names) {
        Map<Integer, String> result = new LinkedHashMap<>();
        for (Map.Entry<Integer, String> entry : names.entrySet()) result.put(entry.getKey(), spanish(entry.getValue()));
        return result;
    }

    /** Tiles sorted by name ignoring case and accents; equal names (movie and series) become one tile. */
    public static List<Tile> tiles(Map<Integer, String> names) {
        Map<String, List<Integer>> byName = new LinkedHashMap<>();
        Map<String, String> display = new HashMap<>();
        for (Map.Entry<Integer, String> entry : names.entrySet()) {
            String key = Rules.normalize(entry.getValue());
            display.putIfAbsent(key, entry.getValue());
            byName.computeIfAbsent(key, k -> new ArrayList<>()).add(entry.getKey());
        }
        List<String> keys = new ArrayList<>(byName.keySet());
        Collections.sort(keys);
        List<Tile> tiles = new ArrayList<>();
        for (String key : keys) tiles.add(new Tile(display.get(key), byName.get(key)));
        return tiles;
    }
}
