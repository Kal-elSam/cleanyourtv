package com.gathin.picks;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class AppLinkTest {
    @Test public void crunchyrollSeriesLinkUsesTheAppScheme() {
        assertEquals("crunchyroll://series/G3KHEVDJ7",
            Rules.appLink("crunchyroll", "https://www.crunchyroll.com/series/G3KHEVDJ7/the-apothecary-diaries"));
    }

    @Test public void crunchyrollLinkWithoutSlugAlsoConverts() {
        assertEquals("crunchyroll://series/G3KHEVDJ7", Rules.appLink("crunchyroll", "https://www.crunchyroll.com/series/G3KHEVDJ7"));
    }

    @Test public void unknownCrunchyrollPathIsLeftAlone() {
        String link = "https://www.crunchyroll.com/watch/GX9UQE1D9/episode";
        assertEquals(link, Rules.appLink("crunchyroll", link));
    }

    @Test public void otherServicesKeepTheirWebLink() {
        String link = "https://www.netflix.com/title/81712068";
        assertEquals(link, Rules.appLink("netflix", link));
    }
}
