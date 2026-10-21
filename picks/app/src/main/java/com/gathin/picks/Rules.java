package com.gathin.picks;

import java.text.Normalizer;
import java.util.*;
import com.gathin.picks.Models.*;

public final class Rules {
    private Rules() {}
    public static final List<String> SERVICES = Collections.unmodifiableList(Arrays.asList(
        "netflix", "prime", "disney", "hbo", "apple", "paramount", "crunchyroll"));
    public static final List<String> VPN_COUNTRIES = Collections.unmodifiableList(Arrays.asList("us", "ca", "gb", "es", "jp"));

    public static String normalize(String title) {
        return Normalizer.normalize(title == null ? "" : title, Normalizer.Form.NFD)
            .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    public static Choice choose(List<Option> options) {
        List<String> countries = new ArrayList<>();
        countries.add("mx");
        countries.addAll(VPN_COUNTRIES);
        for (String country : countries) {
            for (String service : SERVICES) {
                for (Option option : options) {
                    if (country.equals(option.country) && service.equals(option.service)) return new Choice(option);
                }
            }
        }
        return null;
    }

    private static Set<String> aliases(Anime anime) {
        Set<String> names = new HashSet<>();
        names.add(normalize(anime.name));
        for (String alias : anime.aliases) names.add(normalize(alias));
        names.remove("");
        return names;
    }

    private static final class Group {
        final List<Anime> entries = new ArrayList<>();
        final Set<String> names = new HashSet<>();
        int sources() {
            Set<String> sources = new HashSet<>();
            for (Anime entry : entries) sources.add(entry.source);
            return sources.size();
        }
        int rank() {
            int rank = Integer.MAX_VALUE;
            for (Anime entry : entries) rank = Math.min(rank, entry.rank);
            return rank;
        }
    }

    public static List<Anime> merge(List<Anime> entries) {
        List<Group> groups = new ArrayList<>();
        for (Anime anime : entries) {
            Set<String> names = aliases(anime);
            if (names.isEmpty()) continue;
            Group target = new Group();
            target.entries.add(anime);
            target.names.addAll(names);
            // Merge every intersecting group, including aliases bridged by a third source.
            boolean changed;
            do {
                changed = false;
                Iterator<Group> it = groups.iterator();
                while (it.hasNext()) {
                    Group group = it.next();
                    if (!Collections.disjoint(target.names, group.names)) {
                        target.entries.addAll(group.entries);
                        target.names.addAll(group.names);
                        it.remove();
                        changed = true;
                    }
                }
            } while (changed);
            groups.add(target);
        }
        groups.sort(Comparator.comparingInt(Group::sources).reversed().thenComparingInt(Group::rank)
            .thenComparing(group -> group.names.stream().sorted().findFirst().orElse("")));
        List<Anime> result = new ArrayList<>();
        for (Group group : groups) {
            // Keep source input order for stable display names and source-specific ratings.
            Anime first = null;
            for (Anime entry : entries) if (group.entries.contains(entry)) { first = entry; break; }
            if (first != null) {
                List<String> names = new ArrayList<>();
                for (Anime entry : group.entries) { names.add(entry.name); names.addAll(entry.aliases); }
                result.add(new Anime(first.source, group.rank(), first.name, first.poster, first.score, names));
            }
        }
        return result;
    }

    public static String countryName(String country) {
        switch (country) {
            case "mx": return "México";
            case "us": return "Estados Unidos";
            case "ca": return "Canadá";
            case "gb": return "Reino Unido";
            case "es": return "España";
            case "jp": return "Japón";
            default: return country.toUpperCase(Locale.ROOT);
        }
    }

    public static String serviceName(String service) {
        switch (service) {
            case "prime": return "Prime Video";
            case "disney": return "Disney+";
            case "hbo": return "HBO Max";
            case "apple": return "Apple TV+";
            case "paramount": return "Paramount+";
            case "crunchyroll": return "Crunchyroll";
            default: return "Netflix";
        }
    }

    /**
     * The link to hand the service's TV app. Crunchyroll's TV app only answers its own crunchyroll:// scheme,
     * so a web series link becomes crunchyroll://series/<id>; anything else is returned unchanged.
     */
    public static String appLink(String service, String link) {
        if ("crunchyroll".equals(service)) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^https://(?:www\\.)?crunchyroll\\.com/series/([A-Za-z0-9]+)(?:/.*)?$").matcher(link);
            if (m.matches()) return "crunchyroll://series/" + m.group(1);
        }
        return link;
    }

    /**
     * The deep link Streaming Availability found for exactly the chosen service and country, or "" so the caller
     * launches the service app instead.
     */
    public static String linkFor(List<Option> found, Option chosen) {
        if (found == null) return "";
        for (Option option : found) {
            if (option.country.equals(chosen.country) && option.service.equals(chosen.service) && !option.link.isEmpty()) {
                return option.link;
            }
        }
        return "";
    }

    /** Brand colour (ARGB) used for glows, badges and chip dots. */
    public static int serviceColor(String service) {
        switch (service) {
            case "prime": return 0xFF00A8E1;
            case "disney": return 0xFF0E9FBF;
            case "hbo": return 0xFF7B3FE4;
            case "apple": return 0xFF9AA0A6;
            case "paramount": return 0xFF0064FF;
            case "crunchyroll": return 0xFFF47521;
            default: return 0xFFE50914;
        }
    }

    /** One to three characters standing in for a service logo on small badges. */
    public static String serviceShort(String service) {
        switch (service) {
            case "prime": return "P";
            case "disney": return "D+";
            case "hbo": return "M";
            case "apple": return "tv+";
            case "paramount": return "P+";
            case "crunchyroll": return "CR";
            default: return "N";
        }
    }

    public static String servicePackage(String service) {
        switch (service) {
            case "netflix": return "com.netflix.ninja";
            case "prime": return "com.amazon.amazonvideo.livingroom";
            case "disney": return "com.disney.disneyplus";
            case "hbo": return "com.wbd.stream";
            case "apple": return "com.apple.atve.sony.appletv";
            case "paramount": return "com.cbs.ca";
            case "crunchyroll": return "com.crunchyroll.crunchyroid";
            default: return "";
        }
    }

    public static String providerService(String name) {
        String n = normalize(name);
        // Subscription variants (e.g. Netflix Standard with Ads) belong to the same household service.
        if (n.startsWith("netflix")) return "netflix";
        if (n.equals("amazonprimevideo") || n.equals("primevideo")) return "prime";
        if (n.equals("disneyplus") || n.equals("disney")) return "disney";
        if (n.equals("hbomax") || n.equals("max") || n.equals("hbo")) return "hbo";
        if (n.equals("appletvplus") || n.equals("appletv")) return "apple";
        if (n.equals("paramountplus") || n.equals("paramount")) return "paramount";
        if (n.equals("crunchyroll")) return "crunchyroll";
        return "";
    }
}
