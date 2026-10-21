package com.gathin.picks;

import android.graphics.*;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.util.Map;
import com.gathin.picks.Models.*;

/**
 * The top of the screen: the focused title's backdrop (crossfaded, loaded after a short pause so fast scrolling
 * does not decode every card), a service-tinted ambient glow, a scrim and the title's details.
 */
final class HeroView extends FrameLayout {
    private static final long ART_DEBOUNCE_MS = 150;
    private static final long SHOW_DEBOUNCE_MS = 70;
    private static final long CROSSFADE_MS = 400;

    private final Ui ui;
    private final BitmapLoader bitmaps;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ImageView base, top;
    private final GlowView glow;
    private final TextView service, badge, title, meta, overview, watch;
    private int watchColor = Ui.ACCENT;
    private final int artWidth;
    private String wanted = "";
    private Runnable pendingArt, pendingShow;
    private java.util.concurrent.Future<?> artTask;
    private String shownKey = "";

    HeroView(Ui ui, BitmapLoader bitmaps) {
        super(ui.context);
        this.ui = ui;
        this.bitmaps = bitmaps;
        artWidth = Math.min(1280, ui.context.getResources().getDisplayMetrics().widthPixels);
        setBackgroundColor(Ui.BG);
        base = art();
        top = art();
        glow = new GlowView(ui.context);
        addView(glow, new LayoutParams(-1, -1));
        View scrim = new View(ui.context);
        scrim.setBackground(scrimDrawable());
        addView(scrim, new LayoutParams(-1, -1));

        LinearLayout column = new LinearLayout(ui.context);
        column.setOrientation(LinearLayout.VERTICAL);
        LinearLayout badges = new LinearLayout(ui.context);
        badges.setOrientation(LinearLayout.HORIZONTAL);
        badges.setGravity(Gravity.CENTER_VERTICAL);
        service = ui.text("", 20, Ui.TEXT, ui.medium);
        service.setPadding(ui.dp(14), ui.dp(7), ui.dp(16), ui.dp(7));
        service.setCompoundDrawablePadding(ui.dp(8));
        service.setBackground(ui.rounded(0x59000000, 18));
        badges.addView(service);
        badge = ui.text("", 20, 0xFF101010, ui.medium);
        badge.setPadding(ui.dp(14), ui.dp(7), ui.dp(14), ui.dp(7));
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(-2, -2);
        badgeParams.setMarginStart(ui.dp(10));
        badges.addView(badge, badgeParams);
        column.addView(badges);

        title = ui.text("", 42, Ui.TEXT, ui.medium);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-1, -2);
        titleParams.topMargin = ui.dp(14);
        column.addView(title, titleParams);
        meta = ui.text("", 21, Ui.TEXT, ui.regular);
        meta.setSingleLine(true);
        meta.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams metaParams = new LinearLayout.LayoutParams(-1, -2);
        metaParams.topMargin = ui.dp(10);
        column.addView(meta, metaParams);
        overview = ui.text("", 20, Ui.TEXT, ui.regular);
        overview.setMaxLines(2);
        overview.setEllipsize(TextUtils.TruncateAt.END);
        overview.setLineSpacing(0, 1.15f);
        LinearLayout.LayoutParams overviewParams = new LinearLayout.LayoutParams(-1, -2);
        overviewParams.topMargin = ui.dp(10);
        column.addView(overview, overviewParams);
        watch = ui.text("", 26, Ui.TEXT, ui.medium);
        watch.setGravity(Gravity.CENTER);
        watch.setMinHeight(ui.dp(64));
        watch.setPadding(ui.dp(34), ui.dp(12), ui.dp(34), ui.dp(12));
        watch.setFocusable(true);
        watch.setId(View.generateViewId());
        watch.setClickable(true);
        ui.prepareGlow(watch);
        watch.setOnFocusChangeListener((v, focused) -> { paintWatch(); ui.focusMotion(v, focused, Ui.FOCUS_SCALE); });
        LinearLayout.LayoutParams watchParams = new LinearLayout.LayoutParams(-2, -2);
        watchParams.topMargin = ui.dp(14);
        column.addView(watch, watchParams);

