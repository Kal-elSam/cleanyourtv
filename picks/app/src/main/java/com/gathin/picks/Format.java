package com.gathin.picks;

import java.util.*;
import com.gathin.picks.Models.*;

/** On-screen text built from model data; Spanish, no Android types. */
public final class Format {
    private Format() {}

    /** "2026 · Drama, Thriller · ★ IMDb 7.8 · RT 92%": year, up to three known genres, then the rating line. */
    public static String metaLine(Title title, Map<Integer, String> genreNames, String omdb) {
        List<String> parts = new ArrayList<>();
        if (title.year > 0) parts.add(Integer.toString(title.year));
        List<String> genres = new ArrayList<>();
        for (int id : title.genres) {
            String name = genreNames.get(id);
            if (name != null && genres.size() < 3) genres.add(name);
        }
        if (!genres.isEmpty()) parts.add(String.join(", ", genres));
        String rating = cardRating(title, omdb);
        if (!rating.isEmpty()) parts.add(rating);
        return String.join(" · ", parts);
    }

    /** OMDb's line once it arrived, else the TMDB score every title already has. */
    public static String cardRating(Title title, String omdb) {
        if (!omdb.isEmpty()) return omdb;
        return title.score.isEmpty() ? "" : "★ " + title.score;
    }

    public static String badge(Choice choice) {
        return choice.vpn() ? "Vía VPN · " + Rules.countryName(choice.option.country) : "Disponible aquí";
    }
}
