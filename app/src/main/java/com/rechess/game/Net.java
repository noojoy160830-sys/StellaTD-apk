package com.rechess.game;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Online play over Firebase (Auth + Realtime Database REST).
 *   rc_public/<uid>          = {name, rating, level, t}
 *   rc_users/<uid>           = saved progress (private)
 *   rc_queue/<tc>/<uid>      = {name, rating, t, game?}     quick match waiting list per time control
 *   rc_rooms/<code>          = {host, name, rating, tc, t, game?}
 *   rc_games/<id>            = {w, b, wn, bn, wr, br, tc, moves, wt, bt, t, result, reason, draw, seen_w, seen_b}
 */
final class Net {
    static final String DOMAIN = "@rechess.game";
    final SharedPreferences sp;
    final ExecutorService bg = Executors.newSingleThreadExecutor();
    final Handler ui;
    String uid, name, idToken, refreshToken;
    long tokenExp;

    interface Cb<T> { void done(T result, String error); }

    interface Job<T> { T run() throws Exception; }

    Net(Context ctx) {
        sp = ctx.getSharedPreferences("rechess_net", Context.MODE_PRIVATE);
        ui = new Handler(Looper.getMainLooper());
        uid = sp.getString("uid", null);
        name = sp.getString("name", null);
        refreshToken = sp.getString("refresh", null);
    }

    boolean signedIn() { return uid != null && refreshToken != null; }

    static final class UserError extends Exception { UserError(String m) { super(m); } }

    <T> void async(Job<T> job, Cb<T> cb) {
        bg.execute(() -> {
            T r = null;
            String err = null;
            try { r = job.run(); } catch (Exception e) { err = friendly(e); }
            final T fr = r;
            final String fe = err;
            if (cb != null) ui.post(() -> cb.done(fr, fe));
        });
    }

    static String friendly(Exception e) {
        if (e instanceof UserError) return e.getMessage();
        String m = e.getMessage() == null ? e.toString() : e.getMessage();
        if (m.contains("EMAIL_EXISTS")) return L.t("ชื่อนี้ถูกใช้ไปแล้ว", "This name is already taken");
        if (m.contains("EMAIL_NOT_FOUND") || m.contains("INVALID_LOGIN_CREDENTIALS") || m.contains("INVALID_PASSWORD"))
            return L.t("ชื่อหรือรหัสผ่านไม่ถูกต้อง", "Wrong name or password");
        if (m.contains("WEAK_PASSWORD")) return L.t("รหัสผ่านต้องยาวอย่างน้อย 6 ตัว", "Password must be at least 6 characters");
        if (m.contains("TOO_MANY_ATTEMPTS")) return L.t("ลองบ่อยเกินไป รอสักครู่", "Too many attempts, try later");
        if (m.contains("Permission denied") || m.startsWith("401"))
            return L.t("ไม่มีสิทธิ์เข้าถึงฐานข้อมูล (วางกฎ database.rules.json ของ Re:Chess แล้วกด Publish)", "Permission denied (publish the Re:Chess database.rules.json)");
        if (e instanceof java.net.UnknownHostException || e instanceof java.net.SocketTimeoutException || e instanceof java.net.ConnectException)
            return L.t("เชื่อมต่ออินเทอร์เน็ตไม่ได้", "No internet connection");
        return L.t("เกิดข้อผิดพลาด: ", "Error: ") + m;
    }

    private static String authBase() { return Http.overrideBase != null ? Http.overrideBase + "/auth" : "https://identitytoolkit.googleapis.com/v1"; }

    private static String tokenBase() { return Http.overrideBase != null ? Http.overrideBase + "/token" : "https://securetoken.googleapis.com/v1"; }

    private static String dbBase() {
        if (Http.overrideBase != null) return Http.overrideBase + "/db";
        String u = FirebaseConfig.DB_URL.trim();
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u;
    }

    private static Map<String, Object> call(String method, String url, Object body) throws Exception {
        Http.Res r = Http.request(method, url, body == null ? null : Json.write(body), null);
        Object parsed = r.body.isEmpty() ? null : Json.parse(r.body);
        if (!r.ok()) {
            Map<String, Object> m = Json.obj(parsed);
            String msg = String.valueOf(r.code);
            if (m != null) {
                Object er = m.get("error");
                if (er instanceof Map) msg = Json.str(Json.obj(er), "message", msg);
                else if (er != null) msg = er.toString();
            }
            throw new Exception(msg);
        }
        Map<String, Object> m = Json.obj(parsed);
        if (m == null) {
            m = new LinkedHashMap<>();
            m.put("_value", parsed);
        }
        return m;
    }

