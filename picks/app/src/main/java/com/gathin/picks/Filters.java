package com.gathin.picks;

import java.util.*;
import com.gathin.picks.Models.*;

/** The user's filter-bar choices and how they narrow and rank already-fetched cards. No Android, no network. */
public final class Filters {
    public static final int TYPE_ALL = 0, TYPE_MOVIES = 1, TYPE_SERIES = 2, TYPE_ANIME = 3;
    public static final int YEAR_CURRENT = 0, YEAR_LAST2 = 1, YEAR_ALL = 2;

    public int type = TYPE_ALL;
    /** Empty means every household service. */
    public final Set<String> services = new TreeSet<>();
    public boolean includeVpn = true;
    public int year = YEAR_CURRENT;
    /** TMDB genre id, 0 means "Todos". */
    public int genre = 0;

    public List<Card> apply(List<Card> cards, int currentYear) {
        List<Card> current = new ArrayList<>(), rest = new ArrayList<>();
        for (Card card : cards) {
            Title title = card.title;
            if (!typeMatches(title) || !yearMatches(title.year, currentYear)) continue;
            if (genre != 0 && !title.genres.contains(genre)) continue;
            Card kept = rechoose(card);
            if (kept == null) continue;
            // Current-year titles lead each row; both groups keep their source order.
            (title.year == currentYear ? current : rest).add(kept);
        }
        current.addAll(rest);
        return current;
    }

    private boolean typeMatches(Title title) {
        switch (type) {
            case TYPE_MOVIES: return title.type.equals("movie");
            case TYPE_SERIES: return title.type.equals("tv") && !title.isAnime();
            case TYPE_ANIME: return title.isAnime();
            default: return true;
        }
    }

    private boolean yearMatches(int titleYear, int currentYear) {
        switch (year) {
            case YEAR_CURRENT: return titleYear == currentYear;
            case YEAR_LAST2: return titleYear == currentYear || titleYear == currentYear - 1;
            default: return true;
        }
    }

    /** Picks the best way to watch among the options the service and VPN filters still allow. */
    private Card rechoose(Card card) {
        List<Option> allowed = new ArrayList<>();
        for (Option option : card.options) {
            if (!includeVpn && !"mx".equals(option.country)) continue;
            if (!services.isEmpty() && !services.contains(option.service)) continue;
            allowed.add(option);
        }
        Choice choice = Rules.choose(allowed);
        if (choice == null) return null;
        return choice.option == card.choice.option ? card : new Card(card.title, choice, card.ratings, card.options);
    }

    /** Compact form for SharedPreferences: type;year;vpn;genre;service,service */
    public String encode() {
        return type + ";" + year + ";" + (includeVpn ? 1 : 0) + ";" + genre + ";" + String.join(",", services);
    }

    /** Unknown or damaged input yields the defaults instead of failing. */
    public static Filters decode(String value) {
        Filters filters = new Filters();
        if (value == null) return filters;
        String[] parts = value.split(";", -1);
        if (parts.length != 5) return filters;
        try {
            int type = Integer.parseInt(parts[0]), year = Integer.parseInt(parts[1]), genre = Integer.parseInt(parts[3]);
            if (type < TYPE_ALL || type > TYPE_ANIME || year < YEAR_CURRENT || year > YEAR_ALL) return filters;
            filters.type = type;
            filters.year = year;
            filters.includeVpn = !parts[2].equals("0");
            filters.genre = Math.max(0, genre);
            for (String service : parts[4].split(",")) if (Rules.SERVICES.contains(service)) filters.services.add(service);
        } catch (NumberFormatException damaged) { return new Filters(); }
        return filters;
    }
}
