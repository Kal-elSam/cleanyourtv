package com.gathin.picks;

import java.util.Collection;
import java.util.List;
import com.gathin.picks.Models.Card;

/** Rules that keep a row steady under the user's finger while its content is refreshed. */
final class RowUpdate {
    private RowUpdate() {}

    /**
     * While a row reloads, cards already on screen stay until the whole new list is ready; only an empty row takes
     * partial results. Replacing 100 cards with the first 2 of a refresh would pull the row from under the focus.
     */
    static List<Card> displayWhileLoading(List<Card> shown, List<Card> partial) {
        return shown.isEmpty() ? partial : shown;
    }

    static boolean containsKey(Collection<? extends List<Card>> rows, String key) {
        for (List<Card> row : rows) for (Card card : row) if (card.title.key().equals(key)) return true;
        return false;
    }
}
