package com.gathin.picks;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;
import com.gathin.picks.Models.*;

public class FormatTest {
    private static Title title(int year, double rating, String score, Integer... genres) {
        return new Title(1, "movie", "T", "", score, 1, year, Arrays.asList(genres), rating, "", "");
    }
    private static final Map<Integer, String> NAMES = new HashMap<>();
    static { NAMES.put(18, "Drama"); NAMES.put(53, "Thriller"); NAMES.put(35, "Comedia"); NAMES.put(80, "Crimen"); }

    @Test public void metaLineJoinsYearGenresAndOmdbRatings() {
        assertEquals("2026 · Drama, Thriller · ★ IMDb 7.8 · RT 92%",
            Format.metaLine(title(2026, 7.8, "TMDB 7.8", 18, 53), NAMES, "★ IMDb 7.8 · RT 92%"));
    }
    @Test public void metaLineFallsBackToTmdbScoreAndSkipsMissingParts() {
        assertEquals("2026 · Drama · ★ TMDB 7.8", Format.metaLine(title(2026, 7.8, "TMDB 7.8", 18, 999), NAMES, ""));
        assertEquals("Drama", Format.metaLine(title(0, 0, "", 18), NAMES, ""));
        assertEquals("", Format.metaLine(title(0, 0, ""), NAMES, ""));
    }
    @Test public void metaLineShowsAtMostThreeGenres() {
        assertEquals("Drama, Thriller, Comedia", Format.metaLine(title(0, 0, "", 18, 53, 35, 80), NAMES, ""));
    }
    @Test public void cardRatingPrefersOmdbThenTmdb() {
        assertEquals("★ IMDb 8.1", Format.cardRating(title(2026, 7, "TMDB 7.0"), "★ IMDb 8.1"));
        assertEquals("★ TMDB 7.0", Format.cardRating(title(2026, 7, "TMDB 7.0"), ""));
        assertEquals("", Format.cardRating(title(2026, 0, ""), ""));
    }
    @Test public void badgeTextMatchesTheHeroSpec() {
        Card here = new Card(title(2026, 1, ""), new Choice(new Option("mx", "netflix", "")), "");
        Card vpn = new Card(title(2026, 1, ""), new Choice(new Option("us", "netflix", "")), "");
        assertEquals("Disponible aquí", Format.badge(here.choice));
        assertEquals("Vía VPN · Estados Unidos", Format.badge(vpn.choice));
    }
}
