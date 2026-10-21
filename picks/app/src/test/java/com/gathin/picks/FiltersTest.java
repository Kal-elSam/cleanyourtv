package com.gathin.picks;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;
import com.gathin.picks.Models.*;

public class FiltersTest {
    private static final int NOW = 2026;

    private static Card card(int id, String type, int year, int genre, Option... options) {
        Title title = new Title(id, type, "T" + id, "", "", 1, year, Collections.singletonList(genre));
        List<Option> all = Arrays.asList(options);
        return new Card(title, Rules.choose(all), "", all);
    }
    private static Option mx(String service) { return new Option("mx", service, ""); }
    private static Option us(String service) { return new Option("us", service, ""); }
    private static List<Integer> ids(List<Card> cards) {
        List<Integer> ids = new ArrayList<>();
        for (Card card : cards) ids.add(card.title.id);
        return ids;
    }

    @Test public void defaultYearIsCurrentAndKeepsOnlyThisYearWithUnknownYearHidden() {
        List<Card> cards = Arrays.asList(card(1, "tv", 2026, 18, mx("netflix")), card(2, "tv", 2025, 18, mx("netflix")),
            card(3, "tv", 0, 18, mx("netflix")));
        assertEquals(Arrays.asList(1), ids(new Filters().apply(cards, NOW)));
    }
    @Test public void lastTwoYearsKeepsCurrentAndPreviousYear() {
        List<Card> cards = Arrays.asList(card(1, "tv", 2026, 18, mx("netflix")), card(2, "tv", 2025, 18, mx("netflix")),
            card(3, "tv", 2024, 18, mx("netflix")));
        Filters filters = new Filters();
        filters.year = Filters.YEAR_LAST2;
        assertEquals(Arrays.asList(1, 2), ids(filters.apply(cards, NOW)));
    }
    @Test public void allYearsKeepsUnknownYearAndRanksCurrentYearFirstStably() {
        List<Card> cards = Arrays.asList(card(1, "tv", 2020, 18, mx("netflix")), card(2, "tv", 2026, 18, mx("netflix")),
            card(3, "tv", 0, 18, mx("netflix")), card(4, "tv", 2026, 18, mx("netflix")));
        Filters filters = new Filters();
        filters.year = Filters.YEAR_ALL;
        assertEquals(Arrays.asList(2, 4, 1, 3), ids(filters.apply(cards, NOW)));
    }
    @Test public void typeFilterSeparatesMoviesSeriesAndAnime() {
        List<Card> cards = Arrays.asList(card(1, "movie", 2026, 18, mx("netflix")), card(2, "tv", 2026, 18, mx("netflix")),
            card(3, "tv", 2026, 16, mx("netflix")), card(4, "movie", 2026, 16, mx("netflix")));
        Filters filters = new Filters();
        filters.type = Filters.TYPE_MOVIES;
        assertEquals(Arrays.asList(1, 4), ids(filters.apply(cards, NOW)));
        filters.type = Filters.TYPE_SERIES;
        assertEquals(Arrays.asList(2), ids(filters.apply(cards, NOW)));
        filters.type = Filters.TYPE_ANIME;
        assertEquals(Arrays.asList(3), ids(filters.apply(cards, NOW)));
    }
    @Test public void serviceFilterKeepsTitlesOnSelectedServicesAndRechoosesTheService() {
        List<Card> cards = Arrays.asList(card(1, "tv", 2026, 18, mx("netflix"), mx("disney")), card(2, "tv", 2026, 18, mx("prime")));
        Filters filters = new Filters();
        filters.services.add("disney");
        List<Card> result = filters.apply(cards, NOW);
        assertEquals(Arrays.asList(1), ids(result));
        assertEquals("disney", result.get(0).choice.option.service);
    }
    @Test public void onlyHereExcludesVpnOnlyTitles() {
        List<Card> cards = Arrays.asList(card(1, "tv", 2026, 18, us("netflix")), card(2, "tv", 2026, 18, mx("netflix"), us("disney")));
        Filters filters = new Filters();
        assertEquals(Arrays.asList(1, 2), ids(filters.apply(cards, NOW)));
        filters.includeVpn = false;
        assertEquals(Arrays.asList(2), ids(filters.apply(cards, NOW)));
    }
    @Test public void genreFilterKeepsOnlyTitlesWithThatGenre() {
        List<Card> cards = Arrays.asList(card(1, "tv", 2026, 18, mx("netflix")), card(2, "tv", 2026, 35, mx("netflix")));
        Filters filters = new Filters();
        filters.genre = 35;
        assertEquals(Arrays.asList(2), ids(filters.apply(cards, NOW)));
    }
}
