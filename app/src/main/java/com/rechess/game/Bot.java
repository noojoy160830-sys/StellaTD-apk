package com.rechess.game;

import java.util.Random;

/** The bots: twelve strength levels from Elo 10 to 3000, each with a name and a playing style. */
final class Bot {
    enum Style {
        BALANCED(1f, 1f, 1f), AGGRESSIVE(1.3f, 1.6f, 0.8f), SOLID(0.9f, 0.8f, 1.4f), TACTICAL(1.4f, 1.1f, 0.9f), POSITIONAL(1.1f, 1f, 1.3f);
        final float mobility, kingSafety, pawns;

        Style(float m, float k, float p) { mobility = m; kingSafety = k; pawns = p; }
    }

    static final int[] ELO = {10, 100, 200, 400, 600, 1000, 1200, 1500, 1700, 2000, 2500, 3000};
    static final String[] NAME = {"Pip", "Bumble", "Nova", "Rook-ie", "Mira", "Kai", "Sable", "Orion", "Vega", "Atlas", "Zenith", "Re:Zero"};
    static final Style[] STYLE = {Style.BALANCED, Style.AGGRESSIVE, Style.BALANCED, Style.AGGRESSIVE, Style.SOLID, Style.TACTICAL,
            Style.POSITIONAL, Style.AGGRESSIVE, Style.SOLID, Style.TACTICAL, Style.POSITIONAL, Style.BALANCED};
    static final String[] BIO = {
            "เพิ่งรู้ว่าม้าเดินเป็นตัว L • เดินมั่วสุด ๆ",
            "ชอบกินหมากที่เห็น ไม่ค่อยดูว่าจะโดนกินคืน",
            "เริ่มรู้ว่าต้องป้องกันหมากตัวเองบ้าง",
            "บุกแบบไม่คิดหน้าหลัง ชอบเอาควีนออกเร็ว",
            "เล่นปลอดภัย ไม่ค่อยเสี่ยง แต่ยังพลาดบ่อย",
            "เห็นแท็คติก 2-3 ตา ชอบส้อมกับตรึงหมาก",
            "วางหมากดี คุมกลางกระดาน เล่นช้า ๆ แต่แน่น",
            "ผู้เล่นสโมสร บุกฝั่งคิงอย่างมีแผน",
            "ป้องกันเหนียว รอให้คุณพลาดแล้วค่อยลงโทษ",
            "ระดับ Expert คิดลึก แท็คติกคม",
            "ระดับ Master แทบไม่พลาด เล่นได้ทุกรูปแบบ",
            "บอทสูงสุดของ Re:Chess คิดลึกที่สุดที่มือถือทำได้"};
    static final String[] BIO_EN = {
            "Just learned the knight moves in an L • plays at random",
            "Grabs whatever it sees, rarely checks for recaptures",
            "Starting to protect its own pieces",
            "Attacks without a plan, loves an early queen",
            "Plays it safe, but still slips up",
            "Sees 2-3 move tactics: forks and pins",
            "Good piece placement, controls the centre",
            "Club player with a real kingside attack",
            "Stubborn defender who punishes mistakes",
            "Expert level: deep, sharp tactics",
            "Master level: hardly ever blunders",
            "The strongest Re:Chess bot: thinks as deep as your phone allows"};
    static final int[] COLOR = {0xFF9EE6A0, 0xFFB8E07A, 0xFF7AD8E0, 0xFF7AB0FF, 0xFF9A8CFF, 0xFFC47AFF,
            0xFFFF7AD0, 0xFFFF7A7A, 0xFFFFA24A, 0xFFFFD23F, 0xFFFFF2A0, 0xFFFFFFFF};
    static final int COUNT = ELO.length;

    // a small opening book (UCI) so stronger bots don't always play the same game
    static final String[] BOOK = {
            "e2e4 e7e5 g1f3 b8c6 f1b5 a7a6 b5a4 g8f6", "e2e4 e7e5 g1f3 b8c6 f1c4 f8c5 c2c3 g8f6", "e2e4 e7e5 g1f3 b8c6 d2d4 e5d4 f3d4 g8f6",
            "e2e4 c7c5 g1f3 d7d6 d2d4 c5d4 f3d4 g8f6", "e2e4 c7c5 g1f3 b8c6 d2d4 c5d4 f3d4 g7g6", "e2e4 c7c5 b1c3 b8c6 g2g3 g7g6",
            "e2e4 e7e6 d2d4 d7d5 b1c3 g8f6 c1g5 f8e7", "e2e4 c7c6 d2d4 d7d5 b1c3 d5e4 c3e4 c8f5", "e2e4 d7d5 e4d5 d8d5 b1c3 d5a5",
            "d2d4 d7d5 c2c4 e7e6 b1c3 g8f6 c1g5 f8e7", "d2d4 d7d5 c2c4 c7c6 g1f3 g8f6 b1c3 d5c4", "d2d4 g8f6 c2c4 g7g6 b1c3 f8g7 e2e4 d7d6",
            "d2d4 g8f6 c2c4 e7e6 b1c3 f8b4 e2e3 e8g8", "d2d4 g8f6 c2c4 e7e6 g1f3 b7b6 g2g3 c8b7", "c2c4 e7e5 b1c3 g8f6 g1f3 b8c6",
            "g1f3 d7d5 g2g3 g8f6 f1g2 e7e6 e1g1 f8e7", "e2e4 g7g6 d2d4 f8g7 b1c3 d7d6", "d2d4 f7f5 g2g3 g8f6 f1g2 e7e6"};

