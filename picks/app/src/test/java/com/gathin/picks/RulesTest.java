package com.gathin.picks;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;
import com.gathin.picks.Models.*;

public class RulesTest {
    private Option option(String country, String service) {
        return new Option(country, service, "https://example.com/watch");
    }
    private Anime anime(String source, int rank, String name, String... aliases) {
        return new Anime(source, rank, name, "", "", Arrays.asList(aliases));
    }
    @Test public void mexicoPreferredOverVpnEvenWhenListedLast() {
        Choice choice = Rules.choose(Arrays.asList(option("us", "netflix"), option("mx", "prime")));
        assertNotNull(choice);
        assertEquals("prime", choice.option.service);
        assertEquals("Disponible aquí", choice.label());
        assertFalse(choice.vpn());
    }
    @Test public void vpnUsesConfiguredCountryOrderAndSpanishName() {
        Choice choice = Rules.choose(Arrays.asList(option("jp", "netflix"), option("ca", "disney")));
        assertNotNull(choice);
        assertEquals("ca", choice.option.country);
        assertEquals("Vía VPN: Canadá", choice.label());
    }
    @Test public void nonHouseholdAndUnconfiguredCountriesExcluded() {
        assertNull(Rules.choose(Arrays.asList(option("mx", "mubi"), option("fr", "netflix"))));
    }
    @Test public void nothingExcluded() { assertNull(Rules.choose(Collections.emptyList())); }
    @Test public void normalizeCasePunctuationAccentsAndUnicode() {
        assertEquals("shingekinokyojin", Rules.normalize(" Shingeki: no Kyojin! "));
        assertEquals(Rules.normalize("POKÉMON"), Rules.normalize("pokemon"));
        assertNotEquals(Rules.normalize("進撃"), Rules.normalize("鬼滅"));
    }
    @Test public void mergeRomajiEnglishAliasesRankBySourceCountThenBestRank() {
        List<Anime> merged = Rules.merge(Arrays.asList(
            anime("jikan", 8, "Shingeki no Kyojin", "Attack on Titan"),
            anime("kitsu", 5, "ATTACK ON TITAN!"),
            anime("anilist", 3, "Shingeki-no-Kyojin"),
            anime("jikan", 1, "Solo"), anime("kitsu", 2, "Duo"), anime("anilist", 4, "Duo")));
        assertEquals(3, merged.size());
        assertEquals("Shingeki no Kyojin", merged.get(0).name);
        assertEquals("Duo", merged.get(1).name);
        assertEquals("Solo", merged.get(2).name);
    }
    @Test public void repeatedSourceDoesNotInflateConsensus() {
        List<Anime> merged = Rules.merge(Arrays.asList(anime("jikan", 1, "Solo"),
            anime("jikan", 2, "Solo"), anime("kitsu", 3, "Duo"), anime("anilist", 4, "Duo")));
        assertEquals(2, merged.size());
        assertEquals("Duo", merged.get(0).name);
    }
    @Test public void mergeHandlesBridgeAliasTransitively() {
        List<Anime> merged = Rules.merge(Arrays.asList(anime("jikan", 1, "A"),
            anime("kitsu", 2, "B"), anime("anilist", 3, "A", "B")));
        assertEquals(1, merged.size());
    }
    @Test public void refreshedCardContentIncludesAvailabilityAndClickTarget() {
        Title title = new Title(1, "tv", "Show", "poster", "", 1);
        Card old = new Card(title, new Choice(new Option("us", "netflix", "https://example.com/us")), "same-rating");
        Card home = new Card(title, new Choice(new Option("mx", "netflix", "https://example.com/mx")), "same-rating");
        Card newLink = new Card(title, new Choice(new Option("us", "netflix", "https://example.com/new")), "same-rating");
        Card newService = new Card(title, new Choice(new Option("us", "prime", "https://example.com/us")), "same-rating");
        assertFalse(old.sameContent(home));
        assertFalse(old.sameContent(newLink));
        assertFalse(old.sameContent(newService));
        assertTrue(old.sameContent(new Card(title, old.choice, "same-rating")));
    }
}
