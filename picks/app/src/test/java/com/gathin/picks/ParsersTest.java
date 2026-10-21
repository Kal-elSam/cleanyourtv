package com.gathin.picks;

import org.junit.Test;
import static org.junit.Assert.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import com.gathin.picks.Models.*;

public class ParsersTest {
    private String fixture(String name) throws Exception {
        try (java.io.InputStream in = getClass().getResourceAsStream("/" + name + ".json")) {
            return new String(Objects.requireNonNull(in).readAllBytes(), StandardCharsets.UTF_8);
        }
    }
    @Test public void trendingParsesMovieAndTvButNotPeople() throws Exception {
        List<Title> titles = Parsers.tmdb(fixture("tmdb"), "");
        assertEquals(2, titles.size());
        assertEquals("A Movie", titles.get(0).name);
        assertEquals("movie/101", titles.get(0).key());
        assertEquals("https://image.tmdb.org/t/p/w342/poster.jpg", titles.get(0).poster);
        assertEquals("tv", titles.get(1).type);
        assertEquals("", titles.get(1).poster);
    }
    @Test public void discoverInheritsTypeAndHandlesMissingOptionalFields() throws Exception {
        List<Title> titles = Parsers.tmdb("{\"results\":[{\"id\":9,\"name\":\"Show\"}]}", "tv");
        assertEquals(1, titles.size());
        assertEquals("tv/9", titles.get(0).key());
    }
    @Test public void discoverParsesReleaseYearAndGenresFromFixture() throws Exception {
        List<Title> titles = Parsers.tmdb(fixture("tmdb_asian"), "tv");
        assertEquals(2, titles.size());
        assertEquals(2025, titles.get(0).year);
        assertEquals(Arrays.asList(18, 10749), titles.get(0).genres);
        assertEquals(0, titles.get(1).year);
    }
    @Test public void streamingOptionsUsesCountryMapServiceAndLink() throws Exception {
        List<Option> options = Parsers.availability(fixture("availability"));
        assertEquals(3, options.size());
        Choice choice = Rules.choose(options);
        assertNotNull(choice);
        assertEquals("disney", choice.option.service);
        assertEquals("https://www.disneyplus.com/play/101", choice.option.link);
    }
    @Test public void jikanParsesAliasesPosterAndMalScore() throws Exception {
        Anime item = Parsers.jikan(fixture("jikan")).get(0);
        assertEquals("jikan", item.source);
        assertTrue(item.aliases.contains("Attack on Titan"));
        assertEquals("MAL 8.5", item.score);
        assertEquals(1, item.rank);
    }
    @Test public void kitsuParsesJsonApiAttributes() throws Exception {
        Anime item = Parsers.kitsu(fixture("kitsu")).get(0);
        assertEquals("Shingeki no Kyojin", item.name);
        assertTrue(item.aliases.contains("Attack on Titan"));
        assertEquals("Kitsu 86.50%", item.score);
        assertEquals("https://media.kitsu.app/poster.jpg", item.poster);
    }
    @Test public void anilistParsesTitlesAndScore() throws Exception {
        String json = "{\"data\":{\"Page\":{\"media\":[{\"title\":{\"romaji\":\"Romaji\",\"english\":\"English\"},\"averageScore\":90,\"coverImage\":{\"large\":\"https://example.com/a.jpg\"},\"externalLinks\":[]}]}}}";
        Anime item = Parsers.anilist(json).get(0);
        assertTrue(item.aliases.contains("English"));
        assertEquals("AniList 90%", item.score);
    }
    @Test public void optionalOmdbReadsImdbAndRottenTomatoes() throws Exception {
        assertEquals("★ IMDb 8.2 · RT 93%", Parsers.omdb("{\"imdbRating\":\"8.2\",\"Ratings\":[{\"Source\":\"Rotten Tomatoes\",\"Value\":\"93%\"}]}"));
        assertEquals("", Parsers.omdb("{\"Response\":\"False\",\"imdbRating\":\"N/A\"}"));
    }
    @Test public void omdbIgnoresMetacriticAndMissingRatings() throws Exception {
        assertEquals("★ IMDb 7.1", Parsers.omdb("{\"imdbRating\":\"7.1\",\"Metascore\":\"70\",\"Ratings\":[]}"));
    }
    @Test public void backdropPathBecomesTheWideHeroUrlAndAMidSizeCardArt() throws Exception {
        List<Title> titles = Parsers.tmdb(fixture("tmdb_backdrop"), "");
        assertEquals(3, titles.size());
        Title art = titles.get(0);
        assertEquals("https://image.tmdb.org/t/p/w1280/back.jpg", art.heroUrl());
        assertEquals("https://image.tmdb.org/t/p/w780/back.jpg", art.cardArt());
        assertEquals("Una sinopsis.", art.overview);
        assertEquals(7.84, art.rating, 0.001);
        assertEquals(2026, art.year);
        assertEquals(Arrays.asList(18, 53), art.genres);
    }
    @Test public void missingBackdropFallsBackToThePosterForCardsAndToNothingForTheHero() throws Exception {
        List<Title> titles = Parsers.tmdb(fixture("tmdb_backdrop"), "");
        assertEquals("", titles.get(1).heroUrl());
        assertEquals("https://image.tmdb.org/t/p/w342/only.jpg", titles.get(1).cardArt());
        assertEquals("", titles.get(2).heroUrl());
        assertEquals("", titles.get(2).cardArt());
        assertEquals("", titles.get(2).overview);
    }
}
