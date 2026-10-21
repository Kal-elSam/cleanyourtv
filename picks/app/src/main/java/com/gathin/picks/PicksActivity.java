package com.gathin.picks;

import android.app.Activity;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import androidx.recyclerview.widget.*;
import java.io.File;
import java.time.Clock;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import android.view.animation.DecelerateInterpolator;
import com.gathin.picks.Models.*;

public final class PicksActivity extends Activity implements RowsAdapter.Host, FilterPanel.Listener {
    private static final String FILTERS_PREFS = "filters", FILTERS_KEY = "filters_v2", LEGACY_FILTERS_KEY = "value";
    private static final long PROGRESS_COALESCE_MS = 200;

    /** One loaded feed. Shared by every tab that shows it, keyed by RowSpec.id. */
    private static final class RowState {
        List<Card> fetched = new ArrayList<>();
        volatile List<Card> latest = new ArrayList<>();
        boolean loading, progressQueued;
        long retryAt;
    }

    private final ExecutorService rows = Executors.newFixedThreadPool(6);
    private final ExecutorService ratingsWorker = Executors.newFixedThreadPool(2);
    private final ExecutorService linkWorker = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, RowState> states = new HashMap<>();
    // OMDb ratings lines by title key, touched on the UI thread only; "" is a cached "none".
    private final Map<String, String> omdb = new HashMap<>();
    private final Set<String> ratingsInFlight = new HashSet<>();
    private Filters filters;
    private int tab;
    private List<RowSpec> specs = Collections.emptyList();
    private Card heroCard;
    private boolean choosing;
    private volatile Map<Integer, String> genreNames = Collections.emptyMap();
    private HttpTransport transport;
    private BitmapLoader bitmaps;
    private Repository repository;
    private JsonClient client;
    private Ui ui;
    private HeroView hero;
    private RowsAdapter rowsAdapter;
    private RecyclerView rowsView;
    private TextView[] tabViews;
    private TextView filtersButton, summary, emptyMessage;
    private LinearLayout content;
    private FilterPanel panel;
    private boolean destroyed;

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        transport = new HttpTransport();
        DiskStore responseCache = new DiskStore(new File(getCacheDir(), "sources"), Clock.systemDefaultZone());
        // Availability and its quota ledger must survive OS cache eviction.
        DiskStore availabilityStore = new DiskStore(new File(getFilesDir(), "availability"), Clock.systemDefaultZone());
        // TMDB, OMDb and the anime feeds share one gate of 8 concurrent requests; Streaming Availability and images do not.
        client = new JsonClient(new ThrottledTransport(transport, Repository.LOOKUP_THREADS), responseCache);
        Sources.Tmdb tmdb = new TmdbSource(client, BuildConfig.TMDB_KEY);
        repository = new Repository(tmdb, new AvailabilitySource(transport, availabilityStore, BuildConfig.STREAMING_AVAILABILITY_KEY),
            new OmdbSource(client, tmdb, BuildConfig.OMDB_KEY), AnimeSources.create(client));
        bitmaps = new BitmapLoader(new File(getCacheDir(), "posters"), transport);
        SharedPreferences prefs = getSharedPreferences(FILTERS_PREFS, MODE_PRIVATE);
        // The old single-string encoding is not understood any more: drop it and start from the defaults.
        if (prefs.contains(LEGACY_FILTERS_KEY)) prefs.edit().remove(LEGACY_FILTERS_KEY).apply();
        filters = Filters.decode(prefs.getString(FILTERS_KEY, null));
        ui = new Ui(this);
        buildScreen();
        selectTab(Tabs.HOME);
        loadGenres();
    }

    private void loadGenres() {
        rows.execute(() -> {
            Map<Integer, String> names = repository.genres();
            runOnUiThread(() -> {
                if (destroyed || names.isEmpty()) return;
                genreNames = names;
                updateSummary();
                if (heroCard != null) hero.showDetails(heroCard, genreNames, ratingFor(heroCard));
            });
        });
    }

    private void buildScreen() {
        FrameLayout screen = new FrameLayout(this);
        screen.setBackgroundColor(Ui.BG);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);

        FrameLayout top = new FrameLayout(this);
        hero = new HeroView(ui, bitmaps);
        top.addView(hero, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.addView(buildTabBar());
        summary = ui.text("", 20, Ui.TEXT, ui.regular);
        summary.setSingleLine(true);
        summary.setEllipsize(android.text.TextUtils.TruncateAt.END);
        summary.setPadding(ui.dp(14), ui.dp(10), 0, 0);
        header.addView(summary);
        FrameLayout.LayoutParams headerParams = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        headerParams.setMargins(ui.dp(34), ui.dp(26), ui.dp(48), 0);
        top.addView(header, headerParams);
        content.addView(top, new LinearLayout.LayoutParams(-1, 0, 52f));

        LinearLayout lower = new LinearLayout(this);
        lower.setOrientation(LinearLayout.VERTICAL);
        FrameLayout rowsHost = new FrameLayout(this);
        rowsView = new RecyclerView(this);
        rowsView.setLayoutManager(new RowsLayoutManager());
        rowsView.setItemAnimator(null);
        rowsView.setClipChildren(false);
        rowsView.setClipToPadding(false);
        rowsView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        rowsAdapter = new RowsAdapter(ui, bitmaps, this);
        rowsView.setAdapter(rowsAdapter);
        rowsHost.addView(rowsView, new FrameLayout.LayoutParams(-1, -1));
        emptyMessage = ui.text("", 20, Ui.TEXT_DIM, ui.regular);
        emptyMessage.setGravity(Gravity.CENTER);
        emptyMessage.setVisibility(View.GONE);
        emptyMessage.setPadding(ui.dp(80), 0, ui.dp(80), 0);
        rowsHost.addView(emptyMessage, new FrameLayout.LayoutParams(-1, -1));
        lower.addView(rowsHost, new LinearLayout.LayoutParams(-1, 0, 1f));
        content.addView(lower, new LinearLayout.LayoutParams(-1, 0, 48f));
        screen.addView(content, new FrameLayout.LayoutParams(-1, -1));
        // Floats over the rows with no band of its own, so it takes no space from the cards.
        hintBar = buildHintBar();
        screen.addView(hintBar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        showHint();

        panel = new FilterPanel(ui, this);
        screen.addView(panel, new FrameLayout.LayoutParams(-1, -1));
        setContentView(screen);
        updateSummary();
    }

    /**
     * Bottom line: what the remote does, with the TMDB attribution on its right-hand side. The hint shows at
     * start and after HINT_IDLE_MS without a key press, and fades HINT_VISIBLE_MS after the remote is used;
     * the TMDB attribution fades with it so it never sits on top of the cards.
     */
    private View buildHintBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(ui.dp(48), ui.dp(8), ui.dp(48), ui.dp(10));
        hint = ui.text("OK: ver  ·  Atrás: salir", 20, Ui.TEXT, ui.medium);
        hint.setShadowLayer(ui.dp(6), 0, 0, 0xE6000000);
        bar.addView(hint, new LinearLayout.LayoutParams(-2, -2));
        TextView tmdb = ui.text("TMDB  ·  This product uses the TMDB API but is not endorsed or certified by TMDB.", 14,
            Ui.TEXT_DIM, ui.regular);
        tmdb.setGravity(Gravity.END);
        tmdb.setSingleLine(true);
        tmdb.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tmdbParams = new LinearLayout.LayoutParams(0, -2, 1f);
        tmdbParams.setMarginStart(ui.dp(32));
        tmdb.setShadowLayer(ui.dp(4), 0, 0, 0xE6000000);
        bar.addView(tmdb, tmdbParams);
        return bar;
    }

    private static final long HINT_VISIBLE_MS = 5_000, HINT_IDLE_MS = 30_000;
    private TextView hint;
    private View hintBar;
    private final Runnable hideHint = () -> hintBar.animate().alpha(0f).setDuration(400);
    private final Runnable showHintAgain = this::showHint;

    private void showHint() {
        hintBar.animate().alpha(1f).setDuration(400);
        handler.removeCallbacks(hideHint);
    }

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        if (hint != null && event.getAction() == android.view.KeyEvent.ACTION_DOWN) {
            handler.removeCallbacks(showHintAgain);
            handler.removeCallbacks(hideHint);
            handler.postDelayed(hideHint, HINT_VISIBLE_MS);
            handler.postDelayed(showHintAgain, HINT_IDLE_MS);
        }
        return super.dispatchKeyEvent(event);
    }

    private View buildTabBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setClipChildren(false);
        tabViews = new TextView[Tabs.NAMES.length];
        for (int i = 0; i < tabViews.length; i++) {
            final int which = i;
            TextView view = ui.text(Tabs.NAMES[i], 23, Ui.TEXT, ui.medium);
            view.setMinHeight(ui.dp(52));
            view.setGravity(Gravity.CENTER);
            view.setPadding(ui.dp(22), ui.dp(8), ui.dp(22), ui.dp(8));
            ui.prepareGlow(view);
            view.setFocusable(true);
            view.setClickable(true);
            view.setId(View.generateViewId());
            view.setOnFocusChangeListener((v, focused) -> { styleTab(which); ui.focusMotion(v, focused, Ui.FOCUS_SCALE); });
            view.setOnClickListener(v -> selectTab(which));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
            params.setMarginEnd(ui.dp(6));
            bar.addView(view, params);
            tabViews[i] = view;
        }
        View spacer = new View(this);
        bar.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        filtersButton = ui.text("Filtros", 23, Ui.TEXT, ui.medium);
        filtersButton.setMinHeight(ui.dp(52));
        filtersButton.setGravity(Gravity.CENTER);
        filtersButton.setPadding(ui.dp(26), ui.dp(8), ui.dp(26), ui.dp(8));
        filtersButton.setId(View.generateViewId());
        ui.prepareGlow(filtersButton);
        filtersButton.setFocusable(true);
        filtersButton.setClickable(true);
        filtersButton.setOnFocusChangeListener((v, focused) -> { styleFiltersButton(); ui.focusMotion(v, focused, Ui.FOCUS_SCALE); });
        styleFiltersButton();
        filtersButton.setOnClickListener(v -> openFilters());
        bar.addView(filtersButton);
        wireHeaderFocus();
        return bar;
    }

    private void styleFiltersButton() {
        filtersButton.setBackground(ui.rounded(filtersButton.hasFocus() ? 0x73FFFFFF : 0x40FFFFFF, 22,
            filtersButton.hasFocus() ? 0xFFFFFFFF : 0x00000000, Ui.FOCUS_BORDER));
    }

    private void styleTab(int which) {
        TextView view = tabViews[which];
        boolean selected = which == tab, focused = view.hasFocus();
        view.setTextColor(Ui.TEXT);
        // Selected is a filled pill; focus adds the thick white border, so the two never look alike.
        view.setBackground(ui.rounded(selected ? 0x66FFFFFF : focused ? 0x33FFFFFF : 0x00000000, 22,
            focused ? 0xFFFFFFFF : 0x00000000, Ui.FOCUS_BORDER));
    }

    /** Down from the tabs reaches the hero button; Up and the sides stop at the bar instead of wandering. */
    private void wireHeaderFocus() {
        int watchId = hero.watchButton().getId();
        for (int i = 0; i < tabViews.length; i++) {
            tabViews[i].setNextFocusDownId(watchId);
            tabViews[i].setNextFocusUpId(tabViews[i].getId());
            tabViews[i].setNextFocusLeftId(i == 0 ? tabViews[i].getId() : tabViews[i - 1].getId());
            tabViews[i].setNextFocusRightId(i == tabViews.length - 1 ? filtersButton.getId() : tabViews[i + 1].getId());
        }
        filtersButton.setNextFocusDownId(watchId);
        filtersButton.setNextFocusUpId(filtersButton.getId());
        filtersButton.setNextFocusRightId(filtersButton.getId());
        filtersButton.setNextFocusLeftId(tabViews[tabViews.length - 1].getId());
        TextView watch = hero.watchButton();
        watch.setNextFocusLeftId(watch.getId());
        watch.setNextFocusRightId(watch.getId());
        watch.setOnClickListener(v -> { if (heroCard != null) onChosen(heroCard); });
        watch.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) { tabViews[tab].requestFocus(); return true; }
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) { focusFirstCard(); return true; }
            return false;
        });
    }

    private void focusFirstCard() {
        RecyclerView.ViewHolder holder = rowsView.findViewHolderForAdapterPosition(0);
        if (!(holder instanceof RowsAdapter.RowHolder)) return;
        RecyclerView cards = ((RowsAdapter.RowHolder) holder).recycler;
        View first = cards.getChildCount() > 0 ? cards.getChildAt(0) : null;
        if (first != null && first.isFocusable()) first.requestFocus();
    }

    @Override public void focusHero() { hero.watchButton().requestFocus(); }

    private void selectTab(int which) {
        tab = which;
        specs = Tabs.rows(which, LocalDate.now().getYear());
        if (hero != null) hero.watchButton().setNextFocusUpId(tabViews[which].getId());
        for (int i = 0; i < tabViews.length; i++) styleTab(i);
        heroCard = null;
        ensureLoaded();
        renderRows();
        rowsView.scrollToPosition(0);
    }

    private void updateSummary() {
        // The untouched defaults need no explanation (and a lone "2026" under the tabs looked like a stray label).
        summary.setText(filters.isDefault() ? "" : "Filtros: " + filters.summary(LocalDate.now().getYear(), genreNames));
        summary.setVisibility(filters.isDefault() ? View.GONE : View.VISIBLE);
    }

    private void openFilters() {
        content.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        panel.open(filters, genreNames);
    }

    @Override public void onApply(Filters next) {
        filters = next;
        getSharedPreferences(FILTERS_PREFS, MODE_PRIVATE).edit().putString(FILTERS_KEY, filters.encode()).apply();
        updateSummary();
        heroCard = null;
        renderRows();
        rowsView.scrollToPosition(0);
    }

    @Override public void onClose() {
        content.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        filtersButton.requestFocus();
    }

    @Override public void onBackPressed() {
        if (panel.isOpen()) panel.close();
        else super.onBackPressed();
    }

    @Override public void onResume() {
        super.onResume();
        if (System.currentTimeMillis() >= client.nextRefreshAt()) {
            client.resetRefreshWindow();
            for (RowState state : states.values()) state.retryAt = 0;
        }
        if (genreNames.isEmpty()) loadGenres();
        ensureLoaded();
    }

    private RowState stateOf(RowSpec spec) {
        RowState state = states.get(spec.id);
        if (state == null) { state = new RowState(); states.put(spec.id, state); }
        return state;
    }

    private void ensureLoaded() {
        long now = System.currentTimeMillis();
        for (RowSpec spec : specs) {
            RowState state = stateOf(spec);
            if (!state.loading && now >= state.retryAt) refresh(spec, state);
        }
    }

    private void refresh(RowSpec spec, RowState state) {
        if (BuildConfig.TMDB_KEY.isEmpty()) {
            state.retryAt = System.currentTimeMillis() + 60000;
            renderRows();
            return;
        }
        state.loading = true;
        renderRows();
        // Old cards stay visible during a refresh; they are replaced as new ones arrive.
        rows.execute(() -> {
            Repository.Row result = repository.load(spec, cards -> {
                state.latest = cards;
                runOnUiThread(() -> queueProgress(state));
            });
            runOnUiThread(() -> {
                if (destroyed) return;
                state.loading = false;
                state.retryAt = System.currentTimeMillis() + (result.failed || result.cards.isEmpty() ? 60000 : DiskStore.SIX_HOURS);
                state.fetched = new ArrayList<>(result.cards);
                renderRows();
            });
        });
    }

    /** Cards stream in one by one; the screen takes them a few times a second instead of on every card. */
    private void queueProgress(RowState state) {
        if (destroyed || !state.loading || state.progressQueued) return;
        state.progressQueued = true;
        handler.postDelayed(() -> {
            state.progressQueued = false;
            if (destroyed || !state.loading) return;
            state.fetched = state.latest;
            renderRows();
        }, PROGRESS_COALESCE_MS);
    }

    private void renderRows() {
        int year = LocalDate.now().getYear();
        List<RowsAdapter.RowItem> next = new ArrayList<>();
        boolean fetchedAny = false;
        for (RowSpec spec : specs) {
            RowState state = stateOf(spec);
            List<Card> shown = filters.apply(state.fetched, year);
            fetchedAny |= !state.fetched.isEmpty();
            if (!shown.isEmpty()) next.add(new RowsAdapter.RowItem(spec, shown));
            else if (state.loading && state.fetched.isEmpty()) next.add(new RowsAdapter.RowItem(spec, Collections.emptyList()));
        }
        rowsAdapter.submit(next);
        String message = "";
        if (next.isEmpty()) {
            if (BuildConfig.TMDB_KEY.isEmpty()) message = "Falta la clave de TMDB. Configura secrets.properties y vuelve a compilar.";
            else if (fetchedAny) message = "No hay títulos con estos filtros. Abre Filtros y pulsa Limpiar para ver más.";
            else message = "No encontramos títulos por ahora. Vuelve a intentarlo en unos minutos.";
        }
        emptyMessage.setText(message);
        emptyMessage.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
        if (heroCard == null && !next.isEmpty() && !next.get(0).cards.isEmpty()) {
            heroCard = next.get(0).cards.get(0);
            hero.show(heroCard, genreNames, ratingFor(heroCard));
        }
    }

    // RowsAdapter.Host

    @Override public void onFocused(Card card) {
        heroCard = card;
        hero.show(card, genreNames, ratingFor(card));
        wantRatings(card);
    }

    @Override public String ratingFor(Card card) { return omdb.getOrDefault(card.title.key(), ""); }

    @Override public void wantRatings(Card card) {
        String key = card.title.key();
        if (omdb.containsKey(key) || !ratingsInFlight.add(key)) return;
        Title title = card.title;
        ratingsWorker.execute(() -> {
            String line = repository.ratings(title);
            runOnUiThread(() -> {
                if (destroyed) return;
                ratingsInFlight.remove(key);
                omdb.put(key, line);
                if (line.isEmpty()) return;
                rowsAdapter.ratingsArrived(rowsView, key);
                if (heroCard != null && heroCard.title.key().equals(key)) hero.showDetails(heroCard, genreNames, line);
            });
        });
    }

    /**
     * Streaming Availability is asked only now, for the title the user picked, to get the deep link of the chosen
     * service and country. Without a link the service app is simply launched.
     */
    @Override public void onChosen(Card card) {
        if (choosing) return;
        choosing = true;
        hero.setBusy(card);
        linkWorker.execute(() -> {
            Option chosen = card.choice.option;
            String link = Rules.linkFor(repository.links(card.title), chosen);
            Card target = new Card(card.title, new Choice(new Option(chosen.country, chosen.service, link)),
                card.ratings, card.options);
            runOnUiThread(() -> {
                choosing = false;
                if (destroyed) return;
                hero.showDetails(card, genreNames, ratingFor(card));
                launch(target);
            });
        });
    }

    /** Keeps the focused row at the top of the rows area, below the hero. */
    private final class RowsLayoutManager extends LinearLayoutManager {
        RowsLayoutManager() { super(PicksActivity.this, VERTICAL, false); }
        @Override public boolean requestChildRectangleOnScreen(RecyclerView parent, View child, android.graphics.Rect rect,
                                                              boolean immediate, boolean focusedChildRequested) {
            int dy = child.getTop() - parent.getPaddingTop();
            if (dy == 0) return false;
            if (immediate) parent.scrollBy(0, dy);
            else parent.smoothScrollBy(0, dy, new DecelerateInterpolator(), 260);
            return true;
        }
        @Override protected int getExtraLayoutSpace(RecyclerView.State state) { return ui.dp(300); }
    }

    private void launch(Card card) {
        if (card.choice.vpn()) Toast.makeText(this, "Conecta Windscribe a "
            + Rules.countryName(card.choice.option.country) + " primero", Toast.LENGTH_LONG).show();
        String link = Rules.appLink(card.choice.option.service, card.choice.option.link);
        String servicePackage = Rules.servicePackage(card.choice.option.service);
        if (!link.isEmpty()) {
            try {
                Uri uri = Uri.parse(link);
                boolean appScheme = "crunchyroll".equalsIgnoreCase(uri.getScheme());
                if ((appScheme || "https".equalsIgnoreCase(uri.getScheme())) && uri.getHost() != null) {
                    // TV service apps open the title only when the link is sent to their own package as a
                    // launcher would (source=30), in a fresh task: an already running instance otherwise
                    // receives it and stays on its home screen (checked with Netflix on a BRAVIA VH21).
                    Intent view = new Intent(Intent.ACTION_VIEW, uri)
                        .putExtra("source", "30")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK
                            | Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
                    Intent direct = new Intent(view).setPackage(servicePackage);
                    if (direct.resolveActivity(getPackageManager()) != null) {
                        startActivity(direct);
                        return;
                    }
                    if (view.resolveActivity(getPackageManager()) != null) {
                        startActivity(view);
                        return;
                    }
                }
            } catch (ActivityNotFoundException | SecurityException ignored) { /* Fall back to the installed TV service app. */ }
        }
        Intent fallback = getPackageManager().getLeanbackLaunchIntentForPackage(servicePackage);
        if (fallback != null) {
            try { startActivity(fallback); return; }
            catch (ActivityNotFoundException | SecurityException ignored) { }
        }
        Toast.makeText(this, "Instala o habilita " + Rules.serviceName(card.choice.option.service) + " para continuar.", Toast.LENGTH_LONG).show();
    }

    @Override public void onDestroy() {
        destroyed = true;
        handler.removeCallbacksAndMessages(null);
        rows.shutdownNow();
        ratingsWorker.shutdownNow();
        linkWorker.shutdownNow();
        repository.close();
        bitmaps.close();
        transport.close();
        super.onDestroy();
    }
}
