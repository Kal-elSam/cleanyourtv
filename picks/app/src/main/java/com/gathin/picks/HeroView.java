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
    private static final long CROSSFADE_MS = 250;

    private final Ui ui;
    private final BitmapLoader bitmaps;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ImageView base, top;
    private final GlowView glow;
    private final TextView service, badge, title, meta, overview, hint;
    private final int artWidth;
    private String wanted = "";
    private Runnable pendingArt;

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
        service = ui.text("", 15, Ui.TEXT, ui.medium);
        service.setPadding(ui.dp(12), ui.dp(6), ui.dp(14), ui.dp(6));
        service.setCompoundDrawablePadding(ui.dp(8));
        service.setBackground(ui.rounded(0x33FFFFFF, 14));
        badges.addView(service);
        badge = ui.text("", 14, 0xFF101010, ui.medium);
        badge.setPadding(ui.dp(12), ui.dp(6), ui.dp(12), ui.dp(6));
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(-2, -2);
        badgeParams.setMarginStart(ui.dp(10));
        badges.addView(badge, badgeParams);
        column.addView(badges);

        title = ui.text("", 40, Ui.TEXT, ui.medium);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-1, -2);
        titleParams.topMargin = ui.dp(14);
        column.addView(title, titleParams);
        meta = ui.text("", 17, Ui.TEXT_DIM, ui.regular);
        meta.setSingleLine(true);
        meta.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams metaParams = new LinearLayout.LayoutParams(-1, -2);
        metaParams.topMargin = ui.dp(10);
        column.addView(meta, metaParams);
        overview = ui.text("", 16, Ui.TEXT_DIM, ui.light);
        overview.setMaxLines(3);
        overview.setEllipsize(TextUtils.TruncateAt.END);
        overview.setLineSpacing(0, 1.15f);
        LinearLayout.LayoutParams overviewParams = new LinearLayout.LayoutParams(-1, -2);
        overviewParams.topMargin = ui.dp(10);
        column.addView(overview, overviewParams);
        hint = ui.text("", 14, Ui.TEXT_FAINT, ui.regular);
        LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(-1, -2);
        hintParams.topMargin = ui.dp(12);
        column.addView(hint, hintParams);

        LayoutParams columnParams = new LayoutParams(ui.dp(640), -2, Gravity.BOTTOM | Gravity.START);
        columnParams.setMargins(ui.dp(48), 0, 0, ui.dp(22));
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
        paint.setShader(new LinearGradient(0, 0, w, 0, new int[]{0xE0060406, 0x66060406, 0x00060406},
            new float[]{0f, 0.45f, 0.8f}, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(new LinearGradient(0, 0, 0, h, new int[]{0x00060406, 0x00060406, 0xCC060406, 0xFF060406},
            new float[]{0f, 0.5f, 0.85f, 1f}, Shader.TileMode.CLAMP));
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
        hint.setText("");
    }

    /** Shows a card's details at once; its backdrop follows after the debounce. */
    void show(Card card, Map<Integer, String> genreNames, String omdb) {
        showDetails(card, genreNames, omdb);
        glow.tintTo(Rules.serviceColor(card.choice.option.service));
        requestArt(card.title.heroUrl());
    }

    /** Updates text only, for example when ratings arrive for the title already shown. */
    void showDetails(Card card, Map<Integer, String> genreNames, String omdb) {
        String serviceKey = card.choice.option.service;
        service.setVisibility(VISIBLE);
        service.setText(Rules.serviceName(serviceKey));
        service.setCompoundDrawablesRelativeWithIntrinsicBounds(ui.dot(Rules.serviceColor(serviceKey), 12), null, null, null);
        badge.setVisibility(VISIBLE);
        badge.setText(Format.badge(card.choice));
        badge.setBackground(ui.rounded(card.choice.vpn() ? Ui.AMBER : Ui.GREEN, 14));
        title.setText(card.title.name);
        meta.setText(Format.metaLine(card.title, genreNames, omdb));
        overview.setText(card.title.overview.isEmpty() ? "Sin sinopsis disponible." : card.title.overview);
        hint.setText("OK  ·  Ver en " + Rules.serviceName(serviceKey));
    }

    void setBusy(Card card) { hint.setText("Abriendo " + Rules.serviceName(card.choice.option.service) + "…"); }

    private void requestArt(String url) {
        if (url.equals(wanted)) return;
        wanted = url;
        if (pendingArt != null) handler.removeCallbacks(pendingArt);
        pendingArt = null;
        if (url.isEmpty()) {
            base.setImageDrawable(null);
            top.animate().cancel();
            top.animate().alpha(0f).setDuration(CROSSFADE_MS).start();
            return;
        }
        pendingArt = () -> bitmaps.load(url, artWidth, 720, bitmap -> { if (url.equals(wanted)) crossfade(bitmap); });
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