    // ------------------------------------------------------------------ auth
    static String norm(String u) { return u == null ? "" : u.trim().toLowerCase(java.util.Locale.US); }

    static String email(String user) {
        StringBuilder b = new StringBuilder();
        for (char ch : norm(user).toCharArray()) {
            if ((ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9') || ch == '_' || ch == '.' || ch == '-') b.append(ch);
            else b.append('x').append(Integer.toHexString(ch));
        }
        return b + DOMAIN;
    }

    private void session(Map<String, Object> r, String displayName) {
        idToken = Json.str(r, "idToken", Json.str(r, "id_token", null));
        refreshToken = Json.str(r, "refreshToken", Json.str(r, "refresh_token", refreshToken));
        uid = Json.str(r, "localId", Json.str(r, "user_id", uid));
        int exp = Json.num(r, "expiresIn", Json.num(r, "expires_in", 3600));
        tokenExp = System.currentTimeMillis() + (exp - 120) * 1000L;
        if (displayName != null) name = displayName;
        sp.edit().putString("uid", uid).putString("name", name).putString("refresh", refreshToken).apply();
    }

    String token() throws Exception {
        if (idToken != null && System.currentTimeMillis() < tokenExp) return idToken;
        if (refreshToken == null) throw new UserError(L.t("ยังไม่ได้เข้าสู่ระบบ", "Not signed in"));
        String body = "grant_type=refresh_token&refresh_token=" + URLEncoder.encode(refreshToken, "UTF-8");
        Http.Res r = Http.request("POST", tokenBase() + "/token?key=" + FirebaseConfig.API_KEY, body, "application/x-www-form-urlencoded");
        if (!r.ok()) throw new Exception("token " + r.code);
        session(Json.obj(Json.parse(r.body)), null);
        return idToken;
    }

    void register(String user, String pass, Cb<String> cb) {
        async(() -> {
            String n = user.trim();
            if (n.length() < 3 || n.length() > 16) throw new UserError(L.t("ชื่อต้องยาว 3-16 ตัวอักษร", "Name must be 3-16 characters"));
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("email", email(n));
            b.put("password", pass);
            b.put("returnSecureToken", true);
            session(call("POST", authBase() + "/accounts:signUp?key=" + FirebaseConfig.API_KEY, b), n);
            return uid;
        }, cb);
    }

    void login(String user, String pass, Cb<String> cb) {
        async(() -> {
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("email", email(user));
            b.put("password", pass);
            b.put("returnSecureToken", true);
            session(call("POST", authBase() + "/accounts:signInWithPassword?key=" + FirebaseConfig.API_KEY, b), user.trim());
            Map<String, Object> pub = Json.obj(get("rc_public/" + uid));
            if (pub != null && pub.get("name") != null) { name = pub.get("name").toString(); sp.edit().putString("name", name).apply(); }
            return uid;
        }, cb);
    }

    void logout() {
        uid = null;
        name = null;
        idToken = null;
        refreshToken = null;
        sp.edit().clear().apply();
    }

    // ------------------------------------------------------------------ database
    Object get(String path) throws Exception {
        Map<String, Object> m = call("GET", dbBase() + "/" + path + ".json?auth=" + token(), null);
        return m.containsKey("_value") && m.size() == 1 ? m.get("_value") : m;
    }

    void put(String path, Object v) throws Exception { call("PUT", dbBase() + "/" + path + ".json?auth=" + token(), v); }

    void patch(String path, Map<String, Object> v) throws Exception { call("PATCH", dbBase() + "/" + path + ".json?auth=" + token(), v); }

    void delete(String path) throws Exception { call("DELETE", dbBase() + "/" + path + ".json?auth=" + token(), null); }

    static long num(Object o) {
        if (o instanceof Number) return ((Number) o).longValue();
        try { return o == null ? 0 : Long.parseLong(o.toString()); } catch (NumberFormatException e) { return 0; }
    }

    static Map<String, Object> obj(Object o) {
        Map<String, Object> m = Json.obj(o);
        return m == null ? new LinkedHashMap<>() : m;
    }

    static Map<String, Object> serverTime() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(".sv", "timestamp");
        return m;
    }

    /** publish my name / rating / level and back up my progress */
    void sync(Profile pf, Cb<Boolean> cb) {
        if (!signedIn()) return;
        final Map<String, Object> prog = pf.progress();
        final int rating = pf.rating, lv = pf.level();
        async(() -> {
            Map<String, Object> pub = new LinkedHashMap<>();
            pub.put("name", name);
            pub.put("rating", rating);
            pub.put("level", lv);
            pub.put("t", serverTime());
            put("rc_public/" + uid, pub);
            put("rc_users/" + uid, prog);
            return true;
        }, cb);
    }

    /** the saved progress of this account, or null */
    void loadProgress(Cb<Map<String, Object>> cb) {
        async(() -> Json.obj(get("rc_users/" + uid)), cb);
    }

    static final class Player { String uid, name; int rating, level; }

    void leaderboard(Cb<List<Player>> cb) {
        async(() -> {
            List<Player> l = new ArrayList<>();
            for (Map.Entry<String, Object> e : obj(get("rc_public")).entrySet()) {
                Map<String, Object> m = obj(e.getValue());
                Player p = new Player();
                p.uid = e.getKey();
                p.name = Json.str(m, "name", "?");
                p.rating = (int) num(m.get("rating"));
                p.level = (int) num(m.get("level"));
                l.add(p);
            }
            l.sort((a, b) -> b.rating - a.rating);
            return l;
        }, cb);
    }

    // ------------------------------------------------------------------ games
    static final class Game {
        String id, w, b, wn, bn, moves = "", result = "", reason = "", draw = "";
        int wr, br, tc;
        long wt, bt, t;
    }

    static Game parseGame(String id, Map<String, Object> m) {
        if (m == null || m.isEmpty()) return null;
        Game g = new Game();
        g.id = id;
        g.w = Json.str(m, "w", "");
        g.b = Json.str(m, "b", "");
        g.wn = Json.str(m, "wn", "?");
        g.bn = Json.str(m, "bn", "?");
        g.wr = (int) num(m.get("wr"));
        g.br = (int) num(m.get("br"));
        g.tc = (int) num(m.get("tc"));
        g.moves = Json.str(m, "moves", "");
        g.wt = num(m.get("wt"));
        g.bt = num(m.get("bt"));
        g.t = num(m.get("t"));
        g.result = Json.str(m, "result", "");
        g.reason = Json.str(m, "reason", "");
        g.draw = Json.str(m, "draw", "");
        return g;
    }

    static String newId(String prefix) {
        String a = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        StringBuilder b = new StringBuilder(prefix);
        java.util.Random r = new java.util.Random();
        for (int i = 0; i < 6; i++) b.append(a.charAt(r.nextInt(a.length())));
        return b.toString();
    }

    /** create a game between me and another player; colours are random */
    Game createGame(String otherUid, String otherName, int otherRating, int myRating, int tc) throws Exception {
        boolean white = Math.random() < 0.5;
        String id = newId("G") + Long.toString(System.currentTimeMillis() % 100000, 36);
        long base = Match.TIME[tc][0] * 60000L;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("w", white ? uid : otherUid);
        m.put("b", white ? otherUid : uid);
        m.put("wn", white ? name : otherName);
        m.put("bn", white ? otherName : name);
        m.put("wr", white ? myRating : otherRating);
        m.put("br", white ? otherRating : myRating);
        m.put("tc", tc);
        m.put("moves", "");
        m.put("wt", base);
        m.put("bt", base);
        m.put("t", serverTime());
        m.put("result", "");
        put("rc_games/" + id, m);
        return parseGame(id, Json.obj(get("rc_games/" + id)));
    }

    // ---- quick match: wait in rc_queue/<tc>; whoever finds a waiting player starts the game
    volatile boolean searching;

    /** one matchmaking step: returns a game once matched, else null (call every ~1.5 s while searching) */
    Game quickStep(int tc, int rating) throws Exception {
        String q = "rc_queue/" + tc;
        Map<String, Object> mine = Json.obj(get(q + "/" + uid));
        if (mine != null && "pending".equals(String.valueOf(mine.get("game")))) return null; // being matched right now
        if (mine != null && mine.get("game") != null) {
            String gid = mine.get("game").toString();
            delete(q + "/" + uid);
            return parseGame(gid, Json.obj(get("rc_games/" + gid)));
        }
        long now = System.currentTimeMillis();
        Map<String, Object> all = obj(get(q));
        String best = null;
        long bestT = Long.MAX_VALUE;
        for (Map.Entry<String, Object> e : all.entrySet()) {
            if (e.getKey().equals(uid)) continue;
            Map<String, Object> o = obj(e.getValue());
            if (o.get("game") != null) continue;
            long t = num(o.get("t"));
            if (now - t > 45000 && t > 0) continue; // stale
            // only the higher uid starts a game, so two players never start two games with each other
            if (uid.compareTo(e.getKey()) < 0) continue;
            if (t < bestT) { bestT = t; best = e.getKey(); }
        }
        if (best != null) {
            Map<String, Object> o = obj(all.get(best));
            try {
                put(q + "/" + best + "/game", "pending");
            } catch (Exception taken) {
                best = null;
            }
            if (best != null) {
                Game g = createGame(best, Json.str(o, "name", "?"), (int) num(o.get("rating")), rating, tc);
                put(q + "/" + best + "/game", g.id);
                if (mine != null) delete(q + "/" + uid);
                return g;
            }
        }
        // keep my spot fresh
        Map<String, Object> me = new LinkedHashMap<>();
        me.put("name", name);
        me.put("rating", rating);
        me.put("t", now);
        if (mine == null || num(mine.get("t")) < now - 15000) put(q + "/" + uid, me);
        return null;
    }

    void leaveQueue(int tc) {
        async(() -> { delete("rc_queue/" + tc + "/" + uid); return true; }, null);
    }

    // ---- private rooms by code
    void createRoom(int tc, int rating, Cb<String> cb) {
        async(() -> {
            String code = newId("").substring(0, 5);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("host", uid);
            m.put("name", name);
            m.put("rating", rating);
            m.put("tc", tc);
            m.put("t", System.currentTimeMillis());
            put("rc_rooms/" + code, m);
            return code;
        }, cb);
    }

    /** host: has someone joined my room? */
    Game roomStep(String code) throws Exception {
        Map<String, Object> r = Json.obj(get("rc_rooms/" + code));
        if (r == null) throw new UserError(L.t("ห้องถูกปิดแล้ว", "The room was closed"));
        Object g = r.get("game");
        if (g == null) return null;
        delete("rc_rooms/" + code);
        return parseGame(g.toString(), Json.obj(get("rc_games/" + g)));
    }

    void joinRoom(String code, int rating, Cb<Game> cb) {
        async(() -> {
            String c = code.trim().toUpperCase(java.util.Locale.US);
            Map<String, Object> r = Json.obj(get("rc_rooms/" + c));
            if (r == null) throw new UserError(L.t("ไม่พบห้อง ", "No room ") + c);
            if (r.get("game") != null) throw new UserError(L.t("ห้องนี้เต็มแล้ว", "That room is full"));
            String host = Json.str(r, "host", "");
            if (host.equals(uid)) throw new UserError(L.t("นี่คือห้องของคุณเอง", "That's your own room"));
            Game g = createGame(host, Json.str(r, "name", "?"), (int) num(r.get("rating")), rating, (int) num(r.get("tc")));
            put("rc_rooms/" + c + "/game", g.id);
            return g;
        }, cb);
    }

    void closeRoom(String code) {
        async(() -> { delete("rc_rooms/" + code); return true; }, null);
    }

    // ---- in game
    Game fetch(String id) throws Exception { return parseGame(id, Json.obj(get("rc_games/" + id))); }

    void sendMove(String id, String moves, long wt, long bt, Cb<Boolean> cb) {
        async(() -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("moves", moves);
            m.put("wt", wt);
            m.put("bt", bt);
            m.put("t", serverTime());
            m.put("draw", "");
            patch("rc_games/" + id, m);
            return true;
        }, cb);
    }

    void sendResult(String id, String result, String reason) {
        async(() -> {
            Game g = fetch(id);
            if (g != null && !g.result.isEmpty()) return true; // first result stands
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("result", result);
            m.put("reason", reason);
            patch("rc_games/" + id, m);
            return true;
        }, null);
    }

    void offerDraw(String id, String value) {
        async(() -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("draw", value);
            patch("rc_games/" + id, m);
            return true;
        }, null);
    }
}