    final int level;
    final Random rnd;

    Bot(int level, long seed) {
        this.level = Math.max(0, Math.min(COUNT - 1, level));
        this.rnd = new Random(seed);
    }

    /** UCI moves played so far must match a book line for the book to be used */
    String bookMove(java.util.List<String> played) {
        if (level < 5 || played.size() >= 8) return null;
        java.util.List<String> cands = new java.util.ArrayList<>();
        for (String line : BOOK) {
            String[] mv = line.split(" ");
            if (mv.length <= played.size()) continue;
            boolean ok = true;
            for (int i = 0; i < played.size(); i++) if (!mv[i].equals(played.get(i))) { ok = false; break; }
            if (ok) cands.add(mv[played.size()]);
        }
        return cands.isEmpty() ? null : cands.get(rnd.nextInt(cands.size()));
    }

    /** think time this level uses (ms) */
    long timeFor() {
        long[] t = {0, 0, 120, 200, 300, 450, 600, 700, 1000, 1500, 2800, 5000};
        return t[level];
    }

    /** choose a move for the position; may take a few seconds at the top levels (call off the UI thread) */
    int choose(Board pos, java.util.List<String> played, Engine eng) {
        Board b = pos;
        int[] legal = new int[256];
        int n = b.legal(legal);
        if (n == 0) return 0;
        String bk = bookMove(played);
        if (bk != null) {
            int m = b.parseUci(bk);
            if (m != 0) return m;
        }
        eng.style = STYLE[level];
        switch (level) {
            case 0: return legal[rnd.nextInt(n)];
            case 1: {
                // knows captures are good, sees nothing deeper
                if (rnd.nextFloat() < 0.35f) return legal[rnd.nextInt(n)];
                int best = legal[0], bv = Integer.MIN_VALUE;
                for (int i = 0; i < n; i++) {
                    int m = legal[i];
                    int v = (Board.flags(m) & Board.F_CAPTURE) != 0 && (Board.flags(m) & Board.F_EP) == 0 ? Engine.SEE_VAL[b.sq[Board.to(m)] % 6] : 0;
                    if (Board.promo(m) == Board.QUEEN) v += 800;
                    if (b.make(m)) {
                        if (b.inCheck() && !b.hasLegal()) v += 100000; // takes a mate in one when it trips over it
                        b.unmake();
                    }
                    v += rnd.nextInt(90);
                    if (v > bv) { bv = v; best = m; }
                }
                return best;
            }
            default:
        }
        if (level <= 6) {
            // weaker bots: score every move with a shallow search, then pick with randomness
            int[] depth = {0, 0, 1, 1, 2, 3, 3};
            int[] temp = {0, 0, 110, 80, 60, 40, 24};
            float[] wild = {0, 0, 0.07f, 0.045f, 0.03f, 0.015f, 0.006f};
            if (rnd.nextFloat() < wild[level]) return legal[rnd.nextInt(n)];
            eng.noise = level <= 4 ? 40 : 20;
            int[][] sc = eng.rootScores(depth[level], timeFor() * 3);
            eng.noise = 0;
            int max = -Engine.INF;
            for (int[] s : sc) max = Math.max(max, s[1]);
            // never miss a mate in one at 1000+
            if (level >= 5 && max > Engine.MATE - 100) for (int[] s : sc) if (s[1] == max) return s[0];
            double sum = 0;
            double[] w = new double[sc.length];
            for (int i = 0; i < sc.length; i++) {
                w[i] = sc[i][1] <= -Engine.INF ? 0 : Math.exp((sc[i][1] - max) / (double) temp[level]);
                sum += w[i];
            }
            double x = rnd.nextDouble() * sum;
            for (int i = 0; i < sc.length; i++) { x -= w[i]; if (x <= 0) return sc[i][0]; }
            return sc[0][0];
        }
        int[] depthCap = {0, 0, 0, 0, 0, 0, 0, 5, 7, 64, 64, 64};
        int[] noise = {0, 0, 0, 0, 0, 0, 0, 18, 8, 0, 0, 0};
        eng.noise = noise[level];
        int m = eng.think(timeFor(), depthCap[level]);
        eng.noise = 0;
        return m;
    }

    /** a strong hint for the player (Elo 2000 settings, short think) */
    static int hint(Board b, Engine eng) {
        eng.style = Style.BALANCED;
        eng.noise = 0;
        return eng.think(900, 64);
    }
}
