package com.gathin.picks;

import android.animation.ValueAnimator;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.*;
import java.time.LocalDate;
import java.util.*;

/**
 * Right-side filter panel: every option is a focusable chip visible at once, edited on a working copy that only
 * "Aplicar" commits. Slides in over a dimmed screen.
 */
final class FilterPanel extends FrameLayout {
    interface Listener {
        void onApply(Filters filters);
        void onClose();
    }

    /** A toggle-style chip; selection and focus are drawn together. */
    private final class Chip extends TextView {
        private boolean on;
        Chip(String label, int dotColor) {
            super(ui.context);
            setText(label);
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 16 * ui.unit);
            setTypeface(ui.medium);
            setIncludeFontPadding(false);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(ui.dp(16), ui.dp(9), ui.dp(16), ui.dp(9));
            setFocusable(true);
            setClickable(true);
            if (dotColor != 0) {
                setCompoundDrawablesRelativeWithIntrinsicBounds(ui.dot(dotColor, 11), null, null, null);
                setCompoundDrawablePadding(ui.dp(8));
            }
            setOnFocusChangeListener((view, focused) -> {
                paintState();
                view.animate().scaleX(focused ? 1.06f : 1f).scaleY(focused ? 1.06f : 1f).setDuration(120).start();
            });
            paintState();
        }
        void set(boolean selected) { on = selected; paintState(); }
        private void paintState() {
            setTextColor(on ? 0xFF101010 : Ui.TEXT_DIM);
            GradientDrawable shape = ui.rounded(on ? 0xFFF2F2F7 : Ui.TILE_RAISED, 18, hasFocus() ? 0xFFFFFFFF : 0x00000000, 2.5f);
            setBackground(shape);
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

    FilterPanel(Ui ui, Listener listener) {
        super(ui.context);
        this.ui = ui;
        this.listener = listener;
        setVisibility(GONE);
        dim = new View(ui.context);
        dim.setBackgroundColor(0xB3000000);
        addView(dim, new LayoutParams(-1, -1));

        panel = new LinearLayout(ui.context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(0xF2121214);
        panel.setPadding(ui.dp(32), ui.dp(30), ui.dp(32), ui.dp(22));
        addView(panel, new LayoutParams(ui.dp(500), -1, Gravity.END));

        TextView heading = ui.text("Filtros", 28, Ui.TEXT, ui.medium);
        panel.addView(heading);
        ScrollView scroll = new ScrollView(ui.context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(false);
        sections = new LinearLayout(ui.context);
        sections.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(sections, new ViewGroup.LayoutParams(-1, -2));
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout buttons = new LinearLayout(ui.context);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        apply = button("Aplicar", true);
        clear = button("Limpiar", false);
        LinearLayout.LayoutParams first = new LinearLayout.LayoutParams(0, -2, 1f);
        first.setMarginEnd(ui.dp(12));
        buttons.addView(apply, first);
        buttons.addView(clear, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams buttonsParams = new LinearLayout.LayoutParams(-1, -2);
        buttonsParams.topMargin = ui.dp(14);
        panel.addView(buttons, buttonsParams);

        apply.setOnClickListener(v -> { listener.onApply(working); close(); });
        clear.setOnClickListener(v -> { working = Filters.cleared(); refreshChips(); });
        dim.setOnClickListener(v -> close());
    }

    private TextView button(String label, boolean primary) {
        TextView view = ui.text(label, 18, primary ? 0xFF101010 : Ui.TEXT, ui.medium);
        view.setGravity(Gravity.CENTER);
        view.setPadding(0, ui.dp(12), 0, ui.dp(12));
        view.setFocusable(true);
        view.setClickable(true);
        Runnable draw = () -> view.setBackground(ui.rounded(primary ? 0xFFF2F2F7 : Ui.TILE_RAISED, 22,
            view.hasFocus() ? 0xFFFFFFFF : 0x00000000, 2.5f));
        draw.run();
        view.setOnFocusChangeListener((v, focused) -> {
            draw.run();
            v.animate().scaleX(focused ? 1.04f : 1f).scaleY(focused ? 1.04f : 1f).setDuration(120).start();
        });
        return view;
    }

    boolean isOpen() { return open; }

    void open(Filters current, Map<Integer, String> genreNames) {
        working = Filters.decode(current.encode());
        build(genreNames);
        open = true;
        setVisibility(VISIBLE);
        dim.setAlpha(0f);
        dim.animate().alpha(1f).setDuration(220).start();
        panel.setTranslationX(ui.dp(520));
        panel.animate().translationX(0f).setDuration(260).setInterpolator(new DecelerateInterpolator()).start();
        post(() -> apply.requestFocus());
    }

    void close() {
        if (!open) return;
        open = false;
        dim.animate().alpha(0f).setDuration(180).start();
        panel.animate().translationX(ui.dp(520)).setDuration(200).withEndAction(() -> {
            if (!open) setVisibility(GONE);
        }).start();
        listener.onClose();
    }

    private void build(Map<Integer, String> genreNames) {
        sections.removeAllViews();
        refreshers.clear();
        int year = LocalDate.now().getYear();

        FlowLayout services = section("Servicios");
        for (String service : Rules.SERVICES) {
            Chip chip = new Chip(Rules.serviceName(service), Rules.serviceColor(service));
            chip.setOnClickListener(v -> { toggle(working.services, service); refreshChips(); });
            refreshers.add(() -> chip.set(working.services.contains(service)));
            services.addView(chip);
        }

        FlowLayout years = section("Año");
        String[] yearLabels = {Integer.toString(year), Integer.toString(year - 1), "Anteriores"};
        for (int bucket = 0; bucket < yearLabels.length; bucket++) {
            final int value = bucket;
            Chip chip = new Chip(yearLabels[bucket], 0);
            chip.setOnClickListener(v -> { toggle(working.years, value); refreshChips(); });
            refreshers.add(() -> chip.set(working.years.contains(value)));
            years.addView(chip);
        }

        FlowLayout genres = section("Géneros");
        List<Map.Entry<Integer, String>> entries = new ArrayList<>(genreNames.entrySet());
        entries.sort((a, b) -> a.getValue().compareToIgnoreCase(b.getValue()));
        for (Map.Entry<Integer, String> entry : entries) {
            int id = entry.getKey();
            Chip chip = new Chip(entry.getValue(), 0);
            chip.setOnClickListener(v -> { toggle(working.genres, id); refreshChips(); });
            refreshers.add(() -> chip.set(working.genres.contains(id)));
            genres.addView(chip);
        }
        if (entries.isEmpty()) genres.addView(ui.text("Cargando géneros…", 15, Ui.TEXT_FAINT, ui.regular));

        FlowLayout availability = section("Disponibilidad");
        Chip here = new Chip("Aquí", Ui.GREEN), vpn = new Chip("Con VPN", Ui.AMBER);
        here.setOnClickListener(v -> { working.here = !working.here; refreshChips(); });
        vpn.setOnClickListener(v -> { working.vpn = !working.vpn; refreshChips(); });
        refreshers.add(() -> here.set(working.here));
        refreshers.add(() -> vpn.set(working.vpn));
        availability.addView(here);
        availability.addView(vpn);

        FlowLayout rating = section("Nota mínima");
        String[] ratingLabels = {"Todas", "7+", "8+"};
        int[] ratingValues = {0, 7, 8};
        for (int i = 0; i < ratingLabels.length; i++) {
            final int value = ratingValues[i];
            Chip chip = new Chip(ratingLabels[i], 0);
            chip.setOnClickListener(v -> { working.minRating = value; refreshChips(); });
            refreshers.add(() -> chip.set(working.minRating == value));
            rating.addView(chip);
        }
        refreshChips();
    }

    private static <T> void toggle(Set<T> set, T value) {
        if (!set.remove(value)) set.add(value);
    }

    private void refreshChips() { for (Runnable refresh : refreshers) refresh.run(); }

    private FlowLayout section(String label) {
        TextView heading = ui.text(label, 15, Ui.TEXT_FAINT, ui.medium);
        heading.setLetterSpacing(0.04f);
        LinearLayout.LayoutParams headingParams = new LinearLayout.LayoutParams(-1, -2);
        headingParams.topMargin = ui.dp(22);
        headingParams.bottomMargin = ui.dp(10);
        sections.addView(heading, headingParams);
        // Padding keeps the scaled focus ring of edge chips inside the scroll view's clip.
        FlowLayout flow = new FlowLayout(ui.context, ui.dp(10));
        flow.setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4));
        sections.addView(flow, new LinearLayout.LayoutParams(-1, -2));
        return flow;
    }
}
