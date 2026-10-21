package com.gathin.picks;

import android.app.Activity;
import android.content.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import androidx.recyclerview.widget.*;
import java.io.File;
import java.time.Clock;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import com.gathin.picks.Models.*;

public final class PicksActivity extends Activity {
    private static final String[] HEADINGS = {"Tendencias globales", "Lo más popular en tus servicios", "Anime en tendencia",
        "Series coreanas y asiáticas"};
    private static final int ROWS = HEADINGS.length;
    private static final String[] TYPES = {"Todo", "Películas", "Series", "Anime"};
    private static final String[] YEARS = {"", "Últimos 2 años", "Todos"};
    private final ExecutorService rows = Executors.newFixedThreadPool(ROWS);
    private final CardsAdapter[] adapters = new CardsAdapter[ROWS];
    private final TextView[] states = new TextView[ROWS];
    private final boolean[] loading = new boolean[ROWS];
    private final long[] retryAt = new long[ROWS];
    // Unfiltered cards and the row's own status text; filters are applied on top without any new request.
    private final List<List<Card>> fetched = new ArrayList<>();
    private final String[] messages = new String[ROWS];
    private final TextView[] chips = new TextView[5];
    private Filters filters;
    private volatile Map<Integer, String> genreNames = Collections.emptyMap();
    private HttpTransport transport;
    private BitmapLoader bitmaps;
    private Repository repository;
    private JsonClient client;
    private boolean destroyed;

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        transport = new HttpTransport();
        DiskStore responseCache = new DiskStore(new File(getCacheDir(), "sources"), Clock.systemDefaultZone());
        // Availability and its quota ledger must survive OS cache eviction.
        DiskStore availabilityStore = new DiskStore(new File(getFilesDir(), "availability"), Clock.systemDefaultZone());
        client = new JsonClient(transport, responseCache);
        Sources.Tmdb tmdb = new TmdbSource(client, BuildConfig.TMDB_KEY);
        repository = new Repository(tmdb, new AvailabilitySource(transport, availabilityStore, BuildConfig.STREAMING_AVAILABILITY_KEY),
            new OmdbSource(client, tmdb, BuildConfig.OMDB_KEY), AnimeSources.create(client));
        bitmaps = new BitmapLoader(new File(getCacheDir(), "posters"), transport);
        filters = Filters.decode(getSharedPreferences("filters", MODE_PRIVATE).getString("value", null));
        for (int i = 0; i < ROWS; i++) { fetched.add(new ArrayList<>()); messages[i] = "Cargando…"; }
        buildScreen();
        rows.execute(() -> {
            Map<Integer, String> names = repository.genres();
            runOnUiThread(() -> { genreNames = names; updateChips(); });
        });
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private TextView text(String value, int sp, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        return view;
    }

