package com.gathin.picks;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;
import com.gathin.picks.Models.*;

public class TabsTest {
    private static List<String> headings(int tab) {
        List<String> headings = new ArrayList<>();
        for (RowSpec row : Tabs.rows(tab, 2026)) headings.add(row.heading);
        return headings;
    }
    private static Title title(int id, String type, int year, double popularity, int... genres) {
        List<Integer> list = new ArrayList<>();
        for (int g : genres) list.add(g);
        return new Title(id, type, "T" + id, "", "", popularity, year, list);
    }

    @Test public void tabNamesFollowTheSpec() {
        assertArrayEquals(new String[]{"Inicio", "Películas", "Series", "Anime", "Asiáticas"}, Tabs.NAMES);
    }
    @Test public void inicioKeepsTheFourOriginalRows() {
        assertEquals(Arrays.asList("Tendencias globales", "Lo más popular en tus servicios", "Anime en tendencia",
            "Series coreanas y asiáticas"), headings(Tabs.HOME));
    }
    @Test public void moviesTabHasReleasesPopularAndOneRowPerService() {
        assertEquals(Arrays.asList("Estrenos 2026", "Populares", "En Netflix", "En Prime Video", "En Disney+", "En HBO Max",
            "En Apple TV+", "En Paramount+", "En Crunchyroll"), headings(Tabs.MOVIES));
    }
    @Test public void seriesTabMirrorsMoviesAndStaysLiveAction() {
        assertEquals(headings(Tabs.MOVIES), headings(Tabs.SERIES));
        for (RowSpec row : Tabs.rows(Tabs.SERIES, 2026)) {
            for (Discover discover : row.discovers) {
                assertEquals("tv", discover.type);
                assertTrue(discover.query(0).contains("without_genres=16"));
            }
        }
    }
    @Test public void animeTabIsTrendingThenCrunchyrollFirstServiceRows() {
        List<String> headings = headings(Tabs.ANIME);
        assertEquals("Anime en tendencia", headings.get(0));
        assertEquals("En Crunchyroll", headings.get(1));
        assertEquals(8, headings.size());
        String query = Tabs.rows(Tabs.ANIME, 2026).get(1).discovers.get(0).query(0);
        assertTrue(query.contains("with_genres=16"));
        assertTrue(query.contains("with_original_language=ja"));
        assertTrue(query.contains("with_watch_providers=283%7C1968"));
    }
    @Test public void asianTabSplitsKoreanChineseJapaneseThaiLiveAction() {
        assertEquals(Arrays.asList("Coreanas", "Chinas", "Japonesas", "Tailandesas"), headings(Tabs.ASIAN));
        List<RowSpec> rows = Tabs.rows(Tabs.ASIAN, 2026);
        String[] languages = {"ko", "zh", "ja", "th"};
        for (int i = 0; i < 4; i++) {
            String query = rows.get(i).discovers.get(0).query(0);
            assertTrue(query.contains("with_original_language=" + languages[i]));
            assertTrue(query.contains("without_genres=16"));
            assertFalse(query.contains("with_watch_providers"));
        }
    }
    @Test public void serviceRowQueryFiltersFlatrateInMexicoWithEveryIdOfTheService() {
        RowSpec netflix = Tabs.rows(Tabs.MOVIES, 2026).get(2);
        assertEquals("netflix", netflix.service);
        String query = netflix.discovers.get(0).query(0);
        assertTrue(query.contains("watch_region=MX"));
        assertTrue(query.contains("with_watch_providers=8%7C1796"));
        assertTrue(query.contains("with_watch_monetization_types=flatrate"));
        assertTrue(query.contains("sort_by=popularity.desc"));
        assertFalse(query.contains("primary_release_year"));
    }
    @Test public void currentYearQueryUsesTheTypeSpecificYearParameter() {
        Discover movie = new Discover("movie"), tv = new Discover("tv");
        assertTrue(movie.query(2026).contains("primary_release_year=2026"));
        assertTrue(tv.query(2026).contains("first_air_date_year=2026"));
        assertFalse(movie.query(0).contains("primary_release_year"));
    }
    @Test public void releasesRowOnlyAsksForTheCurrentYear() {
        RowSpec releases = Tabs.rows(Tabs.MOVIES, 2031).get(0);
        assertEquals("Estrenos 2031", releases.heading);
        assertTrue(releases.discovers.get(0).currentYearOnly);
    }
    @Test public void rowIdsAreUniqueWithinATabAndSharedForTheSameFeed() {
        for (int tab = 0; tab < Tabs.NAMES.length; tab++) {
            Set<String> ids = new HashSet<>();
            for (RowSpec row : Tabs.rows(tab, 2026)) assertTrue(row.id, ids.add(row.id));
        }
        assertEquals(Tabs.rows(Tabs.HOME, 2026).get(2).id, Tabs.rows(Tabs.ANIME, 2026).get(0).id);
    }
    @Test public void mergedRowDropsRepeatsPutsCurrentYearFirstThenPopularity() {
        Title a = title(1, "movie", 2024, 90), b = title(2, "movie", 2026, 10), c = title(3, "tv", 2026, 50),
            dupOfA = title(1, "movie", 2024, 90), d = title(4, "tv", 2020, 95);
        List<Title> merged = Tabs.merge(Arrays.asList(Arrays.asList(a, b), Arrays.asList(c, dupOfA, d)), 2026);
        List<Integer> ids = new ArrayList<>();
        for (Title title : merged) ids.add(title.id);
        assertEquals(Arrays.asList(3, 2, 4, 1), ids);
    }
}
