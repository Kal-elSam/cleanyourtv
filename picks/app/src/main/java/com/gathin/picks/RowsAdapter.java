package com.gathin.picks;

import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Parcelable;
import android.text.TextUtils;
import android.view.*;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.*;
import androidx.recyclerview.widget.*;
import java.util.*;
import com.gathin.picks.Models.*;

/** The vertical list of rows; each row is a horizontal list of 16:9 cards, or shimmer placeholders while loading. */
final class RowsAdapter extends RecyclerView.Adapter<RowsAdapter.RowHolder> {
    interface Host {
        void onFocused(Card card);
        void onChosen(Card card);
        /** OMDb ratings line already fetched for the card's title, "" if none yet. */
        String ratingFor(Card card);
        /** Asks for the ratings of a title that is on screen; the host refreshes the card when they arrive. */
        void wantRatings(Card card);
        /** Up from the first row: the hero's watch button. */
        void focusHero();
    }

    /** One visible row. No cards means a skeleton row. */
    static final class RowItem {
        final RowSpec spec;
        final List<Card> cards;
        RowItem(RowSpec spec, List<Card> cards) {
            this.spec = spec;
            this.cards = Collections.unmodifiableList(new ArrayList<>(cards));
        }
    }

    private static final int CARD_WIDTH = 300, ART_HEIGHT = 170, SKELETON_CARDS = 8;
    private static final Object CARDS_CHANGED = new Object(), RATINGS_CHANGED = new Object();

    private final Ui ui;
    private final BitmapLoader bitmaps;
    private final Host host;
    private final List<RowItem> items = new ArrayList<>();
    private final Map<String, Parcelable> scrollStates = new HashMap<>();
    private final RecyclerView.RecycledViewPool cardPool = new RecyclerView.RecycledViewPool();

    RowsAdapter(Ui ui, BitmapLoader bitmaps, Host host) {
        this.ui = ui;
        this.bitmaps = bitmaps;
        this.host = host;
        setHasStableIds(true);
        cardPool.setMaxRecycledViews(0, 24);
        cardPool.setMaxRecycledViews(1, 16);
    }

    int rowHeight() { return ui.dp(46 + 14 + ART_HEIGHT + 12 + 28 + 6 + 26 + 18); }

