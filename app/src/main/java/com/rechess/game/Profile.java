package com.rechess.game;

import java.util.LinkedHashMap;
import java.util.Map;

/** The player's progress and settings: coins, XP level, online rating rank, bot records. */
final class Profile {
    final Store sp;
    String name = "";
    int coins, xp, rating = 1000;
    int games, wins, losses, draws, onlineGames, onlineWins;
    /** per bot level: 0 never beaten, 1 drawn, 2 beaten */
    final int[] botBest = new int[Bot.COUNT];
    final int[] botWins = new int[Bot.COUNT];
    long saveTime;
    // settings
    int boardTheme, pieceSet;
    boolean sound = true, showLegal = true, coords = true, autoQueen, thai = true, confirmResign = true;
    // last bot setup
    int lastBot = 4, lastColor = 2, lastTime;
    /** an unfinished bot / local game: "mode|level|color|base|inc|wt|bt|uci uci ..." */
    String resume = "";

    Profile(Store sp) {
        this.sp = sp;
        load();
    }

    void load() {
        name = sp.getString("name", "");
        coins = sp.getInt("coins", 200);
        xp = sp.getInt("xp", 0);
        rating = sp.getInt("rating", 1000);
        games = sp.getInt("games", 0);
        wins = sp.getInt("wins", 0);
        losses = sp.getInt("losses", 0);
        draws = sp.getInt("draws", 0);
        onlineGames = sp.getInt("onlineGames", 0);
        onlineWins = sp.getInt("onlineWins", 0);
        int[] bb = ints(sp.getString("botBest", ""), Bot.COUNT), bw = ints(sp.getString("botWins", ""), Bot.COUNT);
        System.arraycopy(bb, 0, botBest, 0, Bot.COUNT);
        System.arraycopy(bw, 0, botWins, 0, Bot.COUNT);
        boardTheme = sp.getInt("boardTheme", 0);
        pieceSet = sp.getInt("pieceSet", 0);
        sound = sp.getBoolean("sound", true);
        showLegal = sp.getBoolean("showLegal", true);
        coords = sp.getBoolean("coords", true);
        autoQueen = sp.getBoolean("autoQueen", false);
        thai = sp.getBoolean("thai", true);
        confirmResign = sp.getBoolean("confirmResign", true);
        lastBot = sp.getInt("lastBot", 4);
        lastColor = sp.getInt("lastColor", 2);
        lastTime = sp.getInt("lastTime", 0);
        resume = sp.getString("resume", "");
        try { saveTime = Long.parseLong(sp.getString("saveTime", "0")); } catch (NumberFormatException e) { saveTime = 0; }
    }

    static int[] ints(String s, int n) {
        int[] out = new int[n];
        if (s == null || s.isEmpty()) return out;
        String[] p = s.split(",");
        for (int i = 0; i < Math.min(n, p.length); i++) try { out[i] = Integer.parseInt(p[i].trim()); } catch (NumberFormatException ignored) { }
        return out;
    }

