package com.gathin.picks;

import java.util.*;
import com.gathin.picks.Models.*;

/** The filter panel's choices and how they narrow and rank already-fetched cards. No Android, no network. */
public final class Filters {
    public static final int YEAR_CURRENT = 0, YEAR_PREVIOUS = 1, YEAR_OLDER = 2;
    private static final String VERSION = "v3";

    /** Every set below is multi-select; an empty set means "no restriction". */
    public final Set<Integer> years = new TreeSet<>(Collections.singleton(YEAR_CURRENT));
    public final Set<String> services = new TreeSet<>();
    /** TMDB genre ids; a title matches when it has any of them. */
    public final Set<Integer> genres = new TreeSet<>();
    /** Availability: in Mexico ("Aquí", on by default) and/or through a VPN country (off by default). Both off behaves as both on. */
    public boolean here = true, vpn = false;
    /** Minimum TMDB vote average: 0 (all), 7 or 8. */
    public int minRating = 0;

    public static final int CAT_SERVICES = 0, CAT_YEAR = 1, CAT_AVAILABILITY = 2, CAT_RATING = 3, CAT_GENRES = 4;
    public static final String[] CATEGORIES = {"Servicios", "Año", "Disponibilidad", "Nota mínima", "Géneros"};

    /** Back to a fresh install's choices, in place so the screen and the rows keep sharing one object. */
    public void reset() {
        years.clear();
        years.add(YEAR_CURRENT);
        services.clear();
        genres.clear();
        here = true;
        vpn = false;
        minRating = 0;
    }

    /** An empty service set means every service, so every service tile shows as checked. */
    public boolean serviceOn(String service) { return services.isEmpty() || services.contains(service); }

    /** Toggles one service; deselecting the last one selects all again, and "all" is stored as the empty set. */
    public void toggleService(String service) {
        Set<String> next = new TreeSet<>(services.isEmpty() ? new TreeSet<>(Rules.SERVICES) : services);
        if (!next.remove(service)) next.add(service);
        services.clear();
        if (next.size() < Rules.SERVICES.size() && !next.isEmpty()) services.addAll(next);
    }

    public boolean yearOn(int bucket) { return years.isEmpty() || years.contains(bucket); }

    public void toggleYear(int bucket) {
        Set<Integer> next = new TreeSet<>(years.isEmpty() ? new TreeSet<>(Arrays.asList(YEAR_CURRENT, YEAR_PREVIOUS, YEAR_OLDER)) : years);
        if (!next.remove(bucket)) next.add(bucket);
        years.clear();
        if (next.size() < 3 && !next.isEmpty()) years.addAll(next);
    }

    /** Aquí and Con VPN: turning off the only active one turns both on rather than showing nothing. */
    public void toggleHere() {
        here = !here;
        if (!here && !vpn) here = vpn = true;
    }

    public void toggleVpn() {
        vpn = !vpn;
        if (!vpn && !here) here = vpn = true;
    }

    public boolean genreOn(Collection<Integer> ids) { return genres.containsAll(ids); }

    public void toggleGenre(Collection<Integer> ids) {
        if (genres.containsAll(ids)) genres.removeAll(ids);
        else genres.addAll(ids);
    }

    /** The short current-value line shown under a category on the filter screen. */
    public String value(int category, int currentYear, Map<Integer, String> genreNames) {
        switch (category) {
            case CAT_SERVICES: {
                List<String> names = new ArrayList<>();
                for (String service : Rules.SERVICES) if (services.contains(service)) names.add(Rules.badgeName(service));
                return names.isEmpty() ? "Todos" : shortList(names);
            }
            case CAT_YEAR: return yearLabels(currentYear).isEmpty() ? "Todos" : String.join(", ", yearLabels(currentYear));
            case CAT_AVAILABILITY:
                if (hereAllowed() && vpnAllowed()) return "Aquí y con VPN";
                return vpnAllowed() ? "Solo con VPN" : "Solo aquí";
            case CAT_RATING: return minRating > 0 ? minRating + "+" : "Todas";
            default: {
                List<String> names = new ArrayList<>();
                for (int id : genres) {
                    String name = genreNames.get(id);
                    if (name != null && !names.contains(name)) names.add(name);
                }
                return names.isEmpty() ? "Todos" : shortList(names);
            }
        }
    }

    private static String shortList(List<String> names) {
        return names.size() <= 2 ? String.join(", ", names) : names.get(0) + ", " + names.get(1) + " +" + (names.size() - 2);
    }

    private List<String> yearLabels(int currentYear) {
        List<String> labels = new ArrayList<>();
        if (years.isEmpty() || years.size() == 3) return labels;
        if (years.contains(YEAR_CURRENT)) labels.add(Integer.toString(currentYear));
        if (years.contains(YEAR_PREVIOUS)) labels.add(Integer.toString(currentYear - 1));
        if (years.contains(YEAR_OLDER)) labels.add("Anteriores");
        return labels;
    }

    /** Nothing selected at all: every year, service, genre and rating. */
    public static Filters cleared() {
        Filters filters = new Filters();
        filters.years.clear();
        return filters;
    }