    void submit(List<RowItem> next) {
        List<RowItem> old = new ArrayList<>(items);
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override public int getOldListSize() { return old.size(); }
            @Override public int getNewListSize() { return next.size(); }
            @Override public boolean areItemsTheSame(int a, int b) { return old.get(a).spec.id.equals(next.get(b).spec.id); }
            @Override public boolean areContentsTheSame(int a, int b) { return sameCards(old.get(a).cards, next.get(b).cards); }
            @Override public Object getChangePayload(int a, int b) { return CARDS_CHANGED; }
        });
        items.clear();
        items.addAll(next);
        diff.dispatchUpdatesTo(this);
    }

    private static boolean sameCards(List<Card> a, List<Card> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!a.get(i).title.key().equals(b.get(i).title.key()) || !a.get(i).sameContent(b.get(i))) return false;
        return true;
    }

    /** Re-draws the cards of one title (its ratings arrived) without touching focus or scroll. */
    void ratingsArrived(RecyclerView rows, String key) {
        for (int i = 0; i < rows.getChildCount(); i++) {
            RecyclerView.ViewHolder holder = rows.getChildViewHolder(rows.getChildAt(i));
            if (holder instanceof RowHolder) ((RowHolder) holder).cards.ratingsArrived(key);
        }
    }

    @Override public long getItemId(int position) { return items.get(position).spec.id.hashCode(); }
    @Override public int getItemCount() { return items.size(); }

    @Override public RowHolder onCreateViewHolder(ViewGroup parent, int viewType) {
        LinearLayout row = new LinearLayout(ui.context);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        row.setLayoutParams(new RecyclerView.LayoutParams(-1, rowHeight()));
        TextView heading = ui.text("", 26, Ui.TEXT, ui.medium);
        heading.setPadding(ui.dp(48), ui.dp(8), 0, ui.dp(6));
        row.addView(heading);
        RecyclerView cards = new RecyclerView(ui.context);
        cards.setLayoutManager(new CardsLayoutManager());
        cards.setItemAnimator(null);
        cards.setClipChildren(false);
        cards.setClipToPadding(false);
        cards.setHasFixedSize(true);
        cards.setItemViewCacheSize(8);
        cards.setRecycledViewPool(cardPool);
        cards.setOverScrollMode(View.OVER_SCROLL_NEVER);
        // Room for the focus scale and glow on every side; the first card still sits on the 48 margin.
        cards.setPadding(ui.dp(48), ui.dp(14), ui.dp(48), ui.dp(14));
        row.addView(cards, new LinearLayout.LayoutParams(-1, -1));
        return new RowHolder(row, heading, cards);
    }

    @Override public void onBindViewHolder(RowHolder holder, int position) {
        RowItem item = items.get(position);
        holder.heading.setText(item.spec.heading);
        holder.rowId = item.spec.id;
        holder.cards.submit(item.cards);
        Parcelable saved = scrollStates.get(item.spec.id);
        if (saved != null) holder.recycler.getLayoutManager().onRestoreInstanceState(saved);
        else holder.recycler.scrollToPosition(0);
    }

    @Override public void onBindViewHolder(RowHolder holder, int position, List<Object> payloads) {
        if (payloads.contains(CARDS_CHANGED)) holder.cards.submit(items.get(position).cards);
        else onBindViewHolder(holder, position);
    }

    @Override public void onViewRecycled(RowHolder holder) {
        if (holder.rowId != null) scrollStates.put(holder.rowId, holder.recycler.getLayoutManager().onSaveInstanceState());
    }

    final class RowHolder extends RecyclerView.ViewHolder {
        final TextView heading;
        final RecyclerView recycler;
        final CardsAdapter cards = new CardsAdapter(this);
        String rowId;
        RowHolder(View itemView, TextView heading, RecyclerView recycler) {
            super(itemView);
            this.heading = heading;
            this.recycler = recycler;
            recycler.setAdapter(cards);
        }
    }

    /**
     * Keeps the focused card on the left margin. While keys repeat, each new target restarts the scroll, so the
     * easing is linear then: a decelerating restart on every card is what made a held key stutter.
     */
    private final class CardsLayoutManager extends LinearLayoutManager {
        private long lastRequest;
        CardsLayoutManager() {
            super(ui.context, HORIZONTAL, false);
            setInitialPrefetchItemCount(5);
        }
        @Override public boolean requestChildRectangleOnScreen(RecyclerView parent, View child, Rect rect,
                                                              boolean immediate, boolean focusedChildRequested) {
            int dx = child.getLeft() - parent.getPaddingLeft();
            if (dx == 0) return false;
            if (immediate) { parent.scrollBy(dx, 0); return true; }
            long now = android.os.SystemClock.uptimeMillis();
            boolean repeating = now - lastRequest < 350;
            lastRequest = now;
            parent.smoothScrollBy(dx, 0, repeating ? new LinearInterpolator() : new DecelerateInterpolator(),
                repeating ? 170 : 240);
            return true;
        }
        // Three cards beyond the edge stay laid out, so the next focus target always exists.
        @Override protected int getExtraLayoutSpace(RecyclerView.State state) { return ui.dp(CARD_WIDTH * 3); }
    }

    private static final int TYPE_CARD = 0, TYPE_SKELETON = 1;

    final class CardsAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private final List<Card> cards = new ArrayList<>();
        private final RowHolder owner;

        CardsAdapter(RowHolder owner) { this.owner = owner; }

        void submit(List<Card> next) {
            List<Card> old = new ArrayList<>(cards);
            if (old.isEmpty() != next.isEmpty()) {
                // Skeleton and card views differ; swap wholesale.
                cards.clear();
                cards.addAll(next);
                notifyDataSetChanged();
                return;
            }
            DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
                @Override public int getOldListSize() { return old.size(); }
                @Override public int getNewListSize() { return next.size(); }
                @Override public boolean areItemsTheSame(int a, int b) { return old.get(a).title.key().equals(next.get(b).title.key()); }
                @Override public boolean areContentsTheSame(int a, int b) { return old.get(a).sameContent(next.get(b)); }
            });
            cards.clear();
            cards.addAll(next);
            diff.dispatchUpdatesTo(this);
        }

        void ratingsArrived(String key) {
            for (int i = 0; i < cards.size(); i++) if (cards.get(i).title.key().equals(key)) notifyItemChanged(i, RATINGS_CHANGED);
        }

        @Override public int getItemViewType(int position) { return cards.isEmpty() ? TYPE_SKELETON : TYPE_CARD; }
        @Override public int getItemCount() { return cards.isEmpty() ? SKELETON_CARDS : cards.size(); }

        @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            return viewType == TYPE_SKELETON ? new SkeletonHolder() : new CardHolder(this);
        }

        @Override public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) {
            if (holder instanceof CardHolder) ((CardHolder) holder).bind(cards.get(position));
        }

        @Override public void onBindViewHolder(RecyclerView.ViewHolder holder, int position, List<Object> payloads) {
            if (holder instanceof CardHolder && payloads.contains(RATINGS_CHANGED)) ((CardHolder) holder).bindRating();
            else onBindViewHolder(holder, position);
        }

        @Override public void onViewRecycled(RecyclerView.ViewHolder holder) {
            if (holder instanceof CardHolder) ((CardHolder) holder).release();
        }
    }

    private RecyclerView.LayoutParams cardParams() {
        RecyclerView.LayoutParams params = new RecyclerView.LayoutParams(ui.dp(CARD_WIDTH), -2);
        params.setMarginEnd(ui.dp(16));
        return params;
    }

    private final class SkeletonHolder extends RecyclerView.ViewHolder {
        SkeletonHolder() {
            super(skeleton());
        }
    }

    private View skeleton() {
        LinearLayout root = new LinearLayout(ui.context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutParams(cardParams());
        root.addView(new ShimmerView(ui.context, ui.dp(14)), new LinearLayout.LayoutParams(-1, ui.dp(ART_HEIGHT)));
        LinearLayout.LayoutParams name = new LinearLayout.LayoutParams(ui.dp(190), ui.dp(14));
        name.topMargin = ui.dp(14);
        root.addView(new ShimmerView(ui.context, ui.dp(5)), name);
        LinearLayout.LayoutParams sub = new LinearLayout.LayoutParams(ui.dp(110), ui.dp(11));
        sub.topMargin = ui.dp(8);
        root.addView(new ShimmerView(ui.context, ui.dp(5)), sub);
        return root;
    }

    private final class CardHolder extends RecyclerView.ViewHolder {
        final FrameLayout artFrame;
        final ImageView art;
        final TextView serviceBadge, vpnPill, name, sub;
        final GradientDrawable ring;
        Card card;

        CardHolder(CardsAdapter adapter) {
            super(new LinearLayout(ui.context));
            LinearLayout root = (LinearLayout) itemView;
            root.setOrientation(LinearLayout.VERTICAL);
            root.setClipChildren(false);
            root.setLayoutParams(cardParams());
            root.setFocusable(true);
            root.setClickable(true);

            artFrame = new FrameLayout(ui.context);
            artFrame.setBackgroundColor(Ui.TILE);
            artFrame.setClipToOutline(true);
            final float radius = ui.dp(14);
            artFrame.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View view, android.graphics.Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
                }
            });
            if (Build.VERSION.SDK_INT >= 28) {
                artFrame.setOutlineSpotShadowColor(0xFFFFFFFF);
                artFrame.setOutlineAmbientShadowColor(0xFFFFFFFF);
            }
            art = new ImageView(ui.context);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            artFrame.addView(art, new FrameLayout.LayoutParams(-1, -1));
            serviceBadge = ui.text("", 16, 0xFFFFFFFF, ui.medium);
            serviceBadge.setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4));
            FrameLayout.LayoutParams badgeParams = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
            badgeParams.setMargins(ui.dp(8), ui.dp(8), 0, 0);
            artFrame.addView(serviceBadge, badgeParams);
            vpnPill = ui.text("VPN", 16, 0xFF101010, ui.medium);
            vpnPill.setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4));
            vpnPill.setBackground(ui.rounded(Ui.AMBER, 8));
            FrameLayout.LayoutParams vpnParams = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
            vpnParams.setMargins(0, ui.dp(8), ui.dp(8), 0);
            artFrame.addView(vpnPill, vpnParams);
            ring = ui.rounded(0x00000000, 14, 0xFFFFFFFF, Ui.FOCUS_BORDER);
            ring.setAlpha(0);
            artFrame.setForeground(ring);
            root.addView(artFrame, new LinearLayout.LayoutParams(-1, ui.dp(ART_HEIGHT)));

            name = ui.text("", 22, Ui.TEXT, ui.medium);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(-1, -2);
            nameParams.topMargin = ui.dp(12);
            root.addView(name, nameParams);
            sub = ui.text("", 20, Ui.TEXT_DIM, ui.regular);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-1, -2);
            subParams.topMargin = ui.dp(6);
            root.addView(sub, subParams);

            root.setOnFocusChangeListener((view, focused) -> {
                float scale = focused ? Ui.FOCUS_SCALE : 1f;
                view.animate().scaleX(scale).scaleY(scale).setDuration(150).start();
                // Raising the card keeps it above its neighbours; the white shadow is the glow, the ring the border.
                view.setTranslationZ(focused ? ui.dp(1) : 0);
                artFrame.animate().translationZ(focused ? ui.dp(14) : 0).setDuration(150).start();
                ring.setAlpha(focused ? 255 : 0);
                artFrame.invalidate();
                if (focused && card != null) host.onFocused(card);
            });
            // The focus never leaves the grid by accident: edges swallow the key, the first row hands Up to the hero.
            root.setOnKeyListener((view, keyCode, event) -> {
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                int direction;
                switch (keyCode) {
                    case KeyEvent.KEYCODE_DPAD_LEFT: direction = FocusRules.LEFT; break;
                    case KeyEvent.KEYCODE_DPAD_RIGHT: direction = FocusRules.RIGHT; break;
                    case KeyEvent.KEYCODE_DPAD_UP: direction = FocusRules.UP; break;
                    case KeyEvent.KEYCODE_DPAD_DOWN: direction = FocusRules.DOWN; break;
                    default: return false;
                }
                switch (FocusRules.cardKey(direction, getBindingAdapterPosition(), adapter.getItemCount(),
                        adapter.owner.getBindingAdapterPosition(), RowsAdapter.this.getItemCount())) {
                    case SWALLOW: return true;
                    case HERO: host.focusHero(); return true;
                    default: return false;
                }
            });
            root.setOnClickListener(view -> { if (card != null) host.onChosen(card); });
        }

        void bind(Card next) {
            card = next;
            Title title = next.title;
            String service = next.choice.option.service;
            name.setText(title.name);
            serviceBadge.setText(Rules.badgeName(service));
            serviceBadge.setBackground(ui.rounded(Ui.darken(Rules.serviceColor(service), 0.62f), 10));
            vpnPill.setVisibility(next.choice.vpn() ? View.VISIBLE : View.GONE);
            bindRating();
            itemView.setContentDescription(title.name + ", " + Rules.serviceName(service) + ", " + Format.badge(next.choice));
            bitmaps.load(title.cardArt(), art, ui.dp(CARD_WIDTH), ui.dp(ART_HEIGHT));
            host.wantRatings(next);
        }

        void bindRating() {
            if (card == null) return;
            String rating = Format.cardRating(card.title, host.ratingFor(card));
            String year = card.title.year > 0 ? Integer.toString(card.title.year) : "";
            sub.setText(year.isEmpty() ? rating : rating.isEmpty() ? year : year + " · " + rating);
        }

        void release() {
            card = null;
            bitmaps.cancel(art);
            art.animate().cancel();
            art.setTag(null);
            art.setImageDrawable(null);
        }
    }
}
