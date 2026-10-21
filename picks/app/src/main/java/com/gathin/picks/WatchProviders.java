package com.gathin.picks;

import java.util.*;
import org.json.*;
import com.gathin.picks.Models.Option;

/** TMDB watch-provider knowledge: which provider ids are the household services, and what a title offers. */
public final class WatchProviders {
    private WatchProviders() {}

    /** Pseudo service meaning "any household service" in a discover query. */
    public static final String HOUSEHOLD = "household";

    // Mexico ids per service, including ad tiers and Prime/Apple/Paramount channels.
    private static final Map<String, int[]> IDS = new LinkedHashMap<>();
    static {
        IDS.put("netflix", new int[]{8, 1796});
        IDS.put("prime", new int[]{119, 2100});
        IDS.put("disney", new int[]{337});
        IDS.put("hbo", new int[]{1899, 1825});
        IDS.put("apple", new int[]{350});
        IDS.put("paramount", new int[]{531, 2303, 582});
        IDS.put("crunchyroll", new int[]{283, 1968});
    }

    /** The household service a provider id belongs to, or "" when it is not one of ours. */
    public static String serviceForId(int providerId) {
        for (Map.Entry<String, int[]> entry : IDS.entrySet()) {
            for (int id : entry.getValue()) if (id == providerId) return entry.getKey();
        }
        return "";
    }

    /** Pipe-joined ids for TMDB's with_watch_providers (an OR); "" for an unknown service. */
    public static String idsParam(String service) {
        List<String> ids = new ArrayList<>();
        for (Map.Entry<String, int[]> entry : IDS.entrySet()) {
            if (!service.equals(HOUSEHOLD) && !entry.getKey().equals(service)) continue;
            for (int id : entry.getValue()) ids.add(Integer.toString(id));
        }
        return String.join("|", ids);
    }

    /**
     * Flatrate offers in Mexico first, then the VPN countries in their configured order. Mexico is matched by
     * provider id (name as a fallback for ids not listed yet); other countries by provider name.
     */
    public static List<Option> options(String json) throws JSONException {
        JSONObject countries = new JSONObject(json).getJSONObject("results");
        List<String> order = new ArrayList<>();
        order.add("mx");
        order.addAll(Rules.VPN_COUNTRIES);
        List<Option> options = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String country : order) {
            JSONObject offers = countries.optJSONObject(country.toUpperCase(Locale.ROOT));
            JSONArray flatrate = offers == null ? null : offers.optJSONArray("flatrate");
            if (flatrate == null) continue;
            for (int i = 0; i < flatrate.length(); i++) {
                JSONObject provider = flatrate.optJSONObject(i);
                if (provider == null) continue;
                String service = "";
                if (country.equals("mx")) service = serviceForId(provider.optInt("provider_id", 0));
                if (service.isEmpty()) service = Rules.providerService(provider.optString("provider_name", ""));
                if (!service.isEmpty() && seen.add(country + "/" + service)) options.add(new Option(country, service, ""));
            }
        }
        return options;
    }

    /** Service key to provider logo URL (92 px) from a /watch/providers list; the primary id's logo wins. */
    public static Map<String, String> logos(String json) throws JSONException {
        JSONArray results = new JSONObject(json).getJSONArray("results");
        Map<String, String> logos = new LinkedHashMap<>();
        Map<String, Integer> rank = new HashMap<>();
        for (int i = 0; i < results.length(); i++) {
            JSONObject provider = results.optJSONObject(i);
            if (provider == null || provider.isNull("logo_path")) continue;
            String path = provider.optString("logo_path", "");
            int id = provider.optInt("provider_id", 0);
            String service = serviceForId(id);
            if (path.isEmpty() || service.isEmpty()) continue;
            int position = 0;
            int[] ids = IDS.get(service);
            for (int j = 0; j < ids.length; j++) if (ids[j] == id) position = j;
            if (!rank.containsKey(service) || position < rank.get(service)) {
                rank.put(service, position);
                logos.put(service, Models.Title.IMAGE_BASE + "w92" + path);
            }
        }
        return logos;
    }
}
