package com.rechess.game;

import java.util.ArrayList;
import java.util.List;

/** One game being played: the board, the move record, clocks and the result. */
final class Match {
    static final int BOT = 0, LOCAL = 1, ONLINE = 2;
    static final int NONE = 0, WHITE_WINS = 1, BLACK_WINS = 2, DRAWN = 3;
    /** time controls: {minutes, increment seconds}; 0 minutes = no clock */
    static final int[][] TIME = {{0, 0}, {1, 0}, {3, 2}, {5, 0}, {10, 0}, {15, 10}};
    static final String[] TIME_NAME = {"∞", "1+0", "3+2", "5+0", "10+0", "15+10"};

    final int mode;
    final Board b;
    final Board start;
    /** for BOT / ONLINE: the colour I play */
    int me;
    int botLevel;
    final List<Integer> moves = new ArrayList<>();
    final List<String> san = new ArrayList<>(), uci = new ArrayList<>();
    // clocks (ms), -1 = no clock
    long base, inc, wt = -1, bt = -1, turnStart;
    boolean clockOn;
    int result = NONE;
    String reason = "";
    boolean usedHelp;
    int lastFrom = -1, lastTo = -1;
    /** captured material, by colour of the captured piece */
    final List<Integer> captured = new ArrayList<>();
    // online
    String gameId, oppName, oppUid;
    int oppRating;
    boolean rewarded;

    Match(int mode, int timeIndex, String fen) {
        this.mode = mode;
        b = fen == null ? new Board() : new Board(fen);
        start = b.copy();
        setTime(TIME[Math.max(0, Math.min(TIME.length - 1, timeIndex))][0] * 60000L, TIME[Math.max(0, Math.min(TIME.length - 1, timeIndex))][1] * 1000L);
    }

    void setTime(long baseMs, long incMs) {
        base = baseMs;
        inc = incMs;
        if (base > 0) { wt = bt = base; clockOn = true; }
        else { wt = bt = -1; clockOn = false; }
        turnStart = System.currentTimeMillis();
    }

    boolean over() { return result != NONE; }

    boolean myTurn() { return mode == LOCAL || b.side == me; }

    /** clock of a side right now */
    long clock(int side) {
        if (!clockOn) return -1;
        long t = side == 0 ? wt : bt;
        if (!over() && b.side == side && moves.size() >= (mode == ONLINE ? 0 : 0)) t -= System.currentTimeMillis() - turnStart;
        return Math.max(0, t);
    }

    /** play a legal move; returns false if it isn't legal or the game is over */
    boolean play(int m) {
        if (over() || m == 0) return false;
        int[] legal = new int[256];
        int n = b.legal(legal);
        boolean ok = false;
        for (int i = 0; i < n; i++) if (legal[i] == m) { ok = true; break; }
        if (!ok) return false;
        if (clockOn) {
            long now = System.currentTimeMillis();
            long used = now - turnStart;
            if (b.side == 0) wt = Math.max(0, wt - used) + inc;
            else bt = Math.max(0, bt - used) + inc;
            turnStart = now;
        }
        String s = b.san(m);
        String u = b.uci(m);
        int cap = (Board.flags(m) & Board.F_EP) != 0 ? (b.side ^ 1) * 6 : b.sq[Board.to(m)];
        b.make(m);
        moves.add(m);
        san.add(s);
        uci.add(u);
        if (cap >= 0) captured.add(cap);
        lastFrom = Board.from(m);
        lastTo = Board.to(m);
        checkEnd();
        return true;
    }

    void checkEnd() {
        int st = b.state();
        switch (st) {
            case Board.MATE: finish(b.side == 0 ? BLACK_WINS : WHITE_WINS, L.t("รุกจน (Checkmate)", "Checkmate")); break;
            case Board.STALEMATE: finish(DRAWN, L.t("อับ (Stalemate)", "Stalemate")); break;
            case Board.FIFTY: finish(DRAWN, L.t("กฎ 50 ตา", "50-move rule")); break;
            case Board.REPETITION: finish(DRAWN, L.t("ตำแหน่งซ้ำ 3 ครั้ง", "Threefold repetition")); break;
            case Board.MATERIAL: finish(DRAWN, L.t("หมากไม่พอรุกจน", "Insufficient material")); break;
            default:
        }
    }

    void finish(int r, String why) {
        if (over()) return;
        // freeze the clocks
        if (clockOn) {
            long used = System.currentTimeMillis() - turnStart;
            if (b.side == 0) wt = Math.max(0, wt - used); else bt = Math.max(0, bt - used);
            turnStart = System.currentTimeMillis();
        }
        result = r;
        reason = why;
    }