    private void buildScreen() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(32), dp(16), dp(32), dp(10));
        root.setBackgroundColor(Color.rgb(10, 17, 27));
        TextView heading = text("Recomendados", 26, Color.WHITE);
        heading.setTypeface(null, Typeface.BOLD);
        root.addView(heading);
        root.addView(buildFilterBar());
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setFocusable(false);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        for (int i = 0; i < ROWS; i++) {
            TextView title = text(HEADINGS[i], 20, Color.WHITE);
            title.setPadding(0, dp(14), 0, dp(6));
            content.addView(title);
            states[i] = text("Cargando…", 15, Color.LTGRAY);
            content.addView(states[i]);
            RecyclerView row = new RecyclerView(this);
            row.setLayoutManager(new LinearLayoutManager(this, RecyclerView.HORIZONTAL, false));
            row.setItemAnimator(null);
            row.setClipToPadding(false);
            row.setPadding(dp(6), dp(8), dp(6), dp(8));
            row.setFocusable(false);
            row.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            adapters[i] = new CardsAdapter();
            row.setAdapter(adapters[i]);
            content.addView(row, new LinearLayout.LayoutParams(-1, dp(332)));
        }
        TextView footer = text("TMDB  ·  This product uses the TMDB API but is not endorsed or certified by TMDB.", 11, Color.GRAY);
        footer.setPadding(0, dp(8), 0, 0);
        root.addView(footer);
        setContentView(root);
    }

    @Override public void onResume() {
        super.onResume();
        long now = System.currentTimeMillis();
        boolean expired = now >= client.nextRefreshAt();
        if (expired) client.resetRefreshWindow();
        for (int i = 0; i < ROWS; i++) {
            if (!loading[i] && (expired || now >= retryAt[i])) refresh(i);
        }
    }

    private void refresh(int index) {
        if (BuildConfig.TMDB_KEY.isEmpty()) {
            messages[index] = "Falta la clave de TMDB. Configura secrets.properties y vuelve a compilar.";
            render(index);
            retryAt[index] = System.currentTimeMillis() + 60000;
            return;
        }
        loading[index] = true;
        messages[index] = "Cargando…";
        render(index);
        // Keep old cards visible during refresh; replace them as filtered results arrive.
        rows.execute(() -> {
            Repository.Row result = repository.load(index, cards -> runOnUiThread(() -> {
                if (!destroyed) {
                    fetched.set(index, cards);
                    messages[index] = "";
                    render(index);
                }
            }));
            runOnUiThread(() -> {
                if (destroyed) return;
                loading[index] = false;
                retryAt[index] = System.currentTimeMillis() + (result.failed || result.cards.isEmpty() ? 60000 : DiskStore.SIX_HOURS);
                fetched.set(index, new ArrayList<>(result.cards));
                messages[index] = result.message;
                render(index);
            });
        });
    }

    private void render(int index) {
        List<Card> shown = filters.apply(fetched.get(index), LocalDate.now().getYear());
        adapters[index].replace(shown);
        String message = messages[index];
        if (shown.isEmpty() && !fetched.get(index).isEmpty()) message = "Nada con estos filtros";
        states[index].setText(message);
        states[index].setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void filtersChanged() {
        getSharedPreferences("filters", MODE_PRIVATE).edit().putString("value", filters.encode()).apply();
        updateChips();
        for (int i = 0; i < ROWS; i++) render(i);
    }

    private LinearLayout buildFilterBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(0, dp(8), 0, dp(4));
        for (int i = 0; i < chips.length; i++) {
            final int which = i;
            TextView chip = text("", 14, Color.WHITE);
            chip.setPadding(dp(14), dp(8), dp(14), dp(8));
            chip.setFocusable(true);
            chip.setClickable(true);
            chip.setBackground(cardBackground(false));
            chip.setOnFocusChangeListener((view, focused) -> view.setBackground(cardBackground(focused)));
            chip.setOnClickListener(view -> chipPressed(which));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
            params.setMargins(0, 0, dp(10), 0);
            bar.addView(chip, params);
            chips[i] = chip;
        }
        updateChips();
        return bar;
    }

    private void updateChips() {
        int year = LocalDate.now().getYear();
        chips[0].setText("Tipo: " + TYPES[filters.type]);
        chips[1].setText(filters.services.isEmpty() ? "Servicio: Todos" : "Servicio: " + filters.services.size() + " de " + Rules.SERVICES.size());
        chips[2].setText(filters.includeVpn ? "Incluir VPN" : "Solo aquí");
        chips[3].setText("Año: " + (filters.year == Filters.YEAR_CURRENT ? Integer.toString(year) : YEARS[filters.year]));
        chips[4].setText("Género: " + (filters.genre == 0 ? "Todos" : genreName(filters.genre)));
    }

    private String genreName(int id) {
        String name = genreNames.get(id);
        return name == null ? Integer.toString(id) : name;
    }

    private void chipPressed(int which) {
        switch (which) {
            case 0: filters.type = (filters.type + 1) % TYPES.length; break;
            case 1: pickServices(); return;
            case 2: filters.includeVpn = !filters.includeVpn; break;
            case 3: filters.year = (filters.year + 1) % YEARS.length; break;
            default: filters.genre = nextGenre(); break;
        }
        filtersChanged();
    }

    /** Cycles Todos, then every genre present in the loaded cards, ordered by name. */
    private int nextGenre() {
        Map<String, Integer> present = new TreeMap<>();
        for (List<Card> row : fetched) for (Card card : row) for (int id : card.title.genres) present.put(genreName(id), id);
        List<Integer> order = new ArrayList<>();
        order.add(0);
        order.addAll(present.values());
        int at = order.indexOf(filters.genre);
        return order.get((at + 1) % order.size());
    }

    private void pickServices() {
        String[] names = new String[Rules.SERVICES.size()];
        boolean[] checked = new boolean[names.length];
        for (int i = 0; i < names.length; i++) {
            names[i] = Rules.serviceName(Rules.SERVICES.get(i));
            checked[i] = filters.services.contains(Rules.SERVICES.get(i));
        }
        new android.app.AlertDialog.Builder(this)
            .setTitle("Servicio")
            .setMultiChoiceItems(names, checked, (dialog, which, on) -> checked[which] = on)
            .setPositiveButton("Aceptar", (dialog, which) -> {
                filters.services.clear();
                for (int i = 0; i < checked.length; i++) if (checked[i]) filters.services.add(Rules.SERVICES.get(i));
                filtersChanged();
            })
            .setNegativeButton("Cancelar", null)
            .show();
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

    private GradientDrawable cardBackground(boolean focused) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(focused ? Color.rgb(32, 64, 72) : Color.rgb(22, 32, 46));
        background.setCornerRadius(dp(8));
        background.setStroke(dp(focused ? 3 : 1), focused ? Color.rgb(65, 214, 179) : Color.rgb(40, 53, 70));
        return background;
    }

    private final class Holder extends RecyclerView.ViewHolder {
        final ImageView poster;
        final TextView name, ratings, service, available;
        Holder(LinearLayout card) {
            super(card);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(9), dp(9), dp(9), dp(9));
            card.setFocusable(true);
            card.setClickable(true);
            card.setBackground(cardBackground(false));
            card.setOnFocusChangeListener((view, focused) -> view.setBackground(cardBackground(focused)));
            poster = new ImageView(PicksActivity.this);
            poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
            poster.setBackgroundColor(Color.rgb(12, 22, 32));
            card.addView(poster, new LinearLayout.LayoutParams(-1, dp(180)));
            name = text("", 15, Color.WHITE);
            name.setMaxLines(2);
            name.setMinLines(2);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            card.addView(name);
            ratings = text("", 11, Color.LTGRAY);
            ratings.setSingleLine(true);
            ratings.setEllipsize(android.text.TextUtils.TruncateAt.END);
            card.addView(ratings);
            service = text("", 13, Color.WHITE);
            card.addView(service);
            available = text("", 12, Color.rgb(99, 228, 194));
            available.setMaxLines(2);
            card.addView(available);
        }
    }

    private final class CardsAdapter extends RecyclerView.Adapter<Holder> {
        private final List<Card> cards = new ArrayList<>();
        void replace(List<Card> next) {
            boolean samePrefix = next.size() >= cards.size();
            for (int i = 0; samePrefix && i < cards.size(); i++) samePrefix = cards.get(i).title.key().equals(next.get(i).title.key());
            int oldSize = cards.size();
            List<Card> old = new ArrayList<>(cards);
            cards.clear();
            cards.addAll(next);
            if (!samePrefix) notifyDataSetChanged();
            else {
                for (int i = 0; i < oldSize; i++) if (!old.get(i).sameContent(next.get(i))) notifyItemChanged(i);
                if (next.size() > oldSize) notifyItemRangeInserted(oldSize, next.size() - oldSize);
            }
        }
        @Override public Holder onCreateViewHolder(ViewGroup parent, int viewType) {
            LinearLayout card = new LinearLayout(PicksActivity.this);
            RecyclerView.LayoutParams params = new RecyclerView.LayoutParams(dp(196), -1);
            params.setMargins(dp(4), 0, dp(8), 0);
            card.setLayoutParams(params);
            return new Holder(card);
        }
        @Override public void onBindViewHolder(Holder holder, int position) {
            Card card = cards.get(position);
            holder.name.setText(card.title.name);
            holder.ratings.setText(card.ratings.isEmpty() ? "Sin calificación" : card.ratings);
            holder.service.setText(Rules.serviceName(card.choice.option.service));
            holder.available.setText(card.choice.label());
            holder.poster.setContentDescription(card.title.name);
            holder.itemView.setContentDescription(card.title.name + ", " + card.ratings + ", "
                + Rules.serviceName(card.choice.option.service) + ", " + card.choice.label());
            holder.itemView.setOnClickListener(view -> launch(card));
            bitmaps.load(card.title.poster, holder.poster);
        }
        @Override public void onViewRecycled(Holder holder) {
            holder.poster.setTag(null);
            holder.poster.setImageDrawable(null);
        }
        @Override public int getItemCount() { return cards.size(); }
    }

    @Override public void onDestroy() {
        destroyed = true;
        rows.shutdownNow();
        repository.close();
        bitmaps.close();
        transport.close();
        super.onDestroy();
    }
}
