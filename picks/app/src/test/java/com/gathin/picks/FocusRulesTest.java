package com.gathin.picks;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;
import com.gathin.picks.FocusRules.Action;
import com.gathin.picks.Models.*;

public class FocusRulesTest {
    private static Card card(int id) {
        Option option = new Option("mx", "netflix", "");
        return new Card(new Title(id, "tv", "T" + id, "", "", 1), new Choice(option), "");
    }

    @Test public void onlyTheTrueLastCardSwallowsRight() {
        // 10 cards in the row: the 4th may be the last one laid out, but it is not the last adapter item.
        for (int position = 0; position < 9; position++) {
            assertEquals("position " + position, Action.DEFAULT, FocusRules.cardKey(FocusRules.RIGHT, position, 10, 1, 3));
        }
        assertEquals(Action.SWALLOW, FocusRules.cardKey(FocusRules.RIGHT, 9, 10, 1, 3));
    }
    @Test public void onlyTheTrueFirstCardSwallowsLeft() {
        assertEquals(Action.SWALLOW, FocusRules.cardKey(FocusRules.LEFT, 0, 10, 1, 3));
        assertEquals(Action.DEFAULT, FocusRules.cardKey(FocusRules.LEFT, 1, 10, 1, 3));
    }
    @Test public void aGrowingRowMovesTheEdgeWithIt() {
        assertEquals(Action.SWALLOW, FocusRules.cardKey(FocusRules.RIGHT, 4, 5, 0, 2));
        assertEquals(Action.DEFAULT, FocusRules.cardKey(FocusRules.RIGHT, 4, 6, 0, 2));
    }
    @Test public void aViewWithoutAPositionNeverSwallowsAnything() {
        for (int dir : new int[]{FocusRules.LEFT, FocusRules.RIGHT, FocusRules.UP, FocusRules.DOWN}) {
            assertEquals(Action.DEFAULT, FocusRules.cardKey(dir, -1, 10, -1, 3));
        }
    }
    @Test public void upFromTheFirstRowGoesToTheHeroAndDownFromTheLastRowStays() {
        assertEquals(Action.HERO, FocusRules.cardKey(FocusRules.UP, 3, 10, 0, 3));
        assertEquals(Action.DEFAULT, FocusRules.cardKey(FocusRules.UP, 3, 10, 1, 3));
        assertEquals(Action.SWALLOW, FocusRules.cardKey(FocusRules.DOWN, 3, 10, 2, 3));
        assertEquals(Action.DEFAULT, FocusRules.cardKey(FocusRules.DOWN, 3, 10, 1, 3));
    }
    @Test public void aRowThatAlreadyHasCardsKeepsThemWhileTheRefreshStreams() {
        List<Card> shown = Arrays.asList(card(1), card(2), card(3));
        List<Card> partial = Collections.singletonList(card(9));
        assertSame(shown, RowUpdate.displayWhileLoading(shown, partial));
    }
    @Test public void aFirstLoadShowsCardsAsTheyArrive() {
        List<Card> partial = Collections.singletonList(card(9));
        assertSame(partial, RowUpdate.displayWhileLoading(Collections.emptyList(), partial));
    }
    @Test public void focusSurvivesOnlyWhileItsCardIsStillShown() {
        List<List<Card>> rows = Arrays.asList(Arrays.asList(card(1), card(2)), Collections.singletonList(card(3)));
        assertTrue(RowUpdate.containsKey(rows, "tv/3"));
        assertFalse(RowUpdate.containsKey(rows, "tv/4"));
        assertFalse(RowUpdate.containsKey(Collections.emptyList(), "tv/1"));
    }
}
