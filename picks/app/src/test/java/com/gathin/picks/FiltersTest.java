package com.gathin.picks;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;
import com.gathin.picks.Models.*;

public class FiltersTest {
    private static final int NOW = 2026;

    private static Card card(int id, int year, int genre, double rating, Option... options) {
        Title title = new Title(id, "tv", "T" + id, "", "", 1, year, Collections.singletonList(genre), rating, "", "");
        List<Option> all = Arrays.asList(options);
        return new Card(title, Rules.choose(all), "", all);
    }
    private static Card card(int id, int year, int genre, Option... options) { return card(id, year, genre, 5, options); }
    private static Option mx(String service) { return new Option("mx", service, ""); }
    private static Option us(String service) { return new Option("us", service, ""); }
    private static List<Integer> ids(List<Card> cards) {
        List<Integer> ids = new ArrayList<>();
        for (Card card : cards) ids.add(card.title.id);
        return ids;
    }

    @Test public void defaultsAreCurrentYearOnlyAndOnlyWhatPlaysHereWithoutVpn() {
        Filters filters = new Filters();
        assertFalse(filters.vpn);
        assertEquals(Arrays.asList(1), ids(filters.apply(Arrays.asList(card(1, 2026, 18, mx("netflix")),
            card(2, 2026, 18, us("netflix"))), NOW)));
        assertEquals(new TreeSet<>(Collections.singleton(Filters.YEAR_CURRENT)), filters.years);
        assertTrue(filters.here);
        assertEquals(0, filters.minRating);
        List<Card> cards = Arrays.asList(card(1, 2026, 18, mx("netflix")), card(2, 2025, 18, mx("netflix")),
            card(3, 0, 18, mx("netflix")));
        assertEquals(Arrays.asList(1), ids(filters.apply(cards, NOW)));
    }
    @Test public void yearsAreMultiSelectAndOlderIncludesUnknownYear() {
        List<Card> cards = Arrays.asList(card(1, 2026, 18, mx("netflix")), card(2, 2025, 18, mx("netflix")),
            card(3, 2024, 18, mx("netflix")), card(4, 0, 18, mx("netflix")));
        Filters filters = new Filters();
        filters.years.clear();
        filters.years.add(Filters.YEAR_CURRENT);
        filters.years.add(Filters.YEAR_PREVIOUS);
        assertEquals(Arrays.asList(1, 2), ids(filters.apply(cards, NOW)));
        filters.years.clear();
        filters.years.add(Filters.YEAR_OLDER);
        assertEquals(Arrays.asList(3, 4), ids(filters.apply(cards, NOW)));
        filters.years.clear();
        assertEquals(Arrays.asList(1, 2, 3, 4), ids(filters.apply(cards, NOW)));
    }
    @Test public void currentYearTitlesRankFirstAndOthersKeepSourceOrder() {
        List<Card> cards = Arrays.asList(card(1, 2020, 18, mx("netflix")), card(2, 2026, 18, mx("netflix")),
            card(3, 0, 18, mx("netflix")), card(4, 2026, 18, mx("netflix")));
        Filters filters = Filters.cleared();
        assertEquals(Arrays.asList(2, 4, 1, 3), ids(filters.apply(cards, NOW)));
    }
    @Test public void servicesAreMultiSelectAndRechooseTheService() {
        List<Card> cards = Arrays.asList(card(1, 2026, 18, mx("netflix"), mx("disney")), card(2, 2026, 18, mx("prime")),
            card(3, 2026, 18, mx("hbo")));
        Filters filters = new Filters();
        filters.services.add("disney");
        filters.services.add("hbo");
        List<Card> result = filters.apply(cards, NOW);
        assertEquals(Arrays.asList(1, 3), ids(result));
        assertEquals("disney", result.get(0).choice.option.service);
    }
    @Test public void availabilityHereAndVpnToggleIndependently() {
        List<Card> cards = Arrays.asList(card(1, 2026, 18, us("netflix")), card(2, 2026, 18, mx("netflix"), us("disney")));
        Filters filters = new Filters();
        assertEquals(Arrays.asList(2), ids(filters.apply(cards, NOW)));
        filters.vpn = true;
        assertEquals(Arrays.asList(1, 2), ids(filters.apply(cards, NOW)));
        filters.here = false;
        List<Card> vpnOnly = filters.apply(cards, NOW);
        assertEquals(Arrays.asList(1, 2), ids(vpnOnly));
        assertEquals("us", vpnOnly.get(1).choice.option.country);
    }
    @Test public void previousVersionSavedFiltersWithVpnOnResetToTheNewDefaults() {
        Filters decoded = Filters.decode("v2|0,1|18||1|1|7");
        assertEquals(new TreeSet<>(Collections.singleton(Filters.YEAR_CURRENT)), decoded.years);
        assertFalse(decoded.vpn);
        assertEquals(0, decoded.minRating);
    }
    @Test public void onlyUntouchedDefaultsCountAsDefault() {
        assertTrue(new Filters().isDefault());
        assertTrue(Filters.decode(new Filters().encode()).isDefault());
        Filters changed = new Filters();
        changed.minRating = 7;
        assertFalse(changed.isDefault());
        assertFalse(Filters.cleared().isDefault());
    }
    @Test public void clearedKeepsVpnOff() { assertFalse(Filters.cleared().vpn); }
    @Test public void bothAvailabilitiesOffBehavesAsBothOn() {
        Filters filters = new Filters();
        filters.here = false;
        filters.vpn = false;
        assertEquals(Arrays.asList(1, 2), ids(filters.apply(Arrays.asList(card(1, 2026, 18, us("netflix")),
            card(2, 2026, 18, mx("netflix"))), NOW)));
    }
    @Test public void genresAreMultiSelectAndMatchAnyOfThem() {
        List<Card> cards = Arrays.asList(card(1, 2026, 18, mx("netflix")), card(2, 2026, 35, mx("netflix")),
            card(3, 2026, 80, mx("netflix")));
        Filters filters = new Filters();
        filters.genres.add(35);
        filters.genres.add(80);
        assertEquals(Arrays.asList(2, 3), ids(filters.apply(cards, NOW)));
    }
    @Test public void minimumRatingKeepsTitlesAtOrAboveTheThreshold() {
        List<Card> cards = Arrays.asList(card(1, 2026, 18, 6.9, mx("netflix")), card(2, 2026, 18, 7.0, mx("netflix")),
            card(3, 2026, 18, 8.4, mx("netflix")));
        Filters filters = new Filters();
        filters.minRating = 7;
        assertEquals(Arrays.asList(2, 3), ids(filters.apply(cards, NOW)));
        filters.minRating = 8;
        assertEquals(Arrays.asList(3), ids(filters.apply(cards, NOW)));
    }
    @Test public void summaryListsYearServicesGenresAndRating() {
        Filters filters = new Filters();
        filters.services.add("netflix");
        filters.services.add("disney");
        filters.genres.add(18);
        filters.minRating = 7;
        Map<Integer, String> names = Collections.singletonMap(18, "Drama");
        assertEquals("2026 · Netflix, Disney+ · Drama · 7+", filters.summary(NOW, names));
    }
    @Test public void summaryCoversYearsAvailabilityAndEmptyState() {
        Filters filters = new Filters();
        filters.years.add(Filters.YEAR_PREVIOUS);
        assertEquals("2026, 2025", filters.summary(NOW, Collections.emptyMap()));
        filters.vpn = true;
        assertEquals("2026, 2025 · Aquí y con VPN", filters.summary(NOW, Collections.emptyMap()));
        filters.years.clear();
        filters.years.add(Filters.YEAR_OLDER);
        filters.vpn = true;
        filters.here = false;
        assertEquals("Anteriores · Solo con VPN", filters.summary(NOW, Collections.emptyMap()));
        assertEquals("Sin filtros", Filters.cleared().summary(NOW, Collections.emptyMap()));
    }
    @Test public void encodingRoundTripsEveryField() {
        Filters filters = new Filters();
        filters.years.add(Filters.YEAR_OLDER);
        filters.services.add("hbo");
        filters.services.add("apple");
        filters.genres.add(16);
        filters.genres.add(35);
        filters.here = false;
        filters.vpn = true;
        filters.minRating = 8;
        Filters decoded = Filters.decode(filters.encode());
        assertEquals(filters.years, decoded.years);
        assertEquals(filters.services, decoded.services);
        assertEquals(filters.genres, decoded.genres);
        assertFalse(decoded.here);
        assertTrue(decoded.vpn);
        assertEquals(8, decoded.minRating);
    }
    @Test public void legacyOrDamagedStoredFiltersResetToDefaults() {
        for (String stored : new String[]{null, "", "1;0;1;0;netflix", "v2|x|y", "v2|0|0||1|1|0", "v3|9|0|a|1|1|3", "garbage"}) {
            Filters decoded = Filters.decode(stored);
            assertEquals(stored, new TreeSet<>(Collections.singleton(Filters.YEAR_CURRENT)), decoded.years);
            assertTrue(stored, decoded.services.isEmpty());
            assertTrue(stored, decoded.here && !decoded.vpn);
            assertEquals(stored, 0, decoded.minRating);
        }
    }

