package com.gathin.picks;

import org.junit.Test;
import static org.junit.Assert.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import com.gathin.picks.Models.*;

public class WatchProvidersTest {
    private String fixture(String name) throws Exception {
        try (java.io.InputStream in = getClass().getResourceAsStream("/" + name + ".json")) {
            return new String(Objects.requireNonNull(in).readAllBytes(), StandardCharsets.UTF_8);
        }
    }
    private static List<String> keys(List<Option> options) {
        List<String> keys = new ArrayList<>();
        for (Option option : options) keys.add(option.country + "/" + option.service);
        return keys;
    }

    @Test public void providerIdsMapToHouseholdServicesIncludingAdTiersAndChannels() {
        for (int id : new int[]{8, 1796}) assertEquals("netflix", WatchProviders.serviceForId(id));
        for (int id : new int[]{119, 2100}) assertEquals("prime", WatchProviders.serviceForId(id));
        assertEquals("disney", WatchProviders.serviceForId(337));
        for (int id : new int[]{1899, 1825}) assertEquals("hbo", WatchProviders.serviceForId(id));
        for (int id : new int[]{531, 2303, 582}) assertEquals("paramount", WatchProviders.serviceForId(id));
        assertEquals("apple", WatchProviders.serviceForId(350));
        for (int id : new int[]{283, 1968}) assertEquals("crunchyroll", WatchProviders.serviceForId(id));
        assertEquals("", WatchProviders.serviceForId(11));
    }
    @Test public void discoverParameterJoinsEveryIdOfAServiceWithAPipe() {
        assertEquals("8|1796", WatchProviders.idsParam("netflix"));
        assertEquals("531|2303|582", WatchProviders.idsParam("paramount"));
        assertEquals("", WatchProviders.idsParam("mubi"));
        String all = WatchProviders.idsParam(WatchProviders.HOUSEHOLD);
        for (String id : new String[]{"8", "1796", "119", "2100", "337", "1899", "1825", "531", "2303", "582", "350", "283", "1968"}) {
            assertTrue(id, Arrays.asList(all.split("\\|")).contains(id));
        }
    }
    @Test public void onlyFlatrateCountsAndMexicoIsMatchedById() throws Exception {
        List<Option> options = WatchProviders.options(fixture("watch_providers"));
        assertEquals(Arrays.asList("mx/netflix", "us/disney", "us/hbo", "jp/crunchyroll"), keys(options));
        for (Option option : options) assertEquals("", option.link);
    }
    @Test public void mexicoIsPreferredOverVpnCountries() throws Exception {
        Choice choice = Rules.choose(WatchProviders.options(fixture("watch_providers")));
        assertEquals("mx", choice.option.country);
        assertEquals("netflix", choice.option.service);
        assertFalse(choice.vpn());
    }
    @Test public void vpnCountryIsUsedWhenMexicoOnlyRentsAndFollowsConfiguredOrder() throws Exception {
        List<Option> options = WatchProviders.options(fixture("watch_providers_vpn_only"));
        assertEquals(Arrays.asList("ca/prime", "gb/netflix"), keys(options));
        Choice choice = Rules.choose(options);
        assertEquals("ca", choice.option.country);
        assertTrue(choice.vpn());
    }
    @Test public void titleWithoutAnyHouseholdFlatrateHasNoOptions() throws Exception {
        assertTrue(WatchProviders.options("{\"results\":{\"MX\":{\"flatrate\":[{\"provider_id\":11,\"provider_name\":\"MUBI\"}]}}}").isEmpty());
        assertTrue(WatchProviders.options("{\"results\":{}}").isEmpty());
    }
    @Test public void logosComeFromThePrimaryProviderIdOfEachHouseholdService() throws Exception {
        String json = "{\"results\":[{\"provider_id\":1796,\"logo_path\":\"/ads.jpg\"},{\"provider_id\":8,\"logo_path\":\"/n.jpg\"},"
            + "{\"provider_id\":11,\"logo_path\":\"/mubi.jpg\"},{\"provider_id\":337,\"logo_path\":\"/d.jpg\"},"
            + "{\"provider_id\":119,\"logo_path\":null},{\"provider_id\":2100,\"logo_path\":\"/chan.jpg\"}]}";
        Map<String, String> logos = WatchProviders.logos(json);
        assertEquals("https://image.tmdb.org/t/p/w92/n.jpg", logos.get("netflix"));
        assertEquals("https://image.tmdb.org/t/p/w92/d.jpg", logos.get("disney"));
        assertEquals("https://image.tmdb.org/t/p/w92/chan.jpg", logos.get("prime"));
        assertEquals(2 + 1, logos.size());
    }
}
