package com.gathin.picks;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;

public class GenresTest {
    @Test public void untranslatedTvGenresGetSpanishNames() {
        assertEquals("Acción y aventura", Genres.spanish("Action & Adventure"));
        assertEquals("Ciencia ficción y fantasía", Genres.spanish("Sci-Fi & Fantasy"));
        assertEquals("Bélica y política", Genres.spanish("War & Politics"));
        assertEquals("Infantil", Genres.spanish("Kids"));
        assertEquals("Noticias", Genres.spanish("News"));
        assertEquals("Reality", Genres.spanish("Reality"));
        assertEquals("Telenovela", Genres.spanish("Soap"));
        assertEquals("Entrevistas", Genres.spanish("Talk"));
    }
    @Test public void alreadySpanishNamesAreLeftAlone() {
        assertEquals("Drama", Genres.spanish("Drama"));
        assertEquals("Acción", Genres.spanish("Acción"));
    }
    @Test public void localizeMapsEveryNameAndKeepsIds() {
        Map<Integer, String> names = new LinkedHashMap<>();
        names.put(10759, "Action & Adventure");
        names.put(18, "Drama");
        Map<Integer, String> spanish = Genres.localize(names);
        assertEquals("Acción y aventura", spanish.get(10759));
        assertEquals("Drama", spanish.get(18));
    }
    @Test public void sameSpanishNameFromMovieAndTvMergesIntoOneTileWithBothIds() {
        Map<Integer, String> names = new LinkedHashMap<>();
        names.put(18, "Drama");
        names.put(10762, "Kids");
        names.put(9001, "Infantil");
        names.put(9002, "Drama");
        List<Genres.Tile> tiles = Genres.tiles(Genres.localize(names));
        assertEquals(2, tiles.size());
        assertEquals("Drama", tiles.get(0).name);
        assertEquals(Arrays.asList(18, 9002), tiles.get(0).ids);
        assertEquals("Infantil", tiles.get(1).name);
        assertEquals(Arrays.asList(10762, 9001), tiles.get(1).ids);
    }
    @Test public void tilesAreSortedByNameIgnoringCaseAndAccents() {
        Map<Integer, String> names = new LinkedHashMap<>();
        names.put(1, "Western");
        names.put(2, "Épica");
        names.put(3, "Acción");
        names.put(4, "ciencia ficción");
        List<String> order = new ArrayList<>();
        for (Genres.Tile tile : Genres.tiles(names)) order.add(tile.name);
        assertEquals(Arrays.asList("Acción", "ciencia ficción", "Épica", "Western"), order);
    }
}
