package com.gathin.picks;

import java.util.*;
import com.gathin.picks.Models.Title;

/** The screen's tabs and the rows each one shows. */
public final class Tabs {
    private Tabs() {}
    public static final int HOME = 0, MOVIES = 1, SERIES = 2, ANIME = 3, ASIAN = 4;
    public static final String[] NAMES = {"Inicio", "Películas", "Series", "Anime", "Asiáticas"};

    private static final List<String> ANIME_SERVICES = Collections.unmodifiableList(Arrays.asList(
        "crunchyroll", "netflix", "prime", "disney", "hbo", "paramount", "apple"));

    private static RowSpec discover(String id, String heading, String service, Discover... discovers) {
        return new RowSpec(id, heading, RowSpec.DISCOVER, service, Arrays.asList(discovers));
    }

    private static Discover kind(String type) {
        // Series rows stay live action; animation has its own tab.
        Discover discover = new Discover(type);
        return type.equals("tv") ? discover.liveAction() : discover;
    }

    private static List<RowSpec> catalog(String type, int year) {
        List<RowSpec> rows = new ArrayList<>();
        rows.add(discover(type + "-new", "Estrenos " + year, "", kind(type).service(WatchProviders.HOUSEHOLD).currentYearOnly()));
        rows.add(discover(type + "-popular", "Populares", "", kind(type).service(WatchProviders.HOUSEHOLD)));
        for (String service : Rules.SERVICES) {
            rows.add(discover(type + "-" + service, "En " + Rules.serviceName(service), service, kind(type).service(service)));
        }
        return rows;
    }

    private static RowSpec animeTrending() {
        return new RowSpec("anime", "Anime en tendencia", RowSpec.ANIME, "", Collections.emptyList());
    }

    public static List<RowSpec> rows(int tab, int year) {
        List<RowSpec> rows = new ArrayList<>();
        switch (tab) {
            case MOVIES: return catalog("movie", year);
            case SERIES: return catalog("tv", year);
            case ANIME:
                rows.add(animeTrending());
                for (String service : ANIME_SERVICES) {
                    rows.add(discover("anime-" + service, "En " + Rules.serviceName(service), service,
                        new Discover("tv").genre(16).languages("ja").service(service)));
                }
                return rows;
            case ASIAN:
                String[][] languages = {{"ko", "Coreanas"}, {"zh", "Chinas"}, {"ja", "Japonesas"}, {"th", "Tailandesas"}};
                for (String[] language : languages) {
                    rows.add(discover("asian-" + language[0], language[1], "", new Discover("tv").languages(language[0]).liveAction()));
                }
                return rows;
            default:
                rows.add(new RowSpec("trending", "Tendencias globales", RowSpec.TRENDING, "", Collections.emptyList()));
                rows.add(discover("popular", "Lo más popular en tus servicios", "",
                    new Discover("movie").service(WatchProviders.HOUSEHOLD), new Discover("tv").service(WatchProviders.HOUSEHOLD)));
                rows.add(animeTrending());
                rows.add(discover("asian", "Series coreanas y asiáticas", "",
                    new Discover("tv").languages("ko|zh|ja|th").liveAction()));
                return rows;
        }
    }

    /** Joins several discover results into one row: no repeats, current-year titles first, then popularity. */
    public static List<Title> merge(List<List<Title>> lists, int currentYear) {
        Map<String, Title> unique = new LinkedHashMap<>();
        for (List<Title> list : lists) for (Title title : list) unique.putIfAbsent(title.key(), title);
        List<Title> merged = new ArrayList<>(unique.values());
        merged.sort(Comparator.comparing((Title title) -> title.year != currentYear)
            .thenComparing(Comparator.comparingDouble((Title title) -> title.popularity).reversed()));
        return merged;
    }
}