    static String str(int[] a) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < a.length; i++) b.append(i > 0 ? "," : "").append(a[i]);
        return b.toString();
    }

    Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("coins", coins);
        m.put("xp", xp);
        m.put("rating", rating);
        m.put("games", games);
        m.put("wins", wins);
        m.put("losses", losses);
        m.put("draws", draws);
        m.put("onlineGames", onlineGames);
        m.put("onlineWins", onlineWins);
        m.put("botBest", str(botBest));
        m.put("botWins", str(botWins));
        m.put("boardTheme", boardTheme);
        m.put("pieceSet", pieceSet);
        m.put("sound", sound);
        m.put("showLegal", showLegal);
        m.put("coords", coords);
        m.put("autoQueen", autoQueen);
        m.put("thai", thai);
        m.put("confirmResign", confirmResign);
        m.put("lastBot", lastBot);
        m.put("lastColor", lastColor);
        m.put("lastTime", lastTime);
        m.put("resume", resume == null ? "" : resume);
        m.put("saveTime", String.valueOf(saveTime));
        return m;
    }

    void save() {
        saveTime = System.currentTimeMillis();
        sp.write(toMap(), false);
    }

    /** progress worth syncing to the cloud (no device settings) */
    Map<String, Object> progress() {
        Map<String, Object> m = toMap();
        for (String k : new String[]{"boardTheme", "pieceSet", "sound", "showLegal", "coords", "autoQueen", "thai", "confirmResign", "resume"}) m.remove(k);
        return m;
    }

    // ------------------------------------------------------------------ levels and ranks
    static int xpFor(int level) { return 100 + 60 * (level - 1); }

    int level() {
        int lv = 1, left = xp;
        while (left >= xpFor(lv)) { left -= xpFor(lv); lv++; }
        return lv;
    }

    /** XP into the current level, and the XP that level needs */
    int[] levelProgress() {
        int lv = 1, left = xp;
        while (left >= xpFor(lv)) { left -= xpFor(lv); lv++; }
        return new int[]{left, xpFor(lv)};
    }

    static final String[] RANK = {"Bronze", "Silver", "Gold", "Platinum", "Diamond", "Master", "Grandmaster"};
    static final String[] RANK_TH = {"บรอนซ์", "ซิลเวอร์", "โกลด์", "แพลทินัม", "ไดมอนด์", "มาสเตอร์", "แกรนด์มาสเตอร์"};
    static final int[] RANK_MIN = {0, 1000, 1200, 1400, 1600, 1800, 2000};
    static final int[] RANK_COLOR = {0xFFCD8B5A, 0xFFC8D2E0, 0xFFF2C14E, 0xFF5EE0D0, 0xFF7AB8FF, 0xFFC47AFF, 0xFFFF6A6A};

    static int rankOf(int rating) {
        int r = 0;
        for (int i = 0; i < RANK_MIN.length; i++) if (rating >= RANK_MIN[i]) r = i;
        return r;
    }

    /** highest bot ever beaten (-1 none) */
    int bestBotBeaten() {
        int b = -1;
        for (int i = 0; i < Bot.COUNT; i++) if (botBest[i] == 2) b = i;
        return b;
    }

    // ------------------------------------------------------------------ rewards
    static final class Reward { int coins, xp, rating; boolean levelUp, firstWin; }

    /** result: 1 win, 0 draw, -1 loss (from my side) */
    Reward botGame(int level, int result, boolean usedHelp) {
        Reward r = new Reward();
        int lv0 = level();
        games++;
        if (result > 0) {
            wins++;
            botWins[level]++;
            r.firstWin = botBest[level] < 2;
            botBest[level] = 2;
            r.coins = 10 + level * 8 + (r.firstWin ? 50 + level * 25 : 0);
            r.xp = 30 + level * 6;
        } else if (result == 0) {
            draws++;
            if (botBest[level] < 1) botBest[level] = 1;
            r.coins = 4 + level * 3;
            r.xp = 15 + level * 3;
        } else {
            losses++;
            r.coins = 2;
            r.xp = 8;
        }
        // hints and takebacks halve the reward
        if (usedHelp) { r.coins /= 2; r.xp /= 2; }
        coins += r.coins;
        xp += r.xp;
        r.levelUp = level() > lv0;
        save();
        return r;
    }

    Reward localGame() {
        Reward r = new Reward();
        r.xp = 5;
        xp += 5;
        save();
        return r;
    }

    /** Elo update for an online game against `opp` (K = 32, first 20 games K = 40) */
    Reward onlineGame(int opp, int result) {
        Reward r = new Reward();
        int lv0 = level();
        double exp = 1 / (1 + Math.pow(10, (opp - rating) / 400.0));
        double score = result > 0 ? 1 : result == 0 ? 0.5 : 0;
        int k = onlineGames < 20 ? 40 : 32;
        r.rating = (int) Math.round(k * (score - exp));
        rating = Math.max(100, rating + r.rating);
        onlineGames++;
        games++;
        if (result > 0) { onlineWins++; wins++; r.coins = 40; r.xp = 60; }
        else if (result == 0) { draws++; r.coins = 15; r.xp = 30; }
        else { losses++; r.coins = 5; r.xp = 15; }
        coins += r.coins;
        xp += r.xp;
        r.levelUp = level() > lv0;
        save();
        return r;
    }
}
