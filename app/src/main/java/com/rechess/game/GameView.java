package com.rechess.game;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The whole Re:Chess interface, drawn on one canvas. */
public final class GameView extends View {
    static final String VERSION = "v1.0";
    static final int VERSION_CODE = 1;

    static final int S_HOME = 0, S_BOTS = 1, S_GAME = 2, S_ONLINE = 3, S_PROFILE = 4, S_SETTINGS = 5, S_SOON = 6, S_LEADER = 7;
    static final int P_NONE = 0, P_PROMO = 1, P_RESULT = 2, P_MENU = 3;

    final Context ctx;
    final Profile pf;
    final Net net;
    final Handler h = new Handler(Looper.getMainLooper());
    final ExecutorService think = Executors.newSingleThreadExecutor();
    int W, H;
    float u;
    int screen = S_HOME, popup = P_NONE;
    float anim, transT;
    long lastFrame;
    String toast;
    float toastT;
    Typeface fontBold = Typeface.DEFAULT_BOLD, fontTitle = Typeface.DEFAULT_BOLD;

    final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), sp = new Paint(Paint.ANTI_ALIAS_FLAG), tp = new Paint(Paint.ANTI_ALIAS_FLAG);
    final RectF rf = new RectF(), rf2 = new RectF();

    // ---- game state
    Match match;
    Engine engine, hintEngine;
    volatile boolean botThinking;
    int selSq = -1, hintFrom = -1, hintTo = -1, promoFrom = -1, promoTo = -1;
    final List<Integer> targets = new ArrayList<>();
    boolean flipped;
    /** reviewing an earlier position (-1 = live) */
    int reviewPly = -1;
    // move animation
    int animFrom = -1, animTo = -1, animPiece = -1;
    float animT = 1f;
    // dragging
    int dragSq = -1;
    float dragX, dragY;
    boolean dragging;
    Profile.Reward lastReward;
    float lowTimeBeep;

    // ---- bot setup
    int setupBot, setupColor, setupTime;

    public GameView(Context c) {
        super(c);
        ctx = c;
        pf = new Profile(new Store.Prefs(c.getSharedPreferences("rechess_profile", Context.MODE_PRIVATE)));
        L.en = !pf.thai;
        net = new Net(c);
        Sfx.init(c);
        Sfx.enabled = pf.sound;
        try {
            fontBold = Typeface.createFromAsset(c.getAssets(), "fonts/Kanit-SemiBold.ttf");
            fontTitle = Typeface.createFromAsset(c.getAssets(), "fonts/Kanit-BlackItalic.ttf");
        } catch (RuntimeException ignored) { }
        Dialogs.body = fontBold;
        Dialogs.title = fontTitle;
        tp.setTypeface(fontBold);
        setupBot = pf.lastBot;
        setupColor = pf.lastColor;
        setupTime = pf.lastTime;
        if (pf.name.isEmpty() && net.name != null) { pf.name = net.name; pf.save(); }
        setFocusable(true);
    }

    // ================================================================== frame loop
    @Override
    protected void onSizeChanged(int w, int hh, int ow, int oh) {
        W = w;
        H = hh;
        u = w / 1080f;
        PieceArt.clear();
    }

    final List<Btn> btns = new ArrayList<>();

    static final class Btn {
        final RectF r;
        final Runnable a;
        Btn(RectF r, Runnable a) { this.r = new RectF(r); this.a = a; }
    }

    @Override
    protected void onDraw(Canvas c) {
        if (W == 0) return;
        long now = System.nanoTime();
        float dt = lastFrame == 0 ? 0.016f : Math.min(0.05f, (now - lastFrame) / 1e9f);
        lastFrame = now;
        anim += dt;
        transT += dt;
        if (toastT > 0) toastT -= dt;
        if (animT < 1f) animT = Math.min(1f, animT + dt / 0.16f);
        btns.clear();
        scrollBegun = false;
        tick(dt);
        background(c);
        switch (screen) {
            case S_HOME: drawHome(c); break;
            case S_BOTS: drawBots(c); break;
            case S_GAME: drawGame(c); break;
            case S_ONLINE: drawOnline(c); break;
            case S_PROFILE: drawProfile(c); break;
            case S_SETTINGS: drawSettings(c); break;
            case S_LEADER: drawLeader(c); break;
            default: drawSoon(c);
        }
        switch (popup) {
            case P_PROMO: drawPromo(c); break;
            case P_RESULT: drawResult(c); break;
            case P_MENU: drawMenu(c); break;
            default:
        }
        if (toastT > 0 && toast != null) drawToast(c);
        postInvalidateOnAnimation();
    }

    void go(int s) {
        screen = s;
        popup = P_NONE;
        transT = 0;
        scrollY = 0;
        if (s == S_LEADER) loadLeader();
        if (s == S_ONLINE && net.signedIn()) net.sync(pf, null);
    }

    void showToast(String s) {
        toast = s;
        toastT = 2.6f;
    }

    boolean onBack() {
        if (popup != P_NONE && popup != P_RESULT) { popup = P_NONE; return true; }
        if (screen == S_GAME) {
            if (match != null && match.mode == Match.ONLINE && !match.over()) { popup = P_MENU; return true; }
            leaveGame();
            return true;
        }
        if (screen == S_ONLINE && searching) { cancelSearch(); return true; }
        if (screen != S_HOME) { go(S_HOME); return true; }
        return false;
    }

    void pauseGame() {
        if (match != null && match.mode != Match.ONLINE && !match.over()) {
            pf.resume = match.save();
            pf.save();
        }
    }

    // ================================================================== drawing helpers
    void background(Canvas c) {
        p.setShader(new LinearGradient(0, 0, 0, H, 0xFF0D1220, 0xFF19213A, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(null);
        // faint chequer pattern
        p.setColor(0x08FFFFFF);
        float s = 90 * u;
        for (int y = 0; y * s < H; y++) for (int x = 0; x * s < W; x++) if ((x + y) % 2 == 0) c.drawRect(x * s, y * s, x * s + s, y * s + s, p);
        p.setShader(new RadialGradient(W * 0.5f, H * 0.12f, W * 0.9f, 0x33F2C14E, 0x00F2C14E, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(null);
    }

    static int alpha(int c, int a) { return (c & 0x00FFFFFF) | (a << 24); }

    static int darken(int c, float f) {
        int r = (int) (((c >> 16) & 255) * f), g = (int) (((c >> 8) & 255) * f), b = (int) ((c & 255) * f);
        return (c & 0xFF000000) | (r << 16) | (g << 8) | b;
    }

    static int lighten(int c, float f) {
        int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        r += (int) ((255 - r) * f);
        g += (int) ((255 - g) * f);
        b += (int) ((255 - b) * f);
        return (c & 0xFF000000) | (r << 16) | (g << 8) | b;
    }

    void panel(Canvas c, RectF r, int color, float rad) {
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        c.drawRoundRect(r, rad, rad, p);
    }

    void card(Canvas c, RectF r, int accent, float rad) {
        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(r.left, r.top, r.left, r.bottom, 0xF0222C46, 0xF0151B2E, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, rad, rad, p);
        p.setShader(null);
        sp.setStyle(Paint.Style.STROKE);
        sp.setStrokeWidth(3 * u);
        sp.setColor(alpha(accent, 0x99));
        c.drawRoundRect(r, rad, rad, sp);
    }

    void text(Canvas c, String s, float x, float y, float size, int color, Paint.Align al, float maxW, boolean title) {
        if (s == null || s.isEmpty()) return;
        tp.setTypeface(title ? fontTitle : fontBold);
        tp.setTextSize(size);
        tp.setTextAlign(al);
        if (maxW > 0) {
            float w = tp.measureText(s);
            if (w > maxW) tp.setTextSize(size * maxW / w);
        }
        tp.setShader(null);
        tp.setColor(0x66000000);
        c.drawText(s, x, y + 3 * u, tp);
        tp.setColor(color);
        c.drawText(s, x, y, tp);
    }

    void text(Canvas c, String s, float x, float y, float size, int color, Paint.Align al, float maxW) { text(c, s, x, y, size, color, al, maxW, false); }

    void text(Canvas c, String s, float x, float y, float size, int color) { text(c, s, x, y, size, color, Paint.Align.CENTER, 0, false); }

    void button(Canvas c, RectF r, String label, int color, boolean on, Runnable a) {
        float press = 0;
        int col = on ? color : 0xFF3A4258;
        p.setStyle(Paint.Style.FILL);
        p.setShader(null);
        p.setColor(darken(col, 0.55f));
        float rad = Math.min(r.height() / 2, 34 * u);
        c.drawRoundRect(r.left, r.top + 6 * u, r.right, r.bottom + 6 * u, rad, rad, p);
        p.setShader(new LinearGradient(0, r.top, 0, r.bottom, lighten(col, 0.18f), col, Shader.TileMode.CLAMP));
        c.drawRoundRect(r.left, r.top + press, r.right, r.bottom + press, rad, rad, p);
        p.setShader(null);
        p.setColor(0x30FFFFFF);
        c.drawRoundRect(r.left + 8 * u, r.top + 6 * u, r.right - 8 * u, r.top + r.height() * 0.45f, rad * 0.8f, rad * 0.8f, p);
        text(c, label, r.centerX(), r.centerY() + Math.min(r.height() * 0.17f, 15 * u), Math.min(r.height() * 0.42f, 40 * u),
                on ? 0xFFFFFFFF : 0xFF8890A8, Paint.Align.CENTER, r.width() - 24 * u);
        if (on && a != null) btns.add(new Btn(r, () -> { Sfx.play(Sfx.CLICK); a.run(); }));
    }

    void chip(Canvas c, float x, float y, String label, int color) {
        tp.setTextSize(28 * u);
        tp.setTypeface(fontBold);
        float w = tp.measureText(label) + 44 * u;
        rf2.set(x - w / 2, y - 26 * u, x + w / 2, y + 26 * u);
        panel(c, rf2, alpha(color, 0x33), 26 * u);
        sp.setStyle(Paint.Style.STROKE);
        sp.setStrokeWidth(2 * u);
        sp.setColor(alpha(color, 0xAA));
        c.drawRoundRect(rf2, 26 * u, 26 * u, sp);
        text(c, label, x, y + 10 * u, 28 * u, color);
    }

    void coin(Canvas c, float x, float y, float r) {
        p.setShader(new RadialGradient(x - r * 0.3f, y - r * 0.3f, r * 1.3f, new int[]{0xFFFFF4C0, 0xFFF2C14E, 0xFFA8740C}, null, Shader.TileMode.CLAMP));
        c.drawCircle(x, y, r, p);
        p.setShader(null);
        sp.setStyle(Paint.Style.STROKE);
        sp.setStrokeWidth(r * 0.12f);
        sp.setColor(0xFF8A5A00);
        c.drawCircle(x, y, r * 0.72f, sp);
    }

    void header(Canvas c, String title) {
        rf.set(30 * u, 50 * u, 140 * u, 160 * u);
        button(c, rf, "<", 0xFF3B4A70, true, this::onBack);
        text(c, title, 170 * u, 128 * u, 58 * u, 0xFFFFFFFF, Paint.Align.LEFT, W - 480 * u, true);
        // coins
        String cs = String.valueOf(pf.coins);
        tp.setTextSize(34 * u);
        float w = tp.measureText(cs) + 110 * u;
        rf2.set(W - 40 * u - w, 70 * u, W - 40 * u, 140 * u);
        panel(c, rf2, 0xCC0A0E1A, 35 * u);
        coin(c, rf2.left + 38 * u, rf2.centerY(), 22 * u);
        text(c, cs, rf2.left + 72 * u, rf2.centerY() + 12 * u, 34 * u, 0xFFF2C14E, Paint.Align.LEFT, 0);
    }

    void drawToast(Canvas c) {
        float a = Math.min(1f, toastT / 0.3f);
        tp.setTextSize(32 * u);
        float w = Math.min(W - 80 * u, tp.measureText(toast) + 80 * u);
        rf.set(W / 2f - w / 2, H * 0.84f, W / 2f + w / 2, H * 0.84f + 90 * u);
        panel(c, rf, alpha(0xEE0A0E1A, (int) (0xEE * a)), 45 * u);
        text(c, toast, W / 2f, rf.centerY() + 11 * u, 32 * u, alpha(0xFFFFFFFF, (int) (255 * a)), Paint.Align.CENTER, w - 40 * u);
    }

    void dim(Canvas c) {
        p.setShader(null);
        p.setColor(0xB0000000);
        c.drawRect(0, 0, W, H, p);
        btns.add(new Btn(new RectF(0, 0, W, H), () -> { }));
    }

    void logo(Canvas c, float cx, float cy, float s) {
        // a knight in a gold ring
        p.setShader(new RadialGradient(cx, cy, s * 1.3f, 0x66F2C14E, 0x00F2C14E, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, s * 1.3f, p);
        p.setShader(null);
        sp.setStyle(Paint.Style.STROKE);
        sp.setStrokeWidth(s * 0.07f);
        sp.setShader(new LinearGradient(cx - s, cy - s, cx + s, cy + s, 0xFFFFF0B0, 0xFFC8901C, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, s * 0.92f, sp);
        sp.setShader(null);
        Bitmap kn = PieceArt.get(Board.KNIGHT, (int) (s * 1.5f), 1);
        c.drawBitmap(kn, cx - s * 0.75f, cy - s * 0.8f, null);
    }

    void avatar(Canvas c, float x, float y, float r, int color, String letter, int pieceCode) {
        p.setShader(new RadialGradient(x - r * 0.3f, y - r * 0.4f, r * 1.4f, lighten(color, 0.3f), darken(color, 0.45f), Shader.TileMode.CLAMP));
        c.drawCircle(x, y, r, p);
        p.setShader(null);
        sp.setStyle(Paint.Style.STROKE);
        sp.setStrokeWidth(r * 0.08f);
        sp.setColor(0xCCFFFFFF);
        c.drawCircle(x, y, r, sp);
        if (pieceCode >= 0) {
            Bitmap b = PieceArt.get(pieceCode, (int) (r * 1.5f), pf.pieceSet);
            c.drawBitmap(b, x - r * 0.75f, y - r * 0.8f, null);
        } else text(c, letter, x, y + r * 0.35f, r, 0xFFFFFFFF);
    }

    // ---- scrolling (one list at a time)
    float scrollY, scrollMax, scrollVel;
    RectF scrollView;
    boolean scrollBegun;

    void beginScroll(Canvas c, RectF view, float contentH) {
        scrollView = new RectF(view);
        scrollBegun = true;
        scrollMax = Math.max(0, contentH - view.height());
        if (!touchDown) {
            scrollY += scrollVel * 0.016f;
            scrollVel *= 0.92f;
        }
        if (scrollY < 0) { scrollY = 0; scrollVel = 0; }
        if (scrollY > scrollMax) { scrollY = scrollMax; scrollVel = 0; }
        c.save();
        c.clipRect(view.left, view.top, view.right, view.bottom);
        c.translate(0, -scrollY);
    }

    void endScroll(Canvas c) { c.restore(); }

    /** a button inside the scrolled list */
    void sbtn(RectF r, Runnable a) {
        RectF s = new RectF(r.left, r.top - scrollY, r.right, r.bottom - scrollY);
        if (scrollView != null && RectF.intersects(s, scrollView)) {
            s.intersect(scrollView);
            btns.add(new Btn(s, () -> { Sfx.play(Sfx.CLICK); a.run(); }));
        }
    }

    // ================================================================== touch
    boolean touchDown, moved;
    float downX, downY, lastY;
    long lastT;

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touchDown = true;
                moved = false;
                downX = x;
                downY = y;
                lastY = y;
                lastT = System.nanoTime();
                scrollVel = 0;
                if (screen == S_GAME && popup == P_NONE) boardDown(x, y);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (Math.abs(x - downX) > 18 * u || Math.abs(y - downY) > 18 * u) moved = true;
                if (dragSq >= 0) {
                    dragging = moved;
                    dragX = x;
                    dragY = y;
                } else if (moved && scrollBegun && scrollView != null && scrollView.contains(downX, downY)) {
                    float dy = y - lastY;
                    scrollY -= dy;
                    long t = System.nanoTime();
                    float dtt = Math.max(0.001f, (t - lastT) / 1e9f);
                    scrollVel = -dy / dtt * 0.5f;
                    lastT = t;
                }
                lastY = y;
                return true;
            case MotionEvent.ACTION_UP:
                touchDown = false;
                if (dragSq >= 0) {
                    boolean wasDrag = dragging;
                    dragging = false;
                    if (wasDrag) {
                        int s = squareAt(x, y);
                        int from = dragSq;
                        dragSq = -1;
                        if (s >= 0 && s != from && targets.contains(s)) { tryMove(from, s, false); return true; }
                        return true;
                    }
                    dragSq = -1;
                }
                if (!moved) {
                    for (int i = btns.size() - 1; i >= 0; i--) {
                        Btn b = btns.get(i);
                        if (b.r.contains(x, y)) { b.a.run(); return true; }
                    }
                    if (screen == S_GAME && popup == P_NONE) boardTap(x, y);
                }
                return true;
            default:
                touchDown = false;
                return true;
        }
    }

    // ================================================================== home
    void drawHome(Canvas c) {
        // profile chip
        rf.set(30 * u, 50 * u, W * 0.6f, 170 * u);
        panel(c, rf, 0xCC0A0E1A, 60 * u);
        int rank = Profile.rankOf(pf.rating);
        avatar(c, rf.left + 60 * u, rf.centerY(), 46 * u, Profile.RANK_COLOR[rank], initial(), -1);
        String nm = pf.name.isEmpty() ? L.t("ผู้เล่น", "Player") : pf.name;
        text(c, nm, rf.left + 125 * u, rf.top + 55 * u, 34 * u, 0xFFFFFFFF, Paint.Align.LEFT, rf.width() - 150 * u);
        int[] lp = pf.levelProgress();
        text(c, "Lv " + pf.level(), rf.left + 125 * u, rf.top + 98 * u, 26 * u, 0xFFF2C14E, Paint.Align.LEFT, 0);
        float bx = rf.left + 220 * u, bw = rf.right - bx - 30 * u;
        panel(c, new RectF(bx, rf.top + 80 * u, bx + bw, rf.top + 96 * u), 0xFF2A3350, 8 * u);
        panel(c, new RectF(bx, rf.top + 80 * u, bx + bw * lp[0] / lp[1], rf.top + 96 * u), 0xFFF2C14E, 8 * u);
        btns.add(new Btn(rf, () -> go(S_PROFILE)));
        // coins + settings
        String cs = String.valueOf(pf.coins);
        tp.setTextSize(34 * u);
        float w = tp.measureText(cs) + 110 * u;
        rf2.set(W - 160 * u - w, 80 * u, W - 160 * u, 150 * u);
        panel(c, rf2, 0xCC0A0E1A, 35 * u);
        coin(c, rf2.left + 38 * u, rf2.centerY(), 22 * u);
        text(c, cs, rf2.left + 72 * u, rf2.centerY() + 12 * u, 34 * u, 0xFFF2C14E, Paint.Align.LEFT, 0);
        rf.set(W - 140 * u, 60 * u, W - 30 * u, 170 * u);
        button(c, rf, "", 0xFF3B4A70, true, () -> go(S_SETTINGS));
        gear(c, rf.centerX(), rf.centerY() - 2 * u, 30 * u);

        // logo
        float ly = 360 * u;
        logo(c, W / 2f, ly, 130 * u);
        text(c, "Re:Chess", W / 2f, ly + 230 * u, 120 * u, 0xFFFFFFFF, Paint.Align.CENTER, 0, true);
        text(c, L.t("หมากรุกออนไลน์ • บอท 12 ระดับ", "Online chess • 12 bot levels"), W / 2f, ly + 290 * u, 32 * u, 0xFFAAB4CC);

        float y = ly + 340 * u;
        if (pf.resume != null && !pf.resume.isEmpty()) {
            RectF r = new RectF(60 * u, y, W - 60 * u, y + 120 * u);
            button(c, r, L.t("เล่นเกมที่ค้างไว้ต่อ", "Continue your game"), 0xFF2FA66A, true, () -> {
                Match m = Match.restore(pf.resume);
                if (m == null) { pf.resume = ""; pf.save(); return; }
                startMatch(m);
            });
            y += 150 * u;
        }
        float bw2 = W - 120 * u, bh = 170 * u;
        homeCard(c, new RectF(60 * u, y, 60 * u + bw2, y + bh), L.t("เล่นกับบอท", "Play the bots"), L.t("Elo 10 ถึง 3000 • 5 สไตล์การเล่น", "Elo 10 to 3000 • 5 playing styles"), 0xFFF2C14E, 0, () -> go(S_BOTS));
        y += bh + 24 * u;
        homeCard(c, new RectF(60 * u, y, 60 * u + bw2, y + bh), L.t("ออนไลน์", "Online"), L.t("จับคู่เร็ว • ห้องส่วนตัว • แรงค์", "Quick match • private rooms • ranked"), 0xFF3DDCC8, 1, () -> go(S_ONLINE));
        y += bh + 24 * u;
        float hw = (bw2 - 24 * u) / 2;
        homeCard(c, new RectF(60 * u, y, 60 * u + hw, y + bh), L.t("2 ผู้เล่น", "2 players"), L.t("เครื่องเดียวกัน", "One phone"), 0xFF7AB8FF, 2, () -> startLocal());
        homeCard(c, new RectF(84 * u + hw, y, 60 * u + bw2, y + bh), L.t("อันดับ", "Leaderboard"), L.t("ผู้เล่นออนไลน์", "Online players"), 0xFFC47AFF, 3, () -> go(S_LEADER));
        y += bh + 24 * u;
        homeCard(c, new RectF(60 * u, y, 60 * u + hw, y + bh), "Level Stages", L.t("เร็ว ๆ นี้", "Coming soon"), 0xFF8890A8, 4, () -> go(S_SOON));
        homeCard(c, new RectF(84 * u + hw, y, 60 * u + bw2, y + bh), "Challenge", L.t("เร็ว ๆ นี้", "Coming soon"), 0xFF8890A8, 5, () -> go(S_SOON));
        text(c, "Re:Chess " + VERSION, W / 2f, H - 40 * u, 24 * u, 0x66FFFFFF);
    }

    String initial() {
        String n = pf.name.isEmpty() ? "?" : pf.name.substring(0, 1).toUpperCase(Locale.US);
        return n;
    }

    void homeCard(Canvas c, RectF r, String title, String sub, int accent, int icon, Runnable a) {
        card(c, r, accent, 34 * u);
        float ix = r.left + r.height() * 0.5f, iy = r.centerY();
        p.setShader(new RadialGradient(ix, iy, r.height() * 0.45f, alpha(accent, 0x66), alpha(accent, 0x00), Shader.TileMode.CLAMP));
        c.drawCircle(ix, iy, r.height() * 0.45f, p);
        p.setShader(null);
        int[] pc = {Board.KING + 6, Board.QUEEN, Board.KNIGHT, Board.ROOK, Board.BISHOP, Board.PAWN + 6};
        Bitmap bm = PieceArt.get(pc[icon], (int) (r.height() * 0.78f), icon == 1 ? 2 : icon >= 4 ? 0 : 1);
        c.drawBitmap(bm, ix - bm.getWidth() / 2f, iy - bm.getHeight() / 2f, null);
        float tx = r.left + r.height() * 0.98f;
        text(c, title, tx, r.top + r.height() * 0.46f, 44 * u, 0xFFFFFFFF, Paint.Align.LEFT, r.right - tx - 20 * u, true);
        text(c, sub, tx, r.top + r.height() * 0.76f, 26 * u, alpha(accent, 0xEE), Paint.Align.LEFT, r.right - tx - 20 * u);
        btns.add(new Btn(r, () -> { Sfx.play(Sfx.CLICK); a.run(); }));
    }

    void gear(Canvas c, float x, float y, float r) {
        sp.setStyle(Paint.Style.STROKE);
        sp.setColor(0xFFFFFFFF);
        sp.setStrokeWidth(r * 0.28f);
        c.drawCircle(x, y, r * 0.6f, sp);
        sp.setStrokeWidth(r * 0.22f);
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4;
            c.drawLine(x + (float) Math.cos(a) * r * 0.75f, y + (float) Math.sin(a) * r * 0.75f, x + (float) Math.cos(a) * r, y + (float) Math.sin(a) * r, sp);
        }
    }

    void drawSoon(Canvas c) {
        header(c, L.t("เร็ว ๆ นี้", "Coming soon"));
        logo(c, W / 2f, H * 0.36f, 140 * u);
        text(c, "Level Stages & Challenge", W / 2f, H * 0.52f, 50 * u, 0xFFFFFFFF, Paint.Align.CENTER, W - 80 * u, true);
        String[] l = {L.t("ด่านไล่ระดับพร้อมโจทย์หมากรุก", "Staged levels with chess puzzles"),
                L.t("หมากแปลก ๆ พร้อมสกิลพิเศษ", "Strange new pieces with special skills"),
                L.t("สกิลที่ใช้ได้เมื่อทำเงื่อนไข เช่น กินหมาก 2 ตัว", "Skills unlocked by conditions, e.g. capture 2 pieces")};
        for (int i = 0; i < l.length; i++) text(c, "• " + l[i], W / 2f, H * 0.58f + i * 60 * u, 32 * u, 0xFFAAB4CC, Paint.Align.CENTER, W - 80 * u);
    }

    // ================================================================== bot select
    void drawBots(Canvas c) {
        header(c, L.t("เลือกบอท", "Choose a bot"));
        float panelH = 470 * u;
        RectF view = new RectF(0, 200 * u, W, H - panelH);
        float ch = 210 * u;
        beginScroll(c, view, Bot.COUNT * (ch + 20 * u) + 20 * u);
        float y = view.top + 10 * u;
        for (int i = 0; i < Bot.COUNT; i++) {
            final int lv = i;
            RectF r = new RectF(40 * u, y, W - 40 * u, y + ch);
            boolean sel = setupBot == i;
            card(c, r, sel ? 0xFFF2C14E : Bot.COLOR[i], 30 * u);
            if (sel) {
                sp.setStyle(Paint.Style.STROKE);
                sp.setStrokeWidth(6 * u);
                sp.setColor(0xFFF2C14E);
                c.drawRoundRect(r, 30 * u, 30 * u, sp);
            }
            int[] ic = {Board.PAWN, Board.PAWN, Board.PAWN, Board.KNIGHT, Board.KNIGHT, Board.BISHOP, Board.BISHOP, Board.ROOK, Board.ROOK, Board.QUEEN, Board.QUEEN, Board.KING};
            avatar(c, r.left + 100 * u, r.centerY(), 72 * u, Bot.COLOR[i], "", 6 + ic[i]);
            text(c, Bot.NAME[i], r.left + 200 * u, r.top + 62 * u, 42 * u, 0xFFFFFFFF, Paint.Align.LEFT, 340 * u, true);
            text(c, "Elo " + Bot.ELO[i], r.right - 30 * u, r.top + 62 * u, 40 * u, Bot.COLOR[i], Paint.Align.RIGHT, 0, true);
            String st = styleName(Bot.STYLE[i]);
            text(c, st, r.left + 200 * u, r.top + 108 * u, 26 * u, 0xFF3DDCC8, Paint.Align.LEFT, 0);
            text(c, L.en ? Bot.BIO_EN[i] : Bot.BIO[i], r.left + 200 * u, r.top + 152 * u, 25 * u, 0xFFAAB4CC, Paint.Align.LEFT, r.width() - 230 * u);
            String rec = pf.botBest[i] == 2 ? L.t("ชนะแล้ว ", "Beaten ") + "x" + pf.botWins[i] : pf.botBest[i] == 1 ? L.t("เคยเสมอ", "Drawn") : "";
            if (!rec.isEmpty()) text(c, rec, r.right - 30 * u, r.top + 108 * u, 24 * u, pf.botBest[i] == 2 ? 0xFF7CE38B : 0xFFAAB4CC, Paint.Align.RIGHT, 0);
            sbtn(r, () -> setupBot = lv);
            y += ch + 20 * u;
        }
        endScroll(c);
        // setup panel
        RectF b = new RectF(0, H - panelH, W, H);
        p.setShader(new LinearGradient(0, b.top, 0, b.bottom, 0xF0182038, 0xFF0E1322, Shader.TileMode.CLAMP));
        c.drawRect(b, p);
        p.setShader(null);
        float y0 = b.top + 30 * u;
        text(c, L.t("เล่นเป็นสี", "Play as"), 50 * u, y0 + 34 * u, 30 * u, 0xFFAAB4CC, Paint.Align.LEFT, 0);
        String[] cols = {L.t("ขาว", "White"), L.t("สุ่ม", "Random"), L.t("ดำ", "Black")};
        int[] colMap = {0, 2, 1};
        float cw = (W - 330 * u) / 3;
        for (int k = 0; k < 3; k++) {
            final int cv = colMap[k];
            rf.set(270 * u + k * cw + 6 * u, y0, 270 * u + (k + 1) * cw - 6 * u, y0 + 70 * u);
            button(c, rf, cols[k], setupColor == cv ? 0xFFF2C14E : 0xFF2E3854, true, () -> setupColor = cv);
        }
        y0 += 100 * u;
        text(c, L.t("เวลา", "Clock"), 50 * u, y0 + 34 * u, 30 * u, 0xFFAAB4CC, Paint.Align.LEFT, 0);
        float tw = (W - 330 * u) / Match.TIME.length;
        for (int k = 0; k < Match.TIME.length; k++) {
            final int tv = k;
            rf.set(270 * u + k * tw + 4 * u, y0, 270 * u + (k + 1) * tw - 4 * u, y0 + 70 * u);
            button(c, rf, Match.TIME_NAME[k], setupTime == k ? 0xFF3DDCC8 : 0xFF2E3854, true, () -> setupTime = tv);
        }
        y0 += 110 * u;
        rf.set(60 * u, y0, W - 60 * u, y0 + 140 * u);
        button(c, rf, L.t("เริ่มเกม vs ", "Play vs ") + Bot.NAME[setupBot] + " (" + Bot.ELO[setupBot] + ")", 0xFFE0A020, true, this::startBot);
    }

    static String styleName(Bot.Style s) {
        switch (s) {
            case AGGRESSIVE: return L.t("สไตล์: บุกดุดัน", "Style: Aggressive");
            case SOLID: return L.t("สไตล์: ตั้งรับแน่น", "Style: Solid");
            case TACTICAL: return L.t("สไตล์: แท็คติก", "Style: Tactical");
            case POSITIONAL: return L.t("สไตล์: วางหมาก", "Style: Positional");
            default: return L.t("สไตล์: สมดุล", "Style: Balanced");
        }
    }

    // ================================================================== starting games
    void startBot() {
        pf.lastBot = setupBot;
        pf.lastColor = setupColor;
        pf.lastTime = setupTime;
        Match m = new Match(Match.BOT, setupTime, null);
        m.botLevel = setupBot;
        m.me = setupColor == 2 ? (Math.random() < 0.5 ? 0 : 1) : setupColor;
        startMatch(m);
    }

    void startLocal() {
        Match m = new Match(Match.LOCAL, 0, null);
        m.me = 0;
        startMatch(m);
    }

    void startMatch(Match m) {
        match = m;
        engine = new Engine(new Board(), System.nanoTime());
        hintEngine = new Engine(new Board(), System.nanoTime() + 1);
        flipped = m.mode != Match.LOCAL && m.me == 1;
        selSq = hintFrom = hintTo = -1;
        targets.clear();
        reviewPly = -1;
        lastReward = null;
        animT = 1;
        moveScroll = 1e9f;
        m.turnStart = System.currentTimeMillis();
        pf.resume = m.save();
        pf.save();
        go(S_GAME);
        Sfx.play(Sfx.START);
        maybeBotMove();
    }

    void leaveGame() {
        if (match != null && match.mode != Match.ONLINE && !match.over()) {
            pf.resume = match.save();
            pf.save();
            showToast(L.t("บันทึกเกมไว้แล้ว กดเล่นต่อได้ที่หน้าแรก", "Game saved: continue it from the home screen"));
        }
        if (match != null && match.mode == Match.ONLINE) stopOnline();
        match = null;
        go(S_HOME);
    }

    // ================================================================== game loop
    void tick(float dt) {
        if (screen == S_ONLINE) lobbyTick(dt);
        Match m = match;
        if (m == null || screen != S_GAME) return;
        if (!m.over() && m.checkFlag()) {
            if (m.mode == Match.ONLINE) net.sendResult(m.gameId, m.result == Match.WHITE_WINS ? "w" : m.result == Match.BLACK_WINS ? "b" : "d", "time");
            onGameOver();
        }
        // low time beeps
        if (!m.over() && m.clockOn && m.myTurn() && (m.mode != Match.LOCAL)) {
            long t = m.clock(m.b.side);
            if (t < 10000) {
                lowTimeBeep -= dt;
                if (lowTimeBeep <= 0) { lowTimeBeep = 1f; Sfx.play(Sfx.LOW_TIME); }
            }
        }
        if (m.mode == Match.ONLINE) gameTick(dt);
    }

    void maybeBotMove() {
        final Match m = match;
        if (m == null || m.mode != Match.BOT || m.over() || m.b.side == m.me || botThinking) return;
        botThinking = true;
        final String fen = m.start.fen();
        final List<String> played = new ArrayList<>(m.uci);
        final int level = m.botLevel;
        final long minDelay = level <= 4 ? 450 : 250;
        think.execute(() -> {
            long t0 = System.currentTimeMillis();
            Board b = new Board(fen);
            for (String u2 : played) { int mv = b.parseUci(u2); if (mv != 0) b.make(mv); }
            Engine e = new Engine(b, System.nanoTime());
            Bot bot = new Bot(level, System.nanoTime());
            int mv = bot.choose(b, played, e);
            String uci = mv == 0 ? null : b.uci(mv);
            long wait = minDelay - (System.currentTimeMillis() - t0);
            h.postDelayed(() -> {
                botThinking = false;
                if (match != m || m.over() || uci == null || m.uci.size() != played.size()) return;
                int real = m.b.parseUci(uci);
                if (real != 0) applyMove(real);
            }, Math.max(0, wait));
        });
    }

    /** play a move on the live game with animation, sounds and the follow-ups */
    void applyMove(int mv) {
        Match m = match;
        if (m == null) return;
        int from = Board.from(mv), to = Board.to(mv);
        int piece = m.b.sq[from];
        boolean cap = (Board.flags(mv) & Board.F_CAPTURE) != 0, castle = (Board.flags(mv) & Board.F_CASTLE) != 0, promo = Board.promo(mv) != 0;
        if (!m.play(mv)) return;
        animFrom = from;
        animTo = to;
        animPiece = promo ? m.b.sq[to] : piece;
        animT = dragging ? 1f : 0f;
        selSq = hintFrom = hintTo = -1;
        targets.clear();
        reviewPly = -1;
        moveScroll = 1e9f;
        if (m.over()) Sfx.play(Sfx.CHECK);
        else if (m.b.inCheck()) Sfx.play(Sfx.CHECK);
        else if (promo) Sfx.play(Sfx.PROMOTE);
        else if (castle) Sfx.play(Sfx.CASTLE);
        else if (cap) Sfx.play(Sfx.CAPTURE);
        else Sfx.play(Sfx.MOVE);
        if (m.mode != Match.ONLINE) { pf.resume = m.save(); pf.save(); }
        if (m.mode == Match.ONLINE && m.b.side != m.me) sendOnlineMove();
        if (m.over()) onGameOver();
        else maybeBotMove();
    }

    void onGameOver() {
        Match m = match;
        if (m == null || m.rewarded) return;
        m.rewarded = true;
        botThinking = false;
        pf.resume = "";
        int res = m.result == Match.DRAWN ? 0 : (m.result == Match.WHITE_WINS) == (m.me == 0) ? 1 : -1;
        if (m.mode == Match.BOT) lastReward = pf.botGame(m.botLevel, res, m.usedHelp);
        else if (m.mode == Match.LOCAL) lastReward = pf.localGame();
        else {
            lastReward = pf.onlineGame(m.oppRating, res);
            net.sync(pf, null);
        }
        if (m.mode == Match.LOCAL) Sfx.play(Sfx.WIN);
        else Sfx.play(res > 0 ? Sfx.WIN : res == 0 ? Sfx.DRAW : Sfx.LOSE);
        if (res > 0 && m.mode != Match.LOCAL) h.postDelayed(() -> Sfx.play(Sfx.COIN), 900);
        h.postDelayed(() -> { if (match == m && screen == S_GAME) popup = P_RESULT; }, 900);
    }

    // ================================================================== board geometry
    float bx, by, bs;

    int squareAt(float x, float y) {
        if (x < bx || y < by || x >= bx + bs * 8 || y >= by + bs * 8) return -1;
        int col = (int) ((x - bx) / bs), row = (int) ((y - by) / bs);
        int f = flipped ? 7 - col : col, r = flipped ? row : 7 - row;
        return r * 8 + f;
    }

    float sqX(int s) { int f = s & 7; return bx + (flipped ? 7 - f : f) * bs; }

    float sqY(int s) { int r = s >> 3; return by + (flipped ? r : 7 - r) * bs; }

    boolean canTouch() {
        Match m = match;
        return m != null && !m.over() && reviewPly < 0 && m.myTurn() && !botThinking;
    }

    void boardDown(float x, float y) {
        if (!canTouch()) return;
        int s = squareAt(x, y);
        if (s < 0) return;
        int pc = match.b.sq[s];
        if (pc >= 0 && pc / 6 == match.b.side) {
            dragSq = s;
            dragX = x;
            dragY = y;
            if (selSq != s) select(s);
        }
    }

    void boardTap(float x, float y) {
        if (reviewPly >= 0) { reviewPly = -1; return; }
        if (!canTouch()) return;
        int s = squareAt(x, y);
        if (s < 0) { selSq = -1; targets.clear(); return; }
        if (selSq >= 0 && targets.contains(s)) { tryMove(selSq, s, true); return; }
        int pc = match.b.sq[s];
        if (pc >= 0 && pc / 6 == match.b.side) select(s);
        else { selSq = -1; targets.clear(); }
    }

    void select(int s) {
        selSq = s;
        targets.clear();
        int[] l = new int[256];
        int n = match.b.legal(l);
        for (int i = 0; i < n; i++) if (Board.from(l[i]) == s && !targets.contains(Board.to(l[i]))) targets.add(Board.to(l[i]));
    }

    void tryMove(int from, int to, boolean animate) {
        Match m = match;
        int[] l = new int[256];
        int n = m.b.legal(l);
        boolean promo = false;
        int mv = 0;
        for (int i = 0; i < n; i++)
            if (Board.from(l[i]) == from && Board.to(l[i]) == to) {
                if (Board.promo(l[i]) != 0) promo = true;
                if (Board.promo(l[i]) == 0 || Board.promo(l[i]) == Board.QUEEN) mv = l[i];
            }
        if (mv == 0) return;
        if (promo && !pf.autoQueen) {
            promoFrom = from;
            promoTo = to;
            popup = P_PROMO;
            return;
        }
        if (!animate) dragging = true;
        applyMove(mv);
        dragging = false;
    }

    // ================================================================== game screen
    static final int[][] THEME = {{0xFFF0D9B5, 0xFFB58863}, {0xFFDEE6EE, 0xFF7090B0}, {0xFFEEEED2, 0xFF769656}, {0xFF8C90B8, 0xFF464A72}, {0xFFF2DCDC, 0xFFB8707C}};
    static final String[] THEME_NAME = {"Wood", "Ocean", "Emerald", "Midnight", "Rose"};
    float moveScroll;

    void drawGame(Canvas c) {
        Match m = match;
        if (m == null) { go(S_HOME); return; }
        Board shown = reviewPly >= 0 ? m.positionAt(reviewPly) : m.b;
        bs = (W - 40 * u) / 8f;
        bx = 20 * u;
        float topBar = 250 * u;
        by = Math.max(topBar + 150 * u, (H - bs * 8) / 2f - 40 * u);
        int oppSide = m.mode == Match.LOCAL ? (flipped ? 0 : 1) : m.me ^ 1;
        int mySide = oppSide ^ 1;
        // top header
        rf.set(30 * u, 50 * u, 140 * u, 160 * u);
        button(c, rf, "<", 0xFF3B4A70, true, this::onBack);
        String title = m.mode == Match.BOT ? "vs " + Bot.NAME[m.botLevel] : m.mode == Match.LOCAL ? L.t("2 ผู้เล่น", "2 players") : L.t("ออนไลน์", "Online");
        text(c, title, W / 2f, 125 * u, 46 * u, 0xFFFFFFFF, Paint.Align.CENTER, W - 360 * u, true);
        rf.set(W - 140 * u, 50 * u, W - 30 * u, 160 * u);
        button(c, rf, "", 0xFF3B4A70, true, () -> popup = P_MENU);
        p.setColor(0xFFFFFFFF);
        for (int i = -1; i <= 1; i++) c.drawRoundRect(rf.centerX() - 30 * u, rf.centerY() - 5 * u + i * 20 * u, rf.centerX() + 30 * u, rf.centerY() + 5 * u + i * 20 * u, 4 * u, 4 * u, p);
        // player bars
        playerBar(c, by - 130 * u, oppSide, false);
        playerBar(c, by + bs * 8 + 20 * u, mySide, true);
        drawBoard(c, shown, m);
        // move list
        float my = by + bs * 8 + 150 * u;
        drawMoveList(c, my);
        // toolbar
        float ty = Math.min(H - 150 * u, my + 110 * u);
        drawToolbar(c, ty);
    }

    void playerBar(Canvas c, float y, int side, boolean bottom) {
        Match m = match;
        RectF r = new RectF(20 * u, y, W - 20 * u, y + 110 * u);
        boolean turn = !m.over() && m.b.side == side && reviewPly < 0;
        panel(c, r, turn ? 0xCC24304E : 0x990E1424, 24 * u);
        String nm;
        String sub;
        int col;
        if (m.mode == Match.BOT && side != m.me) {
            nm = Bot.NAME[m.botLevel];
            sub = "Elo " + Bot.ELO[m.botLevel];
            col = Bot.COLOR[m.botLevel];
        } else if (m.mode == Match.ONLINE && side != m.me) {
            nm = m.oppName == null ? "?" : m.oppName;
            sub = m.oppRating + " • " + Profile.RANK[Profile.rankOf(m.oppRating)];
            col = Profile.RANK_COLOR[Profile.rankOf(m.oppRating)];
        } else if (m.mode == Match.LOCAL) {
            nm = side == 0 ? L.t("ฝ่ายขาว", "White") : L.t("ฝ่ายดำ", "Black");
            sub = "";
            col = side == 0 ? 0xFFE8E4D8 : 0xFF4A5060;
        } else {
            nm = pf.name.isEmpty() ? L.t("คุณ", "You") : pf.name;
            sub = m.mode == Match.ONLINE ? pf.rating + " • " + Profile.RANK[Profile.rankOf(pf.rating)] : "Lv " + pf.level();
            col = Profile.RANK_COLOR[Profile.rankOf(pf.rating)];
        }
        avatar(c, r.left + 60 * u, r.centerY(), 42 * u, col, nm.substring(0, Math.min(1, nm.length())).toUpperCase(Locale.US), -1);
        // little colour dot
        p.setColor(side == 0 ? 0xFFF4F0E6 : 0xFF1A1E28);
        c.drawCircle(r.left + 92 * u, r.centerY() + 30 * u, 13 * u, p);
        sp.setStyle(Paint.Style.STROKE);
        sp.setStrokeWidth(2 * u);
        sp.setColor(0xFF8890A8);
        c.drawCircle(r.left + 92 * u, r.centerY() + 30 * u, 13 * u, sp);
        text(c, nm, r.left + 120 * u, r.top + 46 * u, 32 * u, 0xFFFFFFFF, Paint.Align.LEFT, 360 * u);
        // captured pieces (pieces this side has taken) + material lead
        float cx = r.left + 120 * u;
        int took = 0;
        int[] order = {Board.QUEEN, Board.ROOK, Board.BISHOP, Board.KNIGHT, Board.PAWN};
        for (int pt : order)
            for (int cp : m.captured)
                if (cp == (side ^ 1) * 6 + pt && took < 15) {
                    c.drawBitmap(PieceArt.get(cp, (int) (36 * u), pf.pieceSet), cx + took * 22 * u, r.top + 58 * u, null);
                    took++;
                }
        int mat = m.material() * (side == 0 ? 1 : -1);
        String info = sub + (mat > 0 ? "  +" + mat : "");
        if (took == 0) text(c, info, cx, r.top + 88 * u, 24 * u, 0xFFAAB4CC, Paint.Align.LEFT, 0);
        else if (mat > 0) text(c, "+" + mat, cx + took * 22 * u + 24 * u, r.top + 88 * u, 24 * u, 0xFFAAB4CC, Paint.Align.LEFT, 0);
        // thinking dots
        if (m.mode == Match.BOT && side != m.me && botThinking) {
            for (int i = 0; i < 3; i++) {
                float a = (float) (0.5 + 0.5 * Math.sin(anim * 6 - i));
                p.setColor(alpha(0xFFF2C14E, (int) (90 + 160 * a)));
                c.drawCircle(r.left + 500 * u + i * 26 * u, r.top + 40 * u, 8 * u, p);
            }
        }
        // clock
        if (m.clockOn) {
            long t = m.clock(side);
            RectF cr = new RectF(r.right - 230 * u, r.top + 14 * u, r.right - 14 * u, r.bottom - 14 * u);
            boolean low = t < 20000;
            panel(c, cr, turn ? (low ? 0xFFC0303A : 0xFFF2F2F2) : 0xFF2A3350, 16 * u);
            text(c, clockText(t), cr.centerX(), cr.centerY() + 17 * u, 48 * u, turn ? (low ? 0xFFFFFFFF : 0xFF10141E) : 0xFFAAB4CC, Paint.Align.CENTER, cr.width() - 20 * u);
        }
    }

    static String clockText(long ms) {
        if (ms < 0) return "--";
        long s = ms / 1000;
        if (ms < 10000) return String.format(Locale.US, "%d.%d", s, (ms % 1000) / 100);
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    void drawBoard(Canvas c, Board b, Match m) {
        int[] th = THEME[Math.max(0, Math.min(THEME.length - 1, pf.boardTheme))];
        // frame
        rf.set(bx - 10 * u, by - 10 * u, bx + bs * 8 + 10 * u, by + bs * 8 + 10 * u);
        panel(c, rf, 0xFF0A0D16, 14 * u);
        for (int s = 0; s < 64; s++) {
            float x = sqX(s), y = sqY(s);
            boolean light = ((s & 7) + (s >> 3)) % 2 == 1;
            p.setColor(light ? th[0] : th[1]);
            c.drawRect(x, y, x + bs, y + bs, p);
        }
        // last move
        int lf = reviewPly >= 0 ? -1 : m.lastFrom, lt = reviewPly >= 0 ? -1 : m.lastTo;
        if (reviewPly > 0 && reviewPly <= m.uci.size()) {
            String uu = m.uci.get(reviewPly - 1);
            lf = (uu.charAt(1) - '1') * 8 + (uu.charAt(0) - 'a');
            lt = (uu.charAt(3) - '1') * 8 + (uu.charAt(2) - 'a');
        }
        p.setColor(0x66F6E04A);
        if (lf >= 0) c.drawRect(sqX(lf), sqY(lf), sqX(lf) + bs, sqY(lf) + bs, p);
        if (lt >= 0) c.drawRect(sqX(lt), sqY(lt), sqX(lt) + bs, sqY(lt) + bs, p);
        if (selSq >= 0 && reviewPly < 0) {
            p.setColor(0x8858C27A);
            c.drawRect(sqX(selSq), sqY(selSq), sqX(selSq) + bs, sqY(selSq) + bs, p);
        }
        // check glow
        if (b.inCheck()) {
            int k = b.kingSq(b.side);
            if (k >= 0) {
                float x = sqX(k) + bs / 2, y = sqY(k) + bs / 2;
                p.setShader(new RadialGradient(x, y, bs * 0.7f, new int[]{0xEEFF2020, 0x88FF2020, 0x00FF2020}, null, Shader.TileMode.CLAMP));
                c.drawRect(sqX(k), sqY(k), sqX(k) + bs, sqY(k) + bs, p);
                p.setShader(null);
            }
        }
        // coordinates
        if (pf.coords) {
            for (int i = 0; i < 8; i++) {
                int fileSq = flipped ? 7 - i : i;
                int bottomSq = (flipped ? 7 : 0) * 8 + fileSq;
                boolean light = ((bottomSq & 7) + (bottomSq >> 3)) % 2 == 1;
                text(c, String.valueOf((char) ('a' + fileSq)), bx + i * bs + bs - 12 * u, by + bs * 8 - 8 * u, 22 * u, light ? th[1] : th[0], Paint.Align.RIGHT, 0);
                int rank = flipped ? i : 7 - i;
                int leftSq = rank * 8 + (flipped ? 7 : 0);
                light = ((leftSq & 7) + (leftSq >> 3)) % 2 == 1;
                text(c, String.valueOf(rank + 1), bx + 8 * u, by + i * bs + 26 * u, 22 * u, light ? th[1] : th[0], Paint.Align.LEFT, 0);
            }
        }
        // pieces
        int size = (int) bs;
        for (int s = 0; s < 64; s++) {
            int pc = b.sq[s];
            if (pc < 0) continue;
            if (reviewPly < 0 && dragging && s == dragSq) continue;
            float x = sqX(s), y = sqY(s);
            if (reviewPly < 0 && animT < 1f && s == animTo) {
                float k = ease(animT);
                x = sqX(animFrom) + (x - sqX(animFrom)) * k;
                y = sqY(animFrom) + (y - sqY(animFrom)) * k;
            }
            c.drawBitmap(PieceArt.get(pc, size, pf.pieceSet), x, y, null);
        }
        // legal targets
        if (pf.showLegal && reviewPly < 0) {
            for (int t : targets) {
                float x = sqX(t) + bs / 2, y = sqY(t) + bs / 2;
                if (b.sq[t] >= 0) {
                    sp.setStyle(Paint.Style.STROKE);
                    sp.setStrokeWidth(bs * 0.08f);
                    sp.setColor(0x7A1E2A1E);
                    c.drawCircle(x, y, bs * 0.44f, sp);
                } else {
                    p.setColor(0x5A1E2A1E);
                    c.drawCircle(x, y, bs * 0.16f, p);
                }
            }
        }
        // hint arrow
        if (hintFrom >= 0 && reviewPly < 0) arrow(c, hintFrom, hintTo, 0xCC3DDCC8);
        // dragged piece on top
        if (dragging && dragSq >= 0 && reviewPly < 0 && m.b.sq[dragSq] >= 0) {
            Bitmap pb = PieceArt.get(m.b.sq[dragSq], (int) (bs * 1.25f), pf.pieceSet);
            c.drawBitmap(pb, dragX - pb.getWidth() / 2f, dragY - pb.getHeight() * 0.75f, null);
            int over = squareAt(dragX, dragY);
            if (over >= 0) {
                sp.setStyle(Paint.Style.STROKE);
                sp.setStrokeWidth(4 * u);
                sp.setColor(0xCCFFFFFF);
                c.drawRect(sqX(over), sqY(over), sqX(over) + bs, sqY(over) + bs, sp);
            }
        }
        if (reviewPly >= 0) {
            rf.set(bx, by + bs * 3.6f, bx + bs * 8, by + bs * 4.4f);
            panel(c, rf, 0x99000000, 0);
            text(c, L.t("กำลังดูย้อนหลัง • แตะกระดานเพื่อกลับ", "Reviewing • tap the board to go back"), W / 2f, rf.centerY() + 12 * u, 32 * u, 0xFFFFFFFF, Paint.Align.CENTER, bs * 7.5f);
        }
    }

    static float ease(float t) { return 1 - (1 - t) * (1 - t) * (1 - t); }

    void arrow(Canvas c, int from, int to, int color) {
        float x0 = sqX(from) + bs / 2, y0 = sqY(from) + bs / 2, x1 = sqX(to) + bs / 2, y1 = sqY(to) + bs / 2;
        float ang = (float) Math.atan2(y1 - y0, x1 - x0), len = (float) Math.hypot(x1 - x0, y1 - y0);
        c.save();
        c.translate(x0, y0);
        c.rotate((float) Math.toDegrees(ang));
        Path a = new Path();
        float w = bs * 0.12f, hw = bs * 0.3f, hl = bs * 0.42f;
        a.moveTo(0, -w);
        a.lineTo(len - hl, -w);
        a.lineTo(len - hl, -hw);
        a.lineTo(len, 0);
        a.lineTo(len - hl, hw);
        a.lineTo(len - hl, w);
        a.lineTo(0, w);
        a.close();
        p.setColor(color);
        c.drawPath(a, p);
        c.restore();
    }

    void drawMoveList(Canvas c, float y) {
        Match m = match;
        RectF r = new RectF(20 * u, y, W - 20 * u, y + 84 * u);
        panel(c, r, 0x990E1424, 20 * u);
        tp.setTextSize(30 * u);
        tp.setTypeface(fontBold);
        float total = 20 * u;
        float[] xs = new float[m.san.size()];
        for (int i = 0; i < m.san.size(); i++) {
            String s = (i % 2 == 0 ? (i / 2 + 1) + ". " : "") + m.san.get(i);
            xs[i] = total;
            total += tp.measureText(s) + 34 * u;
        }
        float maxScroll = Math.max(0, total - r.width());
        if (moveScroll > maxScroll) moveScroll = maxScroll;
        c.save();
        c.clipRect(r.left, r.top, r.right, r.bottom);
        for (int i = 0; i < m.san.size(); i++) {
            final int ply = i + 1;
            String s = (i % 2 == 0 ? (i / 2 + 1) + ". " : "") + m.san.get(i);
            float x = r.left + xs[i] - moveScroll;
            if (x > r.right || x + 200 * u < r.left) continue;
            boolean cur = reviewPly == ply || (reviewPly < 0 && i == m.san.size() - 1);
            float w = tp.measureText(s) + 20 * u;
            if (cur) {
                rf2.set(x - 10 * u, r.top + 14 * u, x + w - 10 * u, r.bottom - 14 * u);
                panel(c, rf2, 0x66F2C14E, 14 * u);
            }
            text(c, s, x, r.centerY() + 11 * u, 30 * u, cur ? 0xFFFFFFFF : 0xFFAAB4CC, Paint.Align.LEFT, 0);
            RectF hit = new RectF(Math.max(r.left, x - 10 * u), r.top, Math.min(r.right, x + w), r.bottom);
            btns.add(new Btn(hit, () -> reviewPly = ply == m.uci.size() ? -1 : ply));
        }
        c.restore();
        if (m.san.isEmpty()) text(c, L.t("ยังไม่มีการเดิน", "No moves yet"), r.centerX(), r.centerY() + 11 * u, 28 * u, 0xFF6A7490);
    }

    void drawToolbar(Canvas c, float y) {
        Match m = match;
        float bw = (W - 60 * u) / 5f, bh = 110 * u;
        String[] lab = new String[5];
        boolean[] on = new boolean[5];
        Runnable[] act = new Runnable[5];
        boolean bot = m.mode == Match.BOT, local = m.mode == Match.LOCAL;
        lab[0] = L.t("ย้อน", "Undo");
        on[0] = (bot || local) && !m.uci.isEmpty() && !botThinking && !m.over();
        act[0] = () -> {
            int n = local ? 1 : (m.b.side == m.me ? 2 : 1);
            m.usedHelp = m.usedHelp || bot;
            m.undo(n);
            selSq = hintFrom = -1;
            targets.clear();
            reviewPly = -1;
        };
        lab[1] = L.t("คำใบ้", "Hint");
        on[1] = bot && canTouch();
        act[1] = this::askHint;
        lab[2] = L.t("หมุน", "Flip");
        on[2] = true;
        act[2] = () -> flipped = !flipped;
        int cur = reviewPly < 0 ? m.uci.size() : reviewPly;
        lab[3] = L.t("ก่อน", "Back");
        on[3] = cur > 0;
        act[3] = () -> reviewPly = Math.max(0, cur - 1);
        lab[4] = L.t("ถัดไป", "Next");
        on[4] = reviewPly >= 0;
        act[4] = () -> reviewPly = cur + 1 >= m.uci.size() ? -1 : cur + 1;
        for (int i = 0; i < 5; i++) {
            rf.set(30 * u + i * bw + 6 * u, y, 30 * u + (i + 1) * bw - 6 * u, y + bh);
            button(c, rf, lab[i], i == 1 ? 0xFF2A9A8A : 0xFF33405E, on[i], act[i]);
        }
    }

    void askHint() {
        final Match m = match;
        if (m == null || botThinking) return;
        m.usedHelp = true;
        showToast(L.t("กำลังคิด... (ใช้คำใบ้ รางวัลลดครึ่ง)", "Thinking... (hints halve the reward)"));
        final String fen = m.start.fen();
        final List<String> played = new ArrayList<>(m.uci);
        think.execute(() -> {
            Board b = new Board(fen);
            for (String u2 : played) { int mv = b.parseUci(u2); if (mv != 0) b.make(mv); }
            int mv = Bot.hint(b, new Engine(b, 5));
            h.post(() -> {
                if (match != m || m.uci.size() != played.size() || mv == 0) return;
                hintFrom = Board.from(mv);
                hintTo = Board.to(mv);
            });
        });
    }

    // ================================================================== popups
    void drawPromo(Canvas c) {
        dim(c);
        Match m = match;
        int side = m.b.side;
        RectF r = new RectF(80 * u, H / 2f - 220 * u, W - 80 * u, H / 2f + 220 * u);
        card(c, r, 0xFFF2C14E, 36 * u);
        text(c, L.t("เลื่อนขั้นเป็น", "Promote to"), r.centerX(), r.top + 80 * u, 46 * u, 0xFFFFFFFF, Paint.Align.CENTER, 0, true);
        int[] types = {Board.QUEEN, Board.ROOK, Board.BISHOP, Board.KNIGHT};
        float cw = (r.width() - 60 * u) / 4;
        for (int i = 0; i < 4; i++) {
            final int pt = types[i];
            RectF q = new RectF(r.left + 30 * u + i * cw + 8 * u, r.top + 130 * u, r.left + 30 * u + (i + 1) * cw - 8 * u, r.top + 130 * u + cw - 16 * u);
            panel(c, q, 0xFF2A3350, 20 * u);
            Bitmap bm = PieceArt.get(side * 6 + pt, (int) (q.width() * 0.9f), pf.pieceSet);
            c.drawBitmap(bm, q.centerX() - bm.getWidth() / 2f, q.centerY() - bm.getHeight() / 2f, null);
            btns.add(new Btn(q, () -> {
                popup = P_NONE;
                int[] l = new int[256];
                int n = m.b.legal(l);
                for (int k = 0; k < n; k++)
                    if (Board.from(l[k]) == promoFrom && Board.to(l[k]) == promoTo && Board.promo(l[k]) == pt) { applyMove(l[k]); return; }
            }));
        }
        rf.set(r.centerX() - 150 * u, r.bottom - 100 * u, r.centerX() + 150 * u, r.bottom - 30 * u);
        button(c, rf, L.t("ยกเลิก", "Cancel"), 0xFF5A6480, true, () -> popup = P_NONE);
    }

    void drawResult(Canvas c) {
        dim(c);
        Match m = match;
        if (m == null) { popup = P_NONE; return; }
        int res = m.result == Match.DRAWN ? 0 : (m.result == Match.WHITE_WINS) == (m.me == 0) ? 1 : -1;
        String title;
        int col;
        if (m.mode == Match.LOCAL) {
            title = m.result == Match.DRAWN ? L.t("เสมอ", "Draw") : m.result == Match.WHITE_WINS ? L.t("ขาวชนะ!", "White wins!") : L.t("ดำชนะ!", "Black wins!");
            col = 0xFFF2C14E;
        } else {
            title = res > 0 ? L.t("คุณชนะ!", "You win!") : res == 0 ? L.t("เสมอ", "Draw") : L.t("คุณแพ้", "You lost");
            col = res > 0 ? 0xFFF2C14E : res == 0 ? 0xFFAAB4CC : 0xFFFF6A7A;
        }
        float hh = 860 * u;
        RectF r = new RectF(60 * u, H / 2f - hh / 2, W - 60 * u, H / 2f + hh / 2);
        card(c, r, col, 40 * u);
        // crown / pieces
        int pc = res > 0 || m.mode == Match.LOCAL ? Board.KING : res == 0 ? Board.ROOK : Board.KING + 6;
        Bitmap bm = PieceArt.get(pc, (int) (190 * u), res > 0 ? 1 : pf.pieceSet);
        p.setShader(new RadialGradient(r.centerX(), r.top + 150 * u, 170 * u, alpha(col, 0x77), alpha(col, 0), Shader.TileMode.CLAMP));
        c.drawCircle(r.centerX(), r.top + 150 * u, 170 * u, p);
        p.setShader(null);
        c.drawBitmap(bm, r.centerX() - bm.getWidth() / 2f, r.top + 55 * u, null);
        text(c, title, r.centerX(), r.top + 330 * u, 80 * u, col, Paint.Align.CENTER, r.width() - 40 * u, true);
        text(c, m.reason, r.centerX(), r.top + 390 * u, 32 * u, 0xFFD6DCEA, Paint.Align.CENTER, r.width() - 40 * u);
        float y = r.top + 460 * u;
        Profile.Reward rw = lastReward;
        if (rw != null) {
            if (rw.coins > 0) {
                coin(c, r.centerX() - 150 * u, y, 24 * u);
                text(c, "+" + rw.coins, r.centerX() - 115 * u, y + 12 * u, 36 * u, 0xFFF2C14E, Paint.Align.LEFT, 0);
            }
            text(c, "+" + rw.xp + " XP", r.centerX() + 40 * u, y + 12 * u, 36 * u, 0xFF7CE38B, Paint.Align.LEFT, 0);
            y += 60 * u;
            if (m.mode == Match.ONLINE) {
                text(c, L.t("เรตติ้ง ", "Rating ") + pf.rating + " (" + (rw.rating >= 0 ? "+" : "") + rw.rating + ")  " + Profile.RANK[Profile.rankOf(pf.rating)],
                        r.centerX(), y + 12 * u, 32 * u, Profile.RANK_COLOR[Profile.rankOf(pf.rating)], Paint.Align.CENTER, r.width() - 40 * u);
                y += 50 * u;
            }
            if (rw.firstWin) { text(c, L.t("ชนะบอทนี้ครั้งแรก! โบนัสเหรียญ", "First win vs this bot! Bonus coins"), r.centerX(), y + 12 * u, 30 * u, 0xFFF2C14E); y += 46 * u; }
            if (rw.levelUp) { text(c, L.t("เลเวลอัป! Lv ", "Level up! Lv ") + pf.level(), r.centerX(), y + 12 * u, 30 * u, 0xFF7CE38B); y += 46 * u; }
            if (m.usedHelp && m.mode == Match.BOT) text(c, L.t("ใช้คำใบ้/ย้อน: รางวัลลดครึ่ง", "Hints/undo used: half reward"), r.centerX(), y + 12 * u, 26 * u, 0xFFAAB4CC);
        }
        float bw = (r.width() - 90 * u) / 2;
        rf.set(r.left + 30 * u, r.bottom - 250 * u, r.left + 30 * u + bw, r.bottom - 140 * u);
        button(c, rf, L.t("ดูเกมย้อนหลัง", "Review"), 0xFF33405E, true, () -> { popup = P_NONE; reviewPly = 0; });
        rf.set(r.right - 30 * u - bw, r.bottom - 250 * u, r.right - 30 * u, r.bottom - 140 * u);
        if (m.mode == Match.ONLINE) button(c, rf, L.t("หาคู่ใหม่", "New match"), 0xFF2A9A8A, true, () -> { match = null; go(S_ONLINE); });
        else button(c, rf, L.t("เล่นอีกครั้ง", "Rematch"), 0xFF2A9A8A, true, () -> {
            if (m.mode == Match.BOT) {
                setupBot = m.botLevel;
                setupColor = m.me ^ 1;
                Match n = new Match(Match.BOT, timeIndex(m), null);
                n.botLevel = m.botLevel;
                n.me = m.me ^ 1;
                startMatch(n);
            } else startLocal();
        });
        rf.set(r.left + 30 * u, r.bottom - 120 * u, r.right - 30 * u, r.bottom - 30 * u);
        button(c, rf, L.t("กลับหน้าแรก", "Home"), 0xFFE0A020, true, () -> { match = null; go(S_HOME); });
    }

    static int timeIndex(Match m) {
        for (int i = 0; i < Match.TIME.length; i++) if (Match.TIME[i][0] * 60000L == m.base && Match.TIME[i][1] * 1000L == m.inc) return i;
        return 0;
    }

    void drawMenu(Canvas c) {
        dim(c);
        Match m = match;
        if (m == null) { popup = P_NONE; return; }
        RectF r = new RectF(80 * u, H / 2f - 420 * u, W - 80 * u, H / 2f + 420 * u);
        card(c, r, 0xFF3DDCC8, 36 * u);
        text(c, L.t("เมนู", "Menu"), r.centerX(), r.top + 90 * u, 52 * u, 0xFFFFFFFF, Paint.Align.CENTER, 0, true);
        float y = r.top + 140 * u, bh = 110 * u;
        if (!m.over()) {
            rf.set(r.left + 40 * u, y, r.right - 40 * u, y + bh);
            button(c, rf, L.t("ยอมแพ้", "Resign"), 0xFFC0303A, true, () -> {
                popup = P_NONE;
                Dialogs.confirm(ctx, L.t("ยอมแพ้?", "Resign?"), L.t("เกมนี้จะนับเป็นแพ้", "This game counts as a loss"), L.t("ยอมแพ้", "Resign"), this::resign);
            });
            y += bh + 24 * u;
            if (m.mode == Match.ONLINE) {
                rf.set(r.left + 40 * u, y, r.right - 40 * u, y + bh);
                button(c, rf, L.t("ขอเสมอ", "Offer a draw"), 0xFF33405E, true, () -> {
                    popup = P_NONE;
                    net.offerDraw(m.gameId, net.uid);
                    showToast(L.t("ส่งคำขอเสมอแล้ว", "Draw offered"));
                });
                y += bh + 24 * u;
            }
        }
        rf.set(r.left + 40 * u, y, r.right - 40 * u, y + bh);
        button(c, rf, L.t("หมุนกระดาน", "Flip the board"), 0xFF33405E, true, () -> { flipped = !flipped; popup = P_NONE; });
        y += bh + 24 * u;
        rf.set(r.left + 40 * u, y, r.right - 40 * u, y + bh);
        button(c, rf, L.t("คัดลอก PGN", "Copy PGN"), 0xFF33405E, true, () -> {
            String white = m.mode == Match.BOT ? (m.me == 0 ? pf.name : Bot.NAME[m.botLevel]) : "White";
            String black = m.mode == Match.BOT ? (m.me == 1 ? pf.name : Bot.NAME[m.botLevel]) : "Black";
            try {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
                cm.setPrimaryClip(android.content.ClipData.newPlainText("PGN", m.pgn(white, black)));
                showToast(L.t("คัดลอก PGN แล้ว", "PGN copied"));
            } catch (RuntimeException e) {
                showToast(m.pgn(white, black));
            }
            popup = P_NONE;
        });
        y += bh + 24 * u;
        rf.set(r.left + 40 * u, y, r.right - 40 * u, y + bh);
        button(c, rf, m.mode == Match.ONLINE && !m.over() ? L.t("ออก (นับเป็นแพ้)", "Leave (counts as a loss)") : L.t("ออกจากเกม", "Leave game"), 0xFF5A6480, true, () -> {
            popup = P_NONE;
            if (m.mode == Match.ONLINE && !m.over()) resign();
            leaveGame();
        });
        rf.set(r.centerX() - 160 * u, r.bottom - 110 * u, r.centerX() + 160 * u, r.bottom - 30 * u);
        button(c, rf, L.t("ปิด", "Close"), 0xFFE0A020, true, () -> popup = P_NONE);
    }

    void resign() {
        Match m = match;
        if (m == null || m.over()) return;
        int loser = m.mode == Match.LOCAL ? m.b.side : m.me;
        m.finish(loser == 0 ? Match.BLACK_WINS : Match.WHITE_WINS, m.mode == Match.LOCAL ? L.t("ยอมแพ้", "Resignation") : L.t("คุณยอมแพ้", "You resigned"));
        if (m.mode == Match.ONLINE) net.sendResult(m.gameId, loser == 0 ? "b" : "w", "resign");
        onGameOver();
    }

    // ================================================================== online
    int onlineTc = 2;
    boolean searching;
    String roomCode;
    float searchT, pollT;
    boolean pollBusy;
    List<Net.Player> leader;

    void drawOnline(Canvas c) {
        header(c, L.t("ออนไลน์", "Online"));
        float y = 230 * u;
        if (!net.signedIn()) {
            RectF r = new RectF(60 * u, y, W - 60 * u, y + 520 * u);
            card(c, r, 0xFF3DDCC8, 36 * u);
            logo(c, r.centerX(), r.top + 150 * u, 100 * u);
            text(c, L.t("เข้าสู่ระบบเพื่อเล่นออนไลน์", "Sign in to play online"), r.centerX(), r.top + 320 * u, 40 * u, 0xFFFFFFFF, Paint.Align.CENTER, r.width() - 40 * u, true);
            text(c, L.t("บัญชีใช้แค่ชื่อกับรหัสผ่าน • เก็บเรตติ้งและความคืบหน้า", "Just a name and password • keeps your rating and progress"), r.centerX(), r.top + 370 * u, 26 * u, 0xFFAAB4CC, Paint.Align.CENTER, r.width() - 40 * u);
            float bw = (r.width() - 90 * u) / 2;
            rf.set(r.left + 30 * u, r.bottom - 130 * u, r.left + 30 * u + bw, r.bottom - 30 * u);
            button(c, rf, L.t("เข้าสู่ระบบ", "Sign in"), 0xFF2A9A8A, true, () -> account(false));
            rf.set(r.right - 30 * u - bw, r.bottom - 130 * u, r.right - 30 * u, r.bottom - 30 * u);
            button(c, rf, L.t("สมัคร", "Register"), 0xFFE0A020, true, () -> account(true));
            return;
        }
        // me
        RectF me = new RectF(60 * u, y, W - 60 * u, y + 190 * u);
        int rk = Profile.rankOf(pf.rating);
        card(c, me, Profile.RANK_COLOR[rk], 30 * u);
        rankBadge(c, me.left + 100 * u, me.centerY(), 70 * u, rk);
        text(c, net.name, me.left + 200 * u, me.top + 70 * u, 40 * u, 0xFFFFFFFF, Paint.Align.LEFT, 420 * u, true);
        text(c, (L.en ? Profile.RANK[rk] : Profile.RANK_TH[rk]) + " • " + pf.rating, me.left + 200 * u, me.top + 120 * u, 32 * u, Profile.RANK_COLOR[rk], Paint.Align.LEFT, 0);
        text(c, L.t("ออนไลน์ ", "Online ") + pf.onlineGames + L.t(" เกม • ชนะ ", " games • won ") + pf.onlineWins, me.left + 200 * u, me.top + 160 * u, 24 * u, 0xFFAAB4CC, Paint.Align.LEFT, 0);
        y += 230 * u;
        text(c, L.t("เวลา", "Time control"), 60 * u, y + 30 * u, 30 * u, 0xFFAAB4CC, Paint.Align.LEFT, 0);
        y += 50 * u;
        float tw = (W - 120 * u) / 5;
        for (int k = 1; k < Match.TIME.length; k++) {
            final int tv = k;
            rf.set(60 * u + (k - 1) * tw + 5 * u, y, 60 * u + k * tw - 5 * u, y + 80 * u);
            button(c, rf, Match.TIME_NAME[k], onlineTc == k ? 0xFF3DDCC8 : 0xFF2E3854, !searching && roomCode == null, () -> onlineTc = tv);
        }
        y += 120 * u;
        if (searching || roomCode != null) {
            RectF r = new RectF(60 * u, y, W - 60 * u, y + 420 * u);
            card(c, r, 0xFFF2C14E, 36 * u);
            // spinner
            sp.setStyle(Paint.Style.STROKE);
            sp.setStrokeWidth(10 * u);
            sp.setStrokeCap(Paint.Cap.ROUND);
            sp.setColor(0xFFF2C14E);
            rf2.set(r.centerX() - 60 * u, r.top + 50 * u, r.centerX() + 60 * u, r.top + 170 * u);
            c.drawArc(rf2, anim * 300, 260, false, sp);
            sp.setStrokeCap(Paint.Cap.BUTT);
            if (roomCode != null) {
                text(c, L.t("รหัสห้อง", "Room code"), r.centerX(), r.top + 230 * u, 30 * u, 0xFFAAB4CC);
                text(c, roomCode, r.centerX(), r.top + 310 * u, 80 * u, 0xFFFFFFFF, Paint.Align.CENTER, 0, true);
                text(c, L.t("ส่งรหัสนี้ให้เพื่อน แล้วรอให้เข้าห้อง", "Send this code to a friend and wait"), r.centerX(), r.top + 360 * u, 26 * u, 0xFFAAB4CC);
            } else {
                text(c, L.t("กำลังหาคู่แข่ง ", "Finding an opponent ") + Match.TIME_NAME[onlineTc], r.centerX(), r.top + 250 * u, 38 * u, 0xFFFFFFFF, Paint.Align.CENTER, r.width() - 40 * u, true);
                text(c, (int) searchT + L.t(" วินาที", " s"), r.centerX(), r.top + 310 * u, 30 * u, 0xFFAAB4CC);
            }
            rf.set(r.centerX() - 180 * u, r.bottom + 30 * u, r.centerX() + 180 * u, r.bottom + 130 * u);
            button(c, rf, L.t("ยกเลิก", "Cancel"), 0xFF5A6480, true, this::cancelSearch);
            return;
        }
        rf.set(60 * u, y, W - 60 * u, y + 160 * u);
        button(c, rf, L.t("จับคู่เร็ว (แรงค์)", "Quick match (ranked)"), 0xFFE0A020, true, this::quickMatch);
        y += 190 * u;
        float hw = (W - 150 * u) / 2;
        rf.set(60 * u, y, 60 * u + hw, y + 130 * u);
        button(c, rf, L.t("สร้างห้อง", "Create room"), 0xFF2A9A8A, true, () -> net.createRoom(onlineTc, pf.rating, (code, err) -> {
            if (err != null) { showToast(err); return; }
            roomCode = code;
            searchT = 0;
        }));
        rf.set(90 * u + hw, y, W - 60 * u, y + 130 * u);
        button(c, rf, L.t("เข้าห้องด้วยรหัส", "Join with code"), 0xFF33405E, true, () ->
                Dialogs.ask(ctx, L.t("เข้าห้อง", "Join a room"), L.t("ใส่รหัสห้อง 5 ตัวจากเพื่อน", "Enter your friend's 5-letter room code"), new String[]{L.t("รหัสห้อง", "Room code")},
                        new int[]{Dialogs.TEXT}, new String[]{""}, L.t("เข้า", "Join"), v -> {
                            net.joinRoom(v[0], pf.rating, (g, err) -> { if (err != null) showToast(err); else startOnline(g); });
                            return null;
                        }));
        y += 170 * u;
        rf.set(60 * u, y, 60 * u + hw, y + 110 * u);
        button(c, rf, L.t("อันดับ", "Leaderboard"), 0xFF6A4AB0, true, () -> go(S_LEADER));
        rf.set(90 * u + hw, y, W - 60 * u, y + 110 * u);
        button(c, rf, L.t("ออกจากระบบ", "Sign out"), 0xFF5A3A4A, true, () -> { net.logout(); showToast(L.t("ออกจากระบบแล้ว", "Signed out")); });
    }

    void rankBadge(Canvas c, float x, float y, float r, int rank) {
        int col = Profile.RANK_COLOR[rank];
        Path sh = new Path();
        sh.moveTo(x, y - r);
        sh.lineTo(x + r * 0.85f, y - r * 0.5f);
        sh.lineTo(x + r * 0.7f, y + r * 0.6f);
        sh.lineTo(x, y + r);
        sh.lineTo(x - r * 0.7f, y + r * 0.6f);
        sh.lineTo(x - r * 0.85f, y - r * 0.5f);
        sh.close();
        p.setShader(new LinearGradient(x, y - r, x, y + r, lighten(col, 0.35f), darken(col, 0.5f), Shader.TileMode.CLAMP));
        c.drawPath(sh, p);
        p.setShader(null);
        sp.setStyle(Paint.Style.STROKE);
        sp.setStrokeWidth(r * 0.08f);
        sp.setColor(0xDDFFFFFF);
        c.drawPath(sh, sp);
        Bitmap b = PieceArt.get(rank >= 5 ? Board.KING : rank >= 3 ? Board.QUEEN : rank >= 1 ? Board.ROOK : Board.PAWN, (int) (r * 1.1f), 1);
        c.drawBitmap(b, x - b.getWidth() / 2f, y - b.getHeight() * 0.55f, null);
    }

    void account(boolean register) {
        Dialogs.ask(ctx, register ? L.t("สมัครบัญชี", "Register") : L.t("เข้าสู่ระบบ", "Sign in"),
                register ? L.t("ชื่อ 3-16 ตัว • รหัสผ่านอย่างน้อย 6 ตัว", "Name 3-16 characters • password 6+") : "",
                new String[]{L.t("ชื่อ", "Name"), L.t("รหัสผ่าน", "Password")}, new int[]{Dialogs.TEXT, Dialogs.PASSWORD}, new String[]{pf.name, ""},
                register ? L.t("สมัคร", "Register") : L.t("เข้าสู่ระบบ", "Sign in"), v -> {
                    if (v[0].trim().isEmpty() || v[1].isEmpty()) return L.t("ใส่ชื่อและรหัสผ่าน", "Enter a name and password");
                    Net.Cb<String> done = (uid, err) -> {
                        if (err != null) { showToast(err); return; }
                        pf.name = net.name;
                        pf.save();
                        if (register) { net.sync(pf, null); showToast(L.t("สมัครเสร็จแล้ว ยินดีต้อนรับ!", "Welcome to Re:Chess!")); }
                        else net.loadProgress((map, e2) -> {
                            // keep whichever progress is newer
                            if (map != null && !map.isEmpty()) {
                                long t = Net.num(map.get("saveTime"));
                                if (t > pf.saveTime) {
                                    Store.Mem mem = new Store.Mem();
                                    mem.write(map, true);
                                    Profile cloud = new Profile(mem);
                                    pf.coins = cloud.coins; pf.xp = cloud.xp; pf.rating = cloud.rating; pf.games = cloud.games; pf.wins = cloud.wins;
                                    pf.losses = cloud.losses; pf.draws = cloud.draws; pf.onlineGames = cloud.onlineGames; pf.onlineWins = cloud.onlineWins;
                                    System.arraycopy(cloud.botBest, 0, pf.botBest, 0, Bot.COUNT);
                                    System.arraycopy(cloud.botWins, 0, pf.botWins, 0, Bot.COUNT);
                                    pf.save();
                                }
                            }
                            net.sync(pf, null);
                            showToast(L.t("ยินดีต้อนรับกลับ ", "Welcome back ") + net.name);
                        });
                    };
                    if (register) net.register(v[0], v[1], done);
                    else net.login(v[0], v[1], done);
                    return null;
                });
    }

    void quickMatch() {
        searching = true;
        searchT = 0;
        pollT = 99;
    }

    void cancelSearch() {
        if (searching) net.leaveQueue(onlineTc);
        if (roomCode != null) net.closeRoom(roomCode);
        searching = false;
        roomCode = null;
    }

    float lobbyT;

    void lobbyTick(float dt) {
        if (!searching && roomCode == null) return;
        searchT += dt;
        lobbyT += dt;
        if (lobbyT < 1.5f || pollBusy) return;
        lobbyT = 0;
        pollBusy = true;
        final boolean room = roomCode != null;
        final String code = roomCode;
        final int tc = onlineTc, rating = pf.rating;
        net.async(() -> room ? net.roomStep(code) : net.quickStep(tc, rating), (g, err) -> {
            pollBusy = false;
            if (err != null) { showToast(err); cancelSearch(); return; }
            if (g != null && (searching || roomCode != null)) {
                searching = false;
                roomCode = null;
                startOnline(g);
            }
        });
    }

    void startOnline(Net.Game g) {
        if (g == null) return;
        Match m = new Match(Match.ONLINE, g.tc, null);
        m.gameId = g.id;
        m.me = net.uid.equals(g.w) ? 0 : 1;
        m.oppName = m.me == 0 ? g.bn : g.wn;
        m.oppUid = m.me == 0 ? g.b : g.w;
        m.oppRating = m.me == 0 ? g.br : g.wr;
        onlineSeen = 0;
        startMatch(m);
        showToast(L.t("เจอคู่แข่งแล้ว: ", "Opponent found: ") + m.oppName + L.t(" • คุณเล่นฝ่าย", " • you play ") + (m.me == 0 ? L.t("ขาว", "White") : L.t("ดำ", "Black")));
    }

    int onlineSeen;
    float gamePollT;
    boolean gamePollBusy;

    void gameTick(float dt) {
        final Match m = match;
        if (m == null || m.mode != Match.ONLINE || screen != S_GAME || m.over() && m.rewarded) return;
        gamePollT += dt;
        if (gamePollT < 1f || gamePollBusy) return;
        gamePollT = 0;
        gamePollBusy = true;
        net.async(() -> net.fetch(m.gameId), (g, err) -> {
            gamePollBusy = false;
            if (g == null || match != m) return;
            // the opponent's moves
            List<String> theirs = new ArrayList<>();
            for (String s : g.moves.trim().split(" ")) if (!s.isEmpty()) theirs.add(s);
            if (theirs.size() > m.uci.size() && !m.over()) {
                for (int i = m.uci.size(); i < theirs.size(); i++) {
                    int mv = m.b.parseUci(theirs.get(i));
                    if (mv == 0) break;
                    applyMove(mv);
                }
                if (m.clockOn) { m.wt = g.wt; m.bt = g.bt; m.turnStart = System.currentTimeMillis(); }
            }
            if (!g.result.isEmpty() && !m.over()) {
                int r = g.result.equals("w") ? Match.WHITE_WINS : g.result.equals("b") ? Match.BLACK_WINS : Match.DRAWN;
                String why = g.reason.equals("resign") ? L.t("ยอมแพ้", "Resignation") : g.reason.equals("time") ? L.t("หมดเวลา", "Time out")
                        : g.reason.equals("draw") ? L.t("ตกลงเสมอ", "Draw agreed") : g.reason.equals("left") ? L.t("คู่แข่งออกจากเกม", "Opponent left") : g.reason;
                m.finish(r, why);
                onGameOver();
            }
            // draw offer from the other player
            if (!m.over() && !g.draw.isEmpty() && !g.draw.equals(net.uid) && !drawAsked) {
                drawAsked = true;
                Dialogs.confirm(ctx, L.t("คู่แข่งขอเสมอ", "Draw offered"), m.oppName + L.t(" ขอเสมอ ยอมรับไหม?", " offers a draw. Accept?"), L.t("ยอมรับ", "Accept"), () -> {
                    m.finish(Match.DRAWN, L.t("ตกลงเสมอ", "Draw agreed"));
                    net.sendResult(m.gameId, "d", "draw");
                    onGameOver();
                });
            }
            if (g.draw.isEmpty()) drawAsked = false;
        });
    }

    boolean drawAsked;

    void sendOnlineMove() {
        Match m = match;
        if (m == null || m.mode != Match.ONLINE) return;
        net.sendMove(m.gameId, String.join(" ", m.uci), m.wt, m.bt, (ok, err) -> { if (err != null) showToast(err); });
        if (m.over()) {
            String r = m.result == Match.WHITE_WINS ? "w" : m.result == Match.BLACK_WINS ? "b" : "d";
            net.sendResult(m.gameId, r, m.reason);
        }
    }

    void stopOnline() { }

    // ================================================================== profile, settings, leaderboard
    void drawProfile(Canvas c) {
        header(c, L.t("โปรไฟล์", "Profile"));
        float y = 220 * u;
        RectF r = new RectF(40 * u, y, W - 40 * u, y + 330 * u);
        int rk = Profile.rankOf(pf.rating);
        card(c, r, Profile.RANK_COLOR[rk], 36 * u);
        avatar(c, r.left + 120 * u, r.top + 120 * u, 80 * u, Profile.RANK_COLOR[rk], initial(), -1);
        text(c, pf.name.isEmpty() ? L.t("ผู้เล่น", "Player") : pf.name, r.left + 240 * u, r.top + 95 * u, 48 * u, 0xFFFFFFFF, Paint.Align.LEFT, r.width() - 280 * u, true);
        text(c, net.signedIn() ? L.t("บัญชีออนไลน์", "Online account") : L.t("ยังไม่ได้เข้าสู่ระบบ", "Not signed in"), r.left + 240 * u, r.top + 145 * u, 26 * u, 0xFFAAB4CC, Paint.Align.LEFT, 0);
        int[] lp = pf.levelProgress();
        text(c, "Lv " + pf.level(), r.left + 40 * u, r.top + 255 * u, 36 * u, 0xFFF2C14E, Paint.Align.LEFT, 0, true);
        float bx2 = r.left + 170 * u, bw = r.width() - 220 * u;
        panel(c, new RectF(bx2, r.top + 232 * u, bx2 + bw, r.top + 256 * u), 0xFF2A3350, 12 * u);
        panel(c, new RectF(bx2, r.top + 232 * u, bx2 + bw * lp[0] / lp[1], r.top + 256 * u), 0xFFF2C14E, 12 * u);
        text(c, lp[0] + " / " + lp[1] + " XP", bx2 + bw, r.top + 300 * u, 24 * u, 0xFFAAB4CC, Paint.Align.RIGHT, 0);
        y += 360 * u;
        // rank
        RectF rr = new RectF(40 * u, y, W - 40 * u, y + 200 * u);
        card(c, rr, Profile.RANK_COLOR[rk], 30 * u);
        rankBadge(c, rr.left + 100 * u, rr.centerY(), 70 * u, rk);
        text(c, (L.en ? Profile.RANK[rk] : Profile.RANK_TH[rk]), rr.left + 200 * u, rr.top + 85 * u, 46 * u, Profile.RANK_COLOR[rk], Paint.Align.LEFT, 0, true);
        String next = rk + 1 < Profile.RANK.length ? L.t("แรงค์ถัดไปที่ ", "Next rank at ") + Profile.RANK_MIN[rk + 1] : L.t("แรงค์สูงสุด!", "Top rank!");
        text(c, L.t("เรตติ้ง ", "Rating ") + pf.rating + " • " + next, rr.left + 200 * u, rr.top + 140 * u, 28 * u, 0xFFAAB4CC, Paint.Align.LEFT, rr.width() - 230 * u);
        y += 230 * u;
        // stats
        String[] k = {L.t("เกม", "Games"), L.t("ชนะ", "Wins"), L.t("เสมอ", "Draws"), L.t("แพ้", "Losses")};
        int[] v = {pf.games, pf.wins, pf.draws, pf.losses};
        float cw = (W - 80 * u) / 4;
        for (int i = 0; i < 4; i++) {
            RectF q = new RectF(40 * u + i * cw + 6 * u, y, 40 * u + (i + 1) * cw - 6 * u, y + 150 * u);
            card(c, q, 0xFF3DDCC8, 24 * u);
            text(c, String.valueOf(v[i]), q.centerX(), q.top + 80 * u, 54 * u, 0xFFFFFFFF, Paint.Align.CENTER, 0, true);
            text(c, k[i], q.centerX(), q.top + 125 * u, 26 * u, 0xFFAAB4CC);
        }
        y += 190 * u;
        text(c, L.t("บอทที่ชนะแล้ว", "Bots beaten"), 50 * u, y + 30 * u, 34 * u, 0xFFFFFFFF, Paint.Align.LEFT, 0, true);
        y += 60 * u;
        float bw2 = (W - 80 * u) / 6;
        for (int i = 0; i < Bot.COUNT; i++) {
            float x = 40 * u + (i % 6) * bw2 + bw2 / 2, yy = y + (i / 6) * 170 * u + 60 * u;
            int[] ic = {Board.PAWN, Board.PAWN, Board.PAWN, Board.KNIGHT, Board.KNIGHT, Board.BISHOP, Board.BISHOP, Board.ROOK, Board.ROOK, Board.QUEEN, Board.QUEEN, Board.KING};
            int st = pf.botBest[i];
            avatar(c, x, yy, 52 * u, st == 2 ? Bot.COLOR[i] : 0xFF3A4258, "", st == 2 ? ic[i] : 6 + ic[i]);
            text(c, String.valueOf(Bot.ELO[i]), x, yy + 92 * u, 24 * u, st == 2 ? Bot.COLOR[i] : 0xFF6A7490);
        }
        y += 360 * u;
        rf.set(40 * u, y, W - 40 * u, y + 110 * u);
        button(c, rf, L.t("เปลี่ยนชื่อในเกม", "Change display name"), 0xFF33405E, !net.signedIn(), () ->
                Dialogs.ask(ctx, L.t("ชื่อ", "Name"), L.t("ชื่อที่แสดงในเกม (ออฟไลน์)", "Your display name (offline)"), new String[]{L.t("ชื่อ", "Name")}, new int[]{Dialogs.TEXT},
                        new String[]{pf.name}, "OK", vv -> {
                            String n = vv[0].trim();
                            if (n.length() < 1 || n.length() > 16) return L.t("1-16 ตัวอักษร", "1-16 characters");
                            pf.name = n;
                            pf.save();
                            return null;
                        }));
    }

    void drawSettings(Canvas c) {
        header(c, L.t("ตั้งค่า", "Settings"));
        float y = 230 * u;
        y = toggle(c, y, L.t("ภาษา: ไทย", "Language: English"), true, () -> { pf.thai = !pf.thai; L.en = !pf.thai; pf.save(); });
        y = toggle(c, y, L.t("เสียง", "Sound") + ": " + (pf.sound ? "ON" : "OFF"), pf.sound, () -> { pf.sound = !pf.sound; Sfx.enabled = pf.sound; pf.save(); });
        y = toggle(c, y, L.t("แสดงช่องที่เดินได้", "Show legal moves") + ": " + (pf.showLegal ? "ON" : "OFF"), pf.showLegal, () -> { pf.showLegal = !pf.showLegal; pf.save(); });
        y = toggle(c, y, L.t("พิกัดบนกระดาน", "Board coordinates") + ": " + (pf.coords ? "ON" : "OFF"), pf.coords, () -> { pf.coords = !pf.coords; pf.save(); });
        y = toggle(c, y, L.t("เลื่อนขั้นเป็นควีนอัตโนมัติ", "Auto-queen") + ": " + (pf.autoQueen ? "ON" : "OFF"), pf.autoQueen, () -> { pf.autoQueen = !pf.autoQueen; pf.save(); });
        y += 20 * u;
        text(c, L.t("ลายกระดาน", "Board"), 50 * u, y + 30 * u, 34 * u, 0xFFFFFFFF, Paint.Align.LEFT, 0, true);
        y += 60 * u;
        float cw = (W - 80 * u) / THEME.length;
        for (int i = 0; i < THEME.length; i++) {
            final int ti = i;
            RectF q = new RectF(40 * u + i * cw + 8 * u, y, 40 * u + (i + 1) * cw - 8 * u, y + cw - 16 * u);
            float s = q.width() / 2;
            for (int k = 0; k < 4; k++) {
                p.setColor(THEME[i][(k + k / 2) % 2]);
                c.drawRect(q.left + (k % 2) * s, q.top + (k / 2) * s, q.left + (k % 2 + 1) * s, q.top + (k / 2 + 1) * s, p);
            }
            if (pf.boardTheme == i) {
                sp.setStyle(Paint.Style.STROKE);
                sp.setStrokeWidth(6 * u);
                sp.setColor(0xFFF2C14E);
                c.drawRect(q, sp);
            }
            text(c, THEME_NAME[i], q.centerX(), q.bottom + 36 * u, 24 * u, 0xFFAAB4CC);
            btns.add(new Btn(q, () -> { pf.boardTheme = ti; pf.save(); }));
        }
        y += cw + 40 * u;
        text(c, L.t("ชุดหมาก", "Pieces"), 50 * u, y + 30 * u, 34 * u, 0xFFFFFFFF, Paint.Align.LEFT, 0, true);
        y += 60 * u;
        float pw = (W - 80 * u) / PieceArt.SETS;
        for (int i = 0; i < PieceArt.SETS; i++) {
            final int si = i;
            RectF q = new RectF(40 * u + i * pw + 8 * u, y, 40 * u + (i + 1) * pw - 8 * u, y + 200 * u);
            card(c, q, pf.pieceSet == i ? 0xFFF2C14E : 0xFF3A4258, 24 * u);
            int sz = (int) (q.width() * 0.42f);
            c.drawBitmap(PieceArt.get(Board.KING, sz, i), q.centerX() - sz * 0.95f, q.top + 30 * u, null);
            c.drawBitmap(PieceArt.get(6 + Board.QUEEN, sz, i), q.centerX() - sz * 0.05f, q.top + 30 * u, null);
            text(c, PieceArt.SET_NAME[i], q.centerX(), q.bottom - 24 * u, 28 * u, pf.pieceSet == i ? 0xFFF2C14E : 0xFFAAB4CC);
            btns.add(new Btn(q, () -> { pf.pieceSet = si; pf.save(); }));
        }
        text(c, "Re:Chess " + VERSION, W / 2f, H - 40 * u, 24 * u, 0x66FFFFFF);
    }

    float toggle(Canvas c, float y, String label, boolean on, Runnable a) {
        RectF r = new RectF(40 * u, y, W - 40 * u, y + 110 * u);
        card(c, r, on ? 0xFF3DDCC8 : 0xFF3A4258, 26 * u);
        text(c, label, r.left + 40 * u, r.centerY() + 12 * u, 34 * u, 0xFFFFFFFF, Paint.Align.LEFT, r.width() - 220 * u);
        RectF sw = new RectF(r.right - 160 * u, r.centerY() - 30 * u, r.right - 40 * u, r.centerY() + 30 * u);
        panel(c, sw, on ? 0xFF2A9A8A : 0xFF3A4258, 30 * u);
        p.setColor(0xFFFFFFFF);
        c.drawCircle(on ? sw.right - 30 * u : sw.left + 30 * u, sw.centerY(), 24 * u, p);
        btns.add(new Btn(r, () -> { Sfx.play(Sfx.CLICK); a.run(); }));
        return y + 130 * u;
    }

    void loadLeader() {
        leader = null;
        if (!net.signedIn()) return;
        net.leaderboard((l, err) -> { if (err != null) showToast(err); else leader = l; });
    }

    void drawLeader(Canvas c) {
        header(c, L.t("อันดับ", "Leaderboard"));
        if (!net.signedIn()) {
            text(c, L.t("เข้าสู่ระบบในหน้าออนไลน์ก่อน", "Sign in on the Online screen first"), W / 2f, H * 0.4f, 36 * u, 0xFFAAB4CC);
            return;
        }
        List<Net.Player> l = leader;
        if (l == null) { text(c, L.t("กำลังโหลด...", "Loading..."), W / 2f, H * 0.4f, 36 * u, 0xFFAAB4CC); return; }
        RectF view = new RectF(0, 210 * u, W, H - 20 * u);
        float rh = 130 * u;
        beginScroll(c, view, l.size() * rh + 20 * u);
        float y = view.top;
        for (int i = 0; i < l.size(); i++) {
            Net.Player pl = l.get(i);
            int rk = Profile.rankOf(pl.rating);
            RectF r = new RectF(40 * u, y, W - 40 * u, y + rh - 16 * u);
            boolean mine = pl.uid.equals(net.uid);
            card(c, r, mine ? 0xFFF2C14E : Profile.RANK_COLOR[rk], 24 * u);
            int[] medal = {0xFFF2C14E, 0xFFC8D2E0, 0xFFCD8B5A};
            text(c, "#" + (i + 1), r.left + 70 * u, r.centerY() + 14 * u, 40 * u, i < 3 ? medal[i] : 0xFFAAB4CC, Paint.Align.CENTER, 0, true);
            rankBadge(c, r.left + 175 * u, r.centerY(), 42 * u, rk);
            text(c, pl.name, r.left + 240 * u, r.centerY() - 4 * u, 34 * u, 0xFFFFFFFF, Paint.Align.LEFT, 420 * u);
            text(c, (L.en ? Profile.RANK[rk] : Profile.RANK_TH[rk]) + " • Lv " + pl.level, r.left + 240 * u, r.centerY() + 36 * u, 24 * u, Profile.RANK_COLOR[rk], Paint.Align.LEFT, 0);
            text(c, String.valueOf(pl.rating), r.right - 40 * u, r.centerY() + 16 * u, 44 * u, 0xFFFFFFFF, Paint.Align.RIGHT, 0, true);
            y += rh;
        }
        endScroll(c);
    }
}
