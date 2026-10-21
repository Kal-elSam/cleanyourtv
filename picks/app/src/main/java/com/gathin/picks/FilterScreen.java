package com.gathin.picks;

import android.graphics.Outline;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.*;
import java.time.LocalDate;
import java.util.*;

/**
 * Full-screen filters, laid out like Android TV Settings: categories on the left, the focused category's options
 * on the right as a wrapping grid. Every change applies at once to the shared {@link Filters}.
 */
final class FilterScreen extends FrameLayout {
    interface Listener {
        /** The shared Filters object changed; persist it and redraw the rows. */
        void onChanged();
        void onClose();
    }

    private static final int COLUMNS = 3;

    /** One option tile: optional logo or dot, a label and a ✓ when on. Selected = accent fill; focus = white border. */
    private final class Tile extends LinearLayout {
        final TextView label, check;
        final java.util.function.BooleanSupplier isOn;
        final Runnable toggle;

        Tile(String text, int dotColor, String logoUrl, java.util.function.BooleanSupplier isOn, Runnable toggle) {
            super(ui.context);
            this.isOn = isOn;
            this.toggle = toggle;
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(ui.dp(64));
            setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8));
            setFocusable(true);
            setClickable(true);
            setId(View.generateViewId());
            ui.prepareGlow(this);
            if (dotColor != 0) {
                ImageView icon = new ImageView(ui.context);
                icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
                // The colour is the fallback: it stays visible when the logo is missing or fails to load.
                icon.setBackground(ui.rounded(dotColor, 10));
                final float radius = ui.dp(10);
                icon.setClipToOutline(true);
                icon.setOutlineProvider(new ViewOutlineProvider() {
                    @Override public void getOutline(View view, Outline outline) {
                        outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
                    }
                });
                LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44));
                iconParams.setMarginEnd(ui.dp(14));
                addView(icon, iconParams);
                if (logoUrl != null && !logoUrl.isEmpty()) bitmaps.load(logoUrl, icon, ui.dp(44), ui.dp(44));
            }
            label = ui.text(text, 22, Ui.TEXT, ui.medium);
            label.setMaxLines(2);
            addView(label, new LinearLayout.LayoutParams(0, -2, 1f));
            check = ui.text("✓", 28, Ui.TEXT, ui.medium);
            LinearLayout.LayoutParams checkParams = new LinearLayout.LayoutParams(-2, -2);
            checkParams.setMarginStart(ui.dp(10));
            addView(check, checkParams);
            setOnFocusChangeListener((view, focused) -> { paint(); ui.focusMotion(view, focused, Ui.FOCUS_SCALE); });
            setOnClickListener(view -> { toggle.run(); listener.onChanged(); refreshTiles(); refreshValues(); });
            paint();
        }

        void paint() {
            boolean on = isOn.getAsBoolean();
            check.setVisibility(on ? VISIBLE : GONE);
            setBackground(ui.rounded(on ? Ui.ACCENT : Ui.TILE_RAISED, 16, hasFocus() ? 0xFFFFFFFF : 0x00000000, Ui.FOCUS_BORDER));
        }
    }

    /** A category (or the reset action) in the left column. */
    private final class Category extends LinearLayout {
        final TextView label, value;
        final int index;

        Category(int index, String name) {
            super(ui.context);
            this.index = index;
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(ui.dp(72));
            setPadding(ui.dp(22), ui.dp(10), ui.dp(22), ui.dp(10));
            setFocusable(true);
            setClickable(true);
            setId(View.generateViewId());
            ui.prepareGlow(this);
            label = ui.text(name, 24, Ui.TEXT, ui.medium);
            addView(label);
            value = ui.text("", 18, Ui.TEXT_DIM, ui.regular);
            LinearLayout.LayoutParams valueParams = new LinearLayout.LayoutParams(-2, -2);
            valueParams.topMargin = ui.dp(4);
            addView(value, valueParams);
            setOnFocusChangeListener((view, focused) -> {
                paint();
                ui.focusMotion(view, focused, Ui.FOCUS_SCALE);
                if (focused && this.index < Filters.CATEGORIES.length) showCategory(this.index);
            });
            paint();
        }

        void paint() {
            boolean current = index == shown;
            setBackground(ui.rounded(hasFocus() ? Ui.TILE_RAISED : current ? 0xFF262629 : Ui.TILE, 16,
                hasFocus() ? 0xFFFFFFFF : 0x00000000, Ui.FOCUS_BORDER));
        }
    }

    private final Ui ui;
    private final BitmapLoader bitmaps;
    private final Listener listener;
    private final List<Category> categories = new ArrayList<>();
    private final Category reset;
    private final TextView heading;
    private final ScrollView scroll;
    private final List<Tile> tiles = new ArrayList<>();
    private Filters filters = new Filters();
    private Map<Integer, String> genreNames = Collections.emptyMap();
    private Map<String, String> logos = Collections.emptyMap();
    private int shown;
    private boolean open;

    FilterScreen(Ui ui, BitmapLoader bitmaps, Listener listener) {
        super(ui.context);
        this.ui = ui;
        this.bitmaps = bitmaps;
        this.listener = listener;
        setVisibility(GONE);
        setBackgroundColor(Ui.BG);
        setClickable(true);

        LinearLayout column = new LinearLayout(ui.context);
        column.setOrientation(LinearLayout.VERTICAL);
        LayoutParams columnParams = new LayoutParams(-1, -1);
        columnParams.setMargins(ui.dp(48), ui.dp(36), ui.dp(48), ui.dp(24));
        addView(column, columnParams);
        column.addView(ui.text("Filtros", 40, Ui.TEXT, ui.medium));

        LinearLayout body = new LinearLayout(ui.context);
        body.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(-1, 0, 1f);
        bodyParams.topMargin = ui.dp(22);
        column.addView(body, bodyParams);

        LinearLayout left = new LinearLayout(ui.context);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setClipChildren(false);
        left.setClipToPadding(false);
        left.setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8));
        body.addView(left, new LinearLayout.LayoutParams(0, -1, 34f));
        for (int i = 0; i < Filters.CATEGORIES.length; i++) {
            Category category = new Category(i, Filters.CATEGORIES[i]);
            category.setOnClickListener(v -> focusFirstTile());
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.bottomMargin = ui.dp(10);
            left.addView(category, params);
            categories.add(category);
        }
        View spacer = new View(ui.context);
        left.addView(spacer, new LinearLayout.LayoutParams(1, 0, 1f));
        reset = new Category(Filters.CATEGORIES.length, "Restablecer");
        reset.value.setVisibility(GONE);
        reset.setOnClickListener(v -> { filters.reset(); listener.onChanged(); refreshValues(); showCategory(shown); });
        left.addView(reset, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout right = new LinearLayout(ui.context);
        right.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(0, -1, 66f);
        rightParams.setMarginStart(ui.dp(40));
        body.addView(right, rightParams);
        heading = ui.text("", 30, Ui.TEXT, ui.medium);
        heading.setPadding(ui.dp(14), 0, 0, ui.dp(8));
        right.addView(heading);
        scroll = new ScrollView(ui.context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipChildren(false);
        scroll.setClipToPadding(false);
        right.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        TextView credit = ui.text("This product uses the TMDB API but is not endorsed or certified by TMDB.", 14,
            Ui.TEXT_DIM, ui.regular);
        credit.setPadding(ui.dp(8), ui.dp(10), 0, 0);
        column.addView(credit);
    }

    boolean isOpen() { return open; }

    void open(Filters shared, Map<Integer, String> genreNames, Map<String, String> logos) {
        this.filters = shared;
        this.genreNames = genreNames;
        this.logos = logos;
        open = true;
        setVisibility(VISIBLE);
        setAlpha(0f);
        animate().alpha(1f).setDuration(250).start();
        refreshValues();
        showCategory(0);
        categories.get(0).requestFocus();
    }

    void close() {
        if (!open) return;
        open = false;
        animate().alpha(0f).setDuration(200).withEndAction(() -> { if (!open) setVisibility(GONE); }).start();
        listener.onClose();
    }

    void refreshValues() {
        int year = LocalDate.now().getYear();
        for (Category category : categories) category.value.setText(filters.value(category.index, year, genreNames));
    }

    private void refreshTiles() { for (Tile tile : tiles) tile.paint(); }

    private void showCategory(int index) {
        shown = index;
        heading.setText(Filters.CATEGORIES[index]);
        int year = LocalDate.now().getYear();
        tiles.clear();
        switch (index) {
            case Filters.CAT_SERVICES:
                for (String service : Rules.SERVICES) {
                    tiles.add(new Tile(Rules.serviceName(service), Rules.serviceColor(service), logos.get(service),
                        () -> filters.serviceOn(service), () -> filters.toggleService(service)));
                }
                break;
            case Filters.CAT_YEAR:
                String[] labels = {Integer.toString(year), Integer.toString(year - 1), "Anteriores"};
                for (int bucket = 0; bucket < labels.length; bucket++) {
                    final int value = bucket;
                    tiles.add(new Tile(labels[bucket], 0, null, () -> filters.yearOn(value), () -> filters.toggleYear(value)));
                }
                break;
            case Filters.CAT_AVAILABILITY:
                tiles.add(new Tile("Aquí", Ui.GREEN, null, () -> filters.here, filters::toggleHere));
                tiles.add(new Tile("Con VPN", Ui.AMBER, null, () -> filters.vpn, filters::toggleVpn));
                break;
            case Filters.CAT_RATING:
                String[] ratings = {"Todas", "7+", "8+"};
                int[] values = {0, 7, 8};
                for (int i = 0; i < ratings.length; i++) {
                    final int value = values[i];
                    tiles.add(new Tile(ratings[i], 0, null, () -> filters.minRating == value, () -> filters.minRating = value));
                }
                break;
            default:
                for (Genres.Tile genre : Genres.tiles(genreNames)) {
                    tiles.add(new Tile(genre.name, 0, null, () -> filters.genreOn(genre.ids), () -> filters.toggleGenre(genre.ids)));
                }
        }
        TileGrid grid = new TileGrid(ui.context, COLUMNS, ui.dp(14));
        grid.setPadding(ui.dp(14), ui.dp(14), ui.dp(14), ui.dp(14));
        for (Tile tile : tiles) grid.addView(tile, new ViewGroup.LayoutParams(-1, -2));
        if (tiles.isEmpty()) grid.addView(ui.text("Cargando géneros…", 22, Ui.TEXT, ui.regular));
        scroll.removeAllViews();
        scroll.addView(grid, new ViewGroup.LayoutParams(-1, -2));
        scroll.scrollTo(0, 0);
        wireFocus();
        for (Category category : categories) category.paint();
    }

    private void focusFirstTile() { if (!tiles.isEmpty()) tiles.get(0).requestFocus(); }

    /** Explicit rules: nothing wanders, every key either moves somewhere visible or stays put. */
    private void wireFocus() {
        List<Category> column = new ArrayList<>(categories);
        column.add(reset);
        for (int i = 0; i < column.size(); i++) {
            Category category = column.get(i);
            category.setNextFocusUpId(i == 0 ? category.getId() : column.get(i - 1).getId());
            category.setNextFocusDownId(i == column.size() - 1 ? category.getId() : column.get(i + 1).getId());
            category.setNextFocusLeftId(category.getId());
            boolean enters = category.index == shown && !tiles.isEmpty() && category != reset;
            category.setNextFocusRightId(enters ? tiles.get(0).getId() : category.getId());
        }
        Category home = categories.get(shown);
        int n = tiles.size();
        for (int i = 0; i < n; i++) {
            Tile tile = tiles.get(i);
            int col = i % COLUMNS, row = i / COLUMNS, lastRow = (n - 1) / COLUMNS;
            tile.setNextFocusLeftId(col == 0 ? home.getId() : tiles.get(i - 1).getId());
            tile.setNextFocusRightId(col == COLUMNS - 1 || i == n - 1 ? tile.getId() : tiles.get(i + 1).getId());
            tile.setNextFocusUpId(row == 0 ? tile.getId() : tiles.get(i - COLUMNS).getId());
            int below = i + COLUMNS;
            // A short last line: Down from above it lands on the last tile instead of nowhere.
            tile.setNextFocusDownId(below < n ? tiles.get(below).getId() : row < lastRow ? tiles.get(n - 1).getId() : tile.getId());
        }
    }
}