    private static final List<String> ALL = Rules.SERVICES;

    @Test public void allServicesMeansEveryServiceTileIsChecked() {
        Filters filters = new Filters();
        for (String service : ALL) assertTrue(service, filters.serviceOn(service));
    }
    @Test public void deselectingOneFromAllLeavesTheOthersChecked() {
        Filters filters = new Filters();
        filters.toggleService("hbo");
        assertFalse(filters.serviceOn("hbo"));
        for (String service : ALL) if (!service.equals("hbo")) assertTrue(service, filters.serviceOn(service));
        assertEquals(ALL.size() - 1, filters.services.size());
    }
    @Test public void selectingTheMissingOneGoesBackToAll() {
        Filters filters = new Filters();
        filters.toggleService("hbo");
        filters.toggleService("hbo");
        assertTrue(filters.services.isEmpty());
        assertTrue(filters.serviceOn("hbo"));
    }
    @Test public void deselectingTheLastServiceReselectsEverything() {
        Filters filters = new Filters();
        for (String service : ALL) if (!service.equals("netflix")) filters.toggleService(service);
        assertEquals(new TreeSet<>(Collections.singleton("netflix")), filters.services);
        filters.toggleService("netflix");
        assertTrue(filters.services.isEmpty());
        for (String service : ALL) assertTrue(service, filters.serviceOn(service));
    }
    @Test public void yearsFollowTheSameAllCheckedAndLastOneRules() {
        Filters filters = new Filters();
        assertTrue(filters.yearOn(Filters.YEAR_CURRENT));
        assertFalse(filters.yearOn(Filters.YEAR_OLDER));
        filters.toggleYear(Filters.YEAR_CURRENT);
        assertTrue(filters.years.isEmpty());
        assertTrue(filters.yearOn(Filters.YEAR_OLDER));
        filters.toggleYear(Filters.YEAR_OLDER);
        assertFalse(filters.yearOn(Filters.YEAR_OLDER));
        assertTrue(filters.yearOn(Filters.YEAR_PREVIOUS));
    }
    @Test public void availabilityNeverEndsWithBothOff() {
        Filters filters = new Filters();
        filters.toggleHere();
        assertTrue(filters.here && filters.vpn);
        filters.toggleVpn();
        assertTrue(filters.here && !filters.vpn);
        filters.toggleVpn();
        filters.toggleHere();
        assertTrue(!filters.here && filters.vpn);
        filters.toggleVpn();
        assertTrue(filters.here && filters.vpn);
    }
    @Test public void genreTileTogglesEveryIdOfAMergedGenre() {
        Filters filters = new Filters();
        List<Integer> ids = Arrays.asList(18, 9002);
        assertFalse(filters.genreOn(ids));
        filters.toggleGenre(ids);
        assertTrue(filters.genreOn(ids));
        assertEquals(new TreeSet<>(ids), filters.genres);
        filters.toggleGenre(ids);
        assertTrue(filters.genres.isEmpty());
    }
    @Test public void decodingAllServicesStoresThemAsAll() {
        Filters filters = new Filters();
        filters.services.addAll(ALL);
        assertTrue(Filters.decode(filters.encode()).services.isEmpty());
    }
    @Test public void resetRestoresTheDefaultsInPlace() {
        Filters filters = new Filters();
        filters.toggleService("hbo");
        filters.years.clear();
        filters.genres.add(18);
        filters.vpn = true;
        filters.here = false;
        filters.minRating = 8;
        filters.reset();
        assertTrue(filters.isDefault());
        assertEquals(new TreeSet<>(Collections.singleton(Filters.YEAR_CURRENT)), filters.years);
        assertTrue(filters.here && !filters.vpn);
        assertTrue(filters.services.isEmpty() && filters.genres.isEmpty());
        assertEquals(0, filters.minRating);
    }
    @Test public void categoryValuesSummarizeEachChoice() {
        Map<Integer, String> names = new HashMap<>();
        names.put(18, "Drama");
        names.put(35, "Comedia");
        names.put(80, "Crimen");
        Filters filters = new Filters();
        assertEquals("Todos", filters.value(Filters.CAT_SERVICES, NOW, names));
        assertEquals("2026", filters.value(Filters.CAT_YEAR, NOW, names));
        assertEquals("Solo aquí", filters.value(Filters.CAT_AVAILABILITY, NOW, names));
        assertEquals("Todas", filters.value(Filters.CAT_RATING, NOW, names));
        assertEquals("Todos", filters.value(Filters.CAT_GENRES, NOW, names));
        filters.services.addAll(Arrays.asList("netflix", "hbo", "apple", "paramount"));
        assertEquals("Netflix, Max +2", filters.value(Filters.CAT_SERVICES, NOW, names));
        filters.services.clear();
        filters.services.addAll(Arrays.asList("netflix", "hbo"));
        assertEquals("Netflix, Max", filters.value(Filters.CAT_SERVICES, NOW, names));
        filters.years.add(Filters.YEAR_PREVIOUS);
        assertEquals("2026, 2025", filters.value(Filters.CAT_YEAR, NOW, names));
        filters.years.clear();
        assertEquals("Todos", filters.value(Filters.CAT_YEAR, NOW, names));
        filters.vpn = true;
        assertEquals("Aquí y con VPN", filters.value(Filters.CAT_AVAILABILITY, NOW, names));
        filters.here = false;
        assertEquals("Solo con VPN", filters.value(Filters.CAT_AVAILABILITY, NOW, names));
        filters.minRating = 7;
        assertEquals("7+", filters.value(Filters.CAT_RATING, NOW, names));
        filters.genres.addAll(Arrays.asList(18, 35));
        assertEquals("Drama, Comedia", filters.value(Filters.CAT_GENRES, NOW, names));
        filters.genres.add(80);
        assertEquals("Drama, Comedia +1", filters.value(Filters.CAT_GENRES, NOW, names));
    }
}