    /** a flag fell: the side with no time loses, unless the other side can't possibly mate */
    boolean checkFlag() {
        if (over() || !clockOn) return false;
        int s = b.side;
        if (clock(s) > 0) return false;
        if (s == 0) wt = 0; else bt = 0;
        // the opponent needs mating material to win on time
        int opp = s ^ 1;
        long mat = b.bb[opp * 6] | b.bb[opp * 6 + Board.ROOK] | b.bb[opp * 6 + Board.QUEEN];
        int minors = Long.bitCount(b.bb[opp * 6 + Board.KNIGHT] | b.bb[opp * 6 + Board.BISHOP]);
        if (mat == 0 && minors < 2) finish(DRAWN, L.t("หมดเวลา แต่หมากไม่พอรุกจน", "Time out vs insufficient material"));
        else finish(opp == 0 ? WHITE_WINS : BLACK_WINS, L.t("หมดเวลา", "Time out"));
        return true;
    }

    /** take back the last `n` plies (bot / local games) */
    boolean undo(int n) {
        if (moves.isEmpty()) return false;
        List<String> keep = new ArrayList<>(uci);
        int k = Math.max(0, keep.size() - n);
        rebuild(keep.subList(0, k));
        result = NONE;
        reason = "";
        turnStart = System.currentTimeMillis();
        return true;
    }

    /** replay a list of UCI moves from the start position (keeps the clocks) */
    void rebuild(List<String> list) {
        b.load(start.fen());
        moves.clear();
        san.clear();
        uci.clear();
        captured.clear();
        lastFrom = lastTo = -1;
        List<String> l = new ArrayList<>(list);
        for (String u : l) {
            int m = b.parseUci(u);
            if (m == 0) break;
            String s = b.san(m);
            int cap = (Board.flags(m) & Board.F_EP) != 0 ? (b.side ^ 1) * 6 : b.sq[Board.to(m)];
            b.make(m);
            moves.add(m);
            san.add(s);
            uci.add(u);
            if (cap >= 0) captured.add(cap);
            lastFrom = Board.from(m);
            lastTo = Board.to(m);
        }
    }

    /** position after `ply` moves (for reviewing the game) */
    Board positionAt(int ply) {
        Board x = start.copy();
        for (int i = 0; i < ply && i < uci.size(); i++) {
            int m = x.parseUci(uci.get(i));
            if (m == 0) break;
            x.make(m);
        }
        return x;
    }

    /** material balance from white's view (pawns = 1) */
    int material() {
        int[] v = {1, 3, 3, 5, 9, 0};
        int s = 0;
        for (int pt = 0; pt < 6; pt++) s += v[pt] * (Long.bitCount(b.bb[pt]) - Long.bitCount(b.bb[6 + pt]));
        return s;
    }

    /** PGN text of the game */
    String pgn(String white, String black) {
        StringBuilder p = new StringBuilder();
        String res = result == WHITE_WINS ? "1-0" : result == BLACK_WINS ? "0-1" : result == DRAWN ? "1/2-1/2" : "*";
        p.append("[Event \"Re:Chess\"]\n[White \"").append(white).append("\"]\n[Black \"").append(black).append("\"]\n[Result \"").append(res).append("\"]\n\n");
        for (int i = 0; i < san.size(); i++) {
            if (i % 2 == 0) p.append(i / 2 + 1).append(". ");
            p.append(san.get(i)).append(' ');
        }
        p.append(res);
        return p.toString();
    }

    /** "mode|level|me|base|inc|wt|bt|uci ..." for resuming after the app closes */
    String save() {
        if (mode == ONLINE || over()) return "";
        return mode + "|" + botLevel + "|" + me + "|" + base + "|" + inc + "|" + clock(0) + "|" + clock(1) + "|" + String.join(" ", uci) + "|" + (usedHelp ? 1 : 0);
    }

    static Match restore(String s) {
        if (s == null || s.isEmpty()) return null;
        try {
            String[] p = s.split("\\|", -1);
            Match m = new Match(Integer.parseInt(p[0]), 0, null);
            m.botLevel = Integer.parseInt(p[1]);
            m.me = Integer.parseInt(p[2]);
            m.setTime(Long.parseLong(p[3]), Long.parseLong(p[4]));
            List<String> l = new ArrayList<>();
            for (String u : p[7].trim().split(" ")) if (!u.isEmpty()) l.add(u);
            m.rebuild(l);
            if (m.clockOn) { m.wt = Long.parseLong(p[5]); m.bt = Long.parseLong(p[6]); m.turnStart = System.currentTimeMillis(); }
            m.usedHelp = p.length > 8 && p[8].equals("1");
            return m;
        } catch (RuntimeException e) {
            return null;
        }
    }
}
