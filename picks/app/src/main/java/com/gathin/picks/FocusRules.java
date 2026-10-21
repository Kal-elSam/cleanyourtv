package com.gathin.picks;

/** Which D-pad keys a card may swallow. Decided by adapter position, never by what happens to be laid out. */
final class FocusRules {
    private FocusRules() {}
    static final int LEFT = 0, RIGHT = 1, UP = 2, DOWN = 3;
    enum Action { DEFAULT, SWALLOW, HERO }

    /**
     * @param position adapter position of the card in its row, -1 when it has none
     * @param count    number of cards in the row
     * @param row      adapter position of the row, -1 when it has none
     * @param rows     number of rows
     */
    static Action cardKey(int direction, int position, int count, int row, int rows) {
        if (position < 0 || row < 0) return Action.DEFAULT;
        switch (direction) {
            case LEFT: return position == 0 ? Action.SWALLOW : Action.DEFAULT;
            // The next card may simply not be laid out yet: let RecyclerView find and scroll to it.
            case RIGHT: return position == count - 1 ? Action.SWALLOW : Action.DEFAULT;
            case UP: return row == 0 ? Action.HERO : Action.DEFAULT;
            default: return row == rows - 1 ? Action.SWALLOW : Action.DEFAULT;
        }
    }
}