    /** True while nothing differs from a fresh install, so the screen can skip the summary line. */
    public boolean isDefault() { return encode().equals(new Filters().encode()); }

    public List<Card> apply(List<Card> cards, int currentYear) {
        List<Card> current = new ArrayList<>(), rest = new ArrayList<>();
        for (Card card : cards) {
            Title title = card.title;
            if (!yearMatches(title.year, currentYear) || title.rating < minRating) continue;
            if (!genres.isEmpty() && Collections.disjoint(genres, title.genres)) continue;
            Card kept = rechoose(card);
            if (kept == null) continue;
            // Current-year titles lead each row; both groups keep their source order.
            (title.year == currentYear ? current : rest).add(kept);
        }
        current.addAll(rest);
        return current;
    }

    private boolean yearMatches(int titleYear, int currentYear) {
        if (years.isEmpty()) return true;
        // Upcoming titles count as current; unknown years count as older.
        int bucket = titleYear >= currentYear ? YEAR_CURRENT : titleYear == currentYear - 1 ? YEAR_PREVIOUS : YEAR_OLDER;
        return years.contains(bucket);
    }

    private boolean hereAllowed() { return here || !vpn; }
    private boolean vpnAllowed() { return vpn || !here; }

    /** Picks the best way to watch among the options the service and availability filters still allow. */
    private Card rechoose(Card card) {
        List<Option> allowed = new ArrayList<>();
        for (Option option : card.options) {
            boolean mexico = "mx".equals(option.country);
            if (mexico ? !hereAllowed() : !vpnAllowed()) continue;
            if (!services.isEmpty() && !services.contains(option.service)) continue;
            allowed.add(option);
        }
        Choice choice = Rules.choose(allowed);
        if (choice == null) return null;
        return choice.option == card.choice.option ? card : new Card(card.title, choice, card.ratings, card.options);
    }

    /** One line for under the tabs, e.g. "2026 · Netflix, Disney+ · Drama · 7+". */
    public String summary(int currentYear, Map<Integer, String> genreNames) {
        List<String> parts = new ArrayList<>();
        if (!years.isEmpty() && years.size() < 3) {
            List<String> labels = new ArrayList<>();
            if (years.contains(YEAR_CURRENT)) labels.add(Integer.toString(currentYear));
            if (years.contains(YEAR_PREVIOUS)) labels.add(Integer.toString(currentYear - 1));
            if (years.contains(YEAR_OLDER)) labels.add("Anteriores");
            parts.add(String.join(", ", labels));
        }
        List<String> names = new ArrayList<>();
        for (String service : Rules.SERVICES) if (services.contains(service)) names.add(Rules.serviceName(service));
        if (!names.isEmpty()) parts.add(String.join(", ", names));
        List<String> genreLabels = new ArrayList<>();
        for (int id : genres) {
            String name = genreNames.get(id);
            if (name != null) genreLabels.add(name);
        }
        if (!genreLabels.isEmpty()) parts.add(String.join(", ", genreLabels));
        // "Only here" is the default and needs no mention.
        if (hereAllowed() && vpnAllowed()) parts.add("Aquí y con VPN");
        else if (vpnAllowed()) parts.add("Solo con VPN");
        if (minRating > 0) parts.add(minRating + "+");
        return parts.isEmpty() ? "Sin filtros" : String.join(" · ", parts);
    }

    /** Compact form for SharedPreferences: v3|years|genres|services|here|vpn|minRating */
    public String encode() {
        return String.join("|", VERSION, join(years), join(genres), String.join(",", services),
            here ? "1" : "0", vpn ? "1" : "0", Integer.toString(minRating));
    }

    private static String join(Set<Integer> values) {
        List<String> parts = new ArrayList<>();
        for (int value : values) parts.add(Integer.toString(value));
        return String.join(",", parts);
    }

    /** Unknown, legacy or damaged input yields the defaults instead of failing. */
    public static Filters decode(String value) {
        if (value == null) return new Filters();
        String[] parts = value.split("\\|", -1);
        if (parts.length != 7 || !parts[0].equals(VERSION)) return new Filters();
        try {
            Filters filters = cleared();
            for (int year : ints(parts[1])) {
                if (year < YEAR_CURRENT || year > YEAR_OLDER) return new Filters();
                filters.years.add(year);
            }
            for (int genre : ints(parts[2])) if (genre > 0) filters.genres.add(genre);
            for (String service : parts[3].split(",")) if (Rules.SERVICES.contains(service)) filters.services.add(service);
            if (filters.services.size() == Rules.SERVICES.size()) filters.services.clear();
            if (filters.years.size() == 3) filters.years.clear();
            filters.here = !parts[4].equals("0");
            filters.vpn = !parts[5].equals("0");
            int min = Integer.parseInt(parts[6]);
            if (min != 0 && min != 7 && min != 8) return new Filters();
            filters.minRating = min;
            return filters;
        } catch (NumberFormatException damaged) { return new Filters(); }
    }

    private static List<Integer> ints(String joined) {
        List<Integer> values = new ArrayList<>();
        if (!joined.isEmpty()) for (String part : joined.split(",")) values.add(Integer.parseInt(part));
        return values;
    }
}