        LayoutParams columnParams = new LayoutParams(ui.dp(780), -2, Gravity.BOTTOM | Gravity.START);
        columnParams.setMargins(ui.dp(48), 0, 0, ui.dp(16));
        addView(column, columnParams);
        showEmpty();
    }

    private ImageView art() {
        ImageView view = new ImageView(ui.context);
        view.setScaleType(ImageView.ScaleType.CENTER_CROP);
        addView(view, new LayoutParams(-1, -1));
        return view;
    }

    /** The launcher's scrim: dark on the text side and at the bottom, plus a soft top for the tabs. */
    private Drawable scrimDrawable() {
        int w = 480, h = 270;
        Bitmap bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint();
        paint.setShader(new LinearGradient(0, 0, w, 0, new int[]{0xF2060406, 0xB3060406, 0x00060406},
            new float[]{0f, 0.55f, 0.92f}, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(new LinearGradient(0, 0, 0, h, new int[]{0x00060406, 0x66060406, 0xE6060406, 0xFF060406},
            new float[]{0f, 0.4f, 0.8f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(new LinearGradient(0, 0, 0, h, new int[]{0xA6060406, 0x00060406}, new float[]{0f, 0.28f},
            Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);
        BitmapDrawable scrim = new BitmapDrawable(getResources(), bitmap);
        scrim.setGravity(Gravity.FILL);
        return scrim;
    }

    private void showEmpty() {
        service.setVisibility(GONE);
        badge.setVisibility(GONE);
        title.setText("Recomendados");
        meta.setText("");
        overview.setText("");
        watch.setVisibility(GONE);
    }

    /** Shows a card's details at once; its backdrop follows after the debounce. */
    void show(Card card, Map<Integer, String> genreNames, String omdb) {
        // Holding a key moves focus every ~100 ms; laying out five text views per step is wasted work, so only
        // the card the focus settles on (after a very short pause) is drawn. The backdrop waits a little longer.
        if (pendingShow != null) handler.removeCallbacks(pendingShow);
        if (card.title.key().equals(shownKey)) { pendingShow = null; return; }
        pendingShow = () -> {
            pendingShow = null;
            shownKey = card.title.key();
            showDetails(card, genreNames, omdb);
            glow.tintTo(Rules.serviceColor(card.choice.option.service));
            requestArt(card.title.heroUrl());
        };
        handler.postDelayed(pendingShow, SHOW_DEBOUNCE_MS);
    }

    /** First card of a screen: no need to wait. */
    void showNow(Card card, Map<Integer, String> genreNames, String omdb) {
        if (pendingShow != null) handler.removeCallbacks(pendingShow);
        pendingShow = null;
        shownKey = card.title.key();
        showDetails(card, genreNames, omdb);
        glow.tintTo(Rules.serviceColor(card.choice.option.service));
        requestArt(card.title.heroUrl());
    }

    /** Updates text only, for example when ratings arrive for the title already shown. */
    void showDetails(Card card, Map<Integer, String> genreNames, String omdb) {
        String serviceKey = card.choice.option.service;
        service.setVisibility(VISIBLE);
        service.setText(Rules.serviceName(serviceKey));
        service.setCompoundDrawablesRelativeWithIntrinsicBounds(ui.dot(Rules.serviceColor(serviceKey), 16), null, null, null);
        badge.setVisibility(VISIBLE);
        badge.setText(Format.badge(card.choice));
        badge.setBackground(ui.rounded(card.choice.vpn() ? Ui.AMBER : Ui.GREEN, 18));
        title.setText(card.title.name);
        meta.setText(Format.metaLine(card.title, genreNames, omdb));
        overview.setText(card.title.overview.isEmpty() ? "Sin sinopsis disponible." : card.title.overview);
        watchColor = Rules.serviceColor(serviceKey);
        watch.setVisibility(VISIBLE);
        watch.setText("▶  Ver en " + Rules.serviceName(serviceKey));
        paintWatch();
    }

    void setBusy(Card card) { watch.setText("Abriendo " + Rules.serviceName(card.choice.option.service) + "…"); }

    TextView watchButton() { return watch; }

    private void paintWatch() {
        watch.setBackground(ui.rounded(Ui.darken(watchColor, 0.62f), 16, watch.hasFocus() ? 0xFFFFFFFF : 0x00000000, Ui.FOCUS_BORDER));
    }

    private void requestArt(String url) {
        if (url.equals(wanted)) return;
        wanted = url;
        if (pendingArt != null) handler.removeCallbacks(pendingArt);
        pendingArt = null;
        // A backdrop already being decoded for a card the focus has left is wasted CPU: drop it.
        if (artTask != null) artTask.cancel(true);
        artTask = null;
        if (url.isEmpty()) {
            base.setImageDrawable(null);
            top.animate().cancel();
            top.animate().alpha(0f).setDuration(CROSSFADE_MS).start();
            return;
        }
        pendingArt = () -> artTask = bitmaps.load(url, artWidth, 720, bitmap -> { if (url.equals(wanted)) crossfade(bitmap); });
        handler.postDelayed(pendingArt, ART_DEBOUNCE_MS);
    }

    private void crossfade(Bitmap bitmap) {
        top.animate().cancel();
        // The picture on screen becomes the base so the new one fades in over it, not over black.
        base.setImageDrawable(top.getDrawable());
        top.setImageBitmap(bitmap);
        top.setAlpha(0f);
        top.animate().alpha(1f).setDuration(CROSSFADE_MS).start();
    }

    @Override protected void onDetachedFromWindow() {
        handler.removeCallbacksAndMessages(null);
        super.onDetachedFromWindow();
    }
}
