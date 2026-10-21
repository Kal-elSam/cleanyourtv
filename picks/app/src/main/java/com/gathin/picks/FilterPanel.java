package com.gathin.picks;

import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.*;
import java.time.LocalDate;
import java.util.*;

/**
 * Right-side filter panel for the D-pad: a vertical list of sections, each one a single row of large chips.
 * Left/Right move inside a section, Up/Down move between sections, Down from the last section reaches "Aplicar".
 * Edits go to a working copy that only "Aplicar" commits.
 */
final class FilterPanel extends FrameLayout {
    interface Listener {
        void onApply(Filters filters);
        void onClose();
    }

    /** A large toggle chip: selected = filled colour plus a check mark; focus = thick white border, glow, raise. */
    private final class Chip extends TextView {
        private final String label;
        private boolean on;
        Chip(String label, int dotColor) {
            super(ui.context);
            this.label = label;
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 22 * ui.unit);
            setTypeface(ui.medium);
            setIncludeFontPadding(false);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinHeight(ui.dp(56));
            setPadding(ui.dp(22), ui.dp(10), ui.dp(22), ui.dp(10));
            setFocusable(true);
            setClickable(true);
            setId(View.generateViewId());
            ui.prepareGlow(this);
            if (dotColor != 0) {
                setCompoundDrawablesRelativeWithIntrinsicBounds(ui.dot(dotColor, 14), null, null, null);
                setCompoundDrawablePadding(ui.dp(10));
            }
            setOnFocusChangeListener((view, focused) -> { paintState(); ui.focusMotion(view, focused, Ui.FOCUS_SCALE); });
            paintState();
        }
        void set(boolean selected) { on = selected; paintState(); }
        private void paintState() {
            setText(on ? "✓  " + label : label);
            setTextColor(Ui.TEXT);
            setBackground(ui.rounded(on ? Ui.ACCENT : Ui.TILE_RAISED, 18, hasFocus() ? 0xFFFFFFFF : 0x00000000, Ui.FOCUS_BORDER));
        }
    }

    private final Ui ui;
    private final Listener listener;
    private final View dim;
    private final LinearLayout panel, sections;
    private final TextView apply, clear;
    private Filters working = new Filters();
    private boolean open;
    private final List<Runnable> refreshers = new ArrayList<>();
    private final List<List<Chip>> rows = new ArrayList<>();

    FilterPanel(Ui ui, Listener listener) {
        super(ui.context);
        this.ui = ui;
        this.listener = listener;
        setVisibility(GONE);
        dim = new View(ui.context);
        dim.setBackgroundColor(0xCC000000);
        addView(dim, new LayoutParams(-1, -1));

        panel = new LinearLayout(ui.context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(0xFA121214);
        panel.setPadding(ui.dp(36), ui.dp(26), ui.dp(36), ui.dp(16));
        addView(panel, new LayoutParams(ui.dp(760), -1, Gravity.END));

        panel.addView(ui.text("Filtros", 34, Ui.TEXT, ui.medium));
        ScrollView scroll = new ScrollView(ui.context);
        scroll.setVerticalScrollBarEnabled(false);
        sections = new LinearLayout(ui.context);
        sections.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(sections, new ViewGroup.LayoutParams(-1, -2));
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout buttons = new LinearLayout(ui.context);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setClipChildren(false);
        apply = button("Aplicar", true);
        clear = button("Limpiar", false);
        LinearLayout.LayoutParams first = new LinearLayout.LayoutParams(0, -2, 1f);
        first.setMarginEnd(ui.dp(16));
        buttons.addView(apply, first);
        buttons.addView(clear, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams buttonsParams = new LinearLayout.LayoutParams(-1, -2);
        buttonsParams.topMargin = ui.dp(14);
        panel.addView(buttons, buttonsParams);
        // TMDB's terms ask for this credit inside the app; the panel is the one place it covers nothing.
        TextView credit = ui.text("This product uses the TMDB API but is not endorsed or certified by TMDB.", 14,
            Ui.TEXT_DIM, ui.regular);
        credit.setGravity(Gravity.CENTER);
        credit.setPadding(0, ui.dp(14), 0, 0);
        panel.addView(credit, new LinearLayout.LayoutParams(-1, -2));

        apply.setOnClickListener(v -> { listener.onApply(working); close(); });
        clear.setOnClickListener(v -> { working = Filters.cleared(); refreshChips(); });
        dim.setOnClickListener(v -> close());
        wireButtons();
    }

    private TextView button(String label, boolean primary) {
        TextView view = ui.text(label, 26, Ui.TEXT, ui.medium);
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(ui.dp(64));
        view.setPadding(0, ui.dp(12), 0, ui.dp(12));
        view.setFocusable(true);
        view.setClickable(true);
        view.setId(View.generateViewId());
        ui.prepareGlow(view);
        Runnable paint = () -> view.setBackground(ui.rounded(primary ? Ui.ACCENT : Ui.TILE_RAISED, 18,
            view.hasFocus() ? 0xFFFFFFFF : 0x00000000, Ui.FOCUS_BORDER));
        paint.run();
        view.setOnFocusChangeListener((v, focused) -> { paint.run(); ui.focusMotion(v, focused, Ui.FOCUS_SCALE); });
        return view;
    }

    /** Aplicar and Limpiar sit side by side; Left/Right between them, nothing escapes to the dimmed screen. */
    private void wireButtons() {
        apply.setNextFocusLeftId(apply.getId());
        apply.setNextFocusRightId(clear.getId());
        apply.setNextFocusDownId(apply.getId());
        clear.setNextFocusLeftId(apply.getId());
        clear.setNextFocusRightId(clear.getId());
        clear.setNextFocusDownId(clear.getId());
    }

    boolean isOpen() { return open; }

    void open(Filters current, Map<Integer, String> genreNames) {
        working = Filters.decode(current.encode());
        build(genreNames);
        open = true;
        setVisibility(VISIBLE);
        dim.setAlpha(0f);
        dim.animate().alpha(1f).setDuration(250).start();
        panel.setTranslationX(ui.dp(780));
        panel.animate().translationX(0f).setDuration(300).setInterpolator(new DecelerateInterpolator()).start();
        // The first chip of the first section, as soon as the panel is laid out.
        post(() -> { if (!rows.isEmpty()) rows.get(0).get(0).requestFocus(); });
    }

    void close() {
        if (!open) return;
        open = false;
        dim.animate().alpha(0f).setDuration(200).start();
        panel.animate().translationX(ui.dp(780)).setDuration(240).withEndAction(() -> {
            if (!open) setVisibility(GONE);
        }).start();
        listener.onClose();
    }

    private void build(Map<Integer, String> genreNames) {
        sections.removeAllViews();
        refreshers.clear();
        rows.clear();
        int year = LocalDate.now().getYear();

        LinearLayout services = section("Servicios");
        for (String service : Rules.SERVICES) {
            Chip chip = chip(services, Rules.serviceName(service), Rules.serviceColor(service));
            chip.setOnClickListener(v -> { toggle(working.services, service); refreshChips(); });
            refreshers.add(() -> chip.set(working.services.contains(service)));
        }

        LinearLayout years = section("Año");
        String[] yearLabels = {Integer.toString(year), Integer.toString(year - 1), "Anteriores"};
        for (int bucket = 0; bucket < yearLabels.length; bucket++) {
            final int value = bucket;
            Chip chip = chip(years, yearLabels[bucket], 0);
            chip.setOnClickListener(v -> { toggle(working.years, value); refreshChips(); });
            refreshers.add(() -> chip.set(working.years.contains(value)));
        }

        LinearLayout availability = section("Disponibilidad");
        Chip here = chip(availability, "Aquí", Ui.GREEN), vpn = chip(availability, "Con VPN", Ui.AMBER);
        here.setOnClickListener(v -> { working.here = !working.here; refreshChips(); });
        vpn.setOnClickListener(v -> { working.vpn = !working.vpn; refreshChips(); });
        refreshers.add(() -> here.set(working.here));
        refreshers.add(() -> vpn.set(working.vpn));

        LinearLayout rating = section("Nota mínima");
        String[] ratingLabels = {"Todas", "7+", "8+"};
        int[] ratingValues = {0, 7, 8};
        for (int i = 0; i < ratingLabels.length; i++) {
            final int value = ratingValues[i];
            Chip chip = chip(rating, ratingLabels[i], 0);
            chip.setOnClickListener(v -> { working.minRating = value; refreshChips(); });
            refreshers.add(() -> chip.set(working.minRating == value));
        }

        List<Map.Entry<Integer, String>> entries = new ArrayList<>(genreNames.entrySet());
        entries.sort((a, b) -> a.getValue().compareToIgnoreCase(b.getValue()));
        if (!entries.isEmpty()) {
            LinearLayout genres = section("Géneros");
            for (Map.Entry<Integer, String> entry : entries) {
                int id = entry.getKey();
                Chip chip = chip(genres, entry.getValue(), 0);
                chip.setOnClickListener(v -> { toggle(working.genres, id); refreshChips(); });
                refreshers.add(() -> chip.set(working.genres.contains(id)));
            }
        }
        wireSections();
        refreshChips();
    }

    /** Explicit focus rules so the D-pad is predictable and never lands outside the panel. */
    private void wireSections() {
        for (int s = 0; s < rows.size(); s++) {
            List<Chip> row = rows.get(s);
            View above = s == 0 ? null : rows.get(s - 1).get(0);
            View below = s == rows.size() - 1 ? apply : rows.get(s + 1).get(0);
            for (int c = 0; c < row.size(); c++) {
                Chip chip = row.get(c);
                chip.setNextFocusLeftId(c == 0 ? chip.getId() : row.get(c - 1).getId());
                chip.setNextFocusRightId(c == row.size() - 1 ? chip.getId() : row.get(c + 1).getId());
                chip.setNextFocusUpId(above == null ? chip.getId() : above.getId());
                chip.setNextFocusDownId(below.getId());
            }
        }
        apply.setNextFocusUpId(rows.isEmpty() ? apply.getId() : rows.get(rows.size() - 1).get(0).getId());
        clear.setNextFocusUpId(apply.getNextFocusUpId());
    }

    private Chip chip(LinearLayout row, String label, int dot) {
        Chip chip = new Chip(label, dot);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.setMarginEnd(ui.dp(14));
        row.addView(chip, params);
        rows.get(rows.size() - 1).add(chip);
        return chip;
    }

    private static <T> void toggle(Set<T> set, T value) {
        if (!set.remove(value)) set.add(value);
    }

    private void refreshChips() { for (Runnable refresh : refreshers) refresh.run(); }

    private LinearLayout section(String label) {
        TextView heading = ui.text(label, 22, Ui.TEXT, ui.medium);
        LinearLayout.LayoutParams headingParams = new LinearLayout.LayoutParams(-1, -2);
        headingParams.topMargin = ui.dp(20);
        headingParams.bottomMargin = ui.dp(8);
        sections.addView(heading, headingParams);
        // A single horizontally scrolling row; the padding keeps the raised, scaled chip inside the clip.
        HorizontalScrollView scroller = new HorizontalScrollView(ui.context);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setFocusable(false);
        LinearLayout row = new LinearLayout(ui.context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(ui.dp(8), ui.dp(10), ui.dp(8), ui.dp(10));
        scroller.addView(row, new ViewGroup.LayoutParams(-2, -2));
        sections.addView(scroller, new LinearLayout.LayoutParams(-1, -2));
        rows.add(new ArrayList<>());
        return row;
    }
}
