package com.rechess.game;

/**
 * Chess position with bitboards. Squares: a1 = 0, b1 = 1 ... h8 = 63.
 * Pieces: 0 pawn, 1 knight, 2 bishop, 3 rook, 4 queen, 5 king; code = color * 6 + type (white = 0).
 * Moves are ints: from | to << 6 | promo << 12 (piece type 1-4) | flags << 16.
 */
final class Board {
    static final int WHITE = 0, BLACK = 1;
    static final int PAWN = 0, KNIGHT = 1, BISHOP = 2, ROOK = 3, QUEEN = 4, KING = 5;
    static final int F_CAPTURE = 1, F_EP = 2, F_CASTLE = 4, F_DOUBLE = 8;
    static final int WK = 1, WQ = 2, BK = 4, BQ = 8;

    final long[] bb = new long[12];
    final long[] occ = new long[2];
    long all;
    final int[] sq = new int[64];
    int side, castle, ep = -1, half, full = 1;
    long key;

    // undo stack
    static final int MAXPLY = 1024;
    final int[] uMove = new int[MAXPLY], uCap = new int[MAXPLY], uCastle = new int[MAXPLY], uEp = new int[MAXPLY], uHalf = new int[MAXPLY];
    final long[] uKey = new long[MAXPLY];
    int ply;

    // ------------------------------------------------------------------ tables
    static final long[] KNIGHT_ATT = new long[64], KING_ATT = new long[64];
    static final long[][] PAWN_ATT = new long[2][64];
    /** rays: 0 N, 1 NE, 2 E, 3 SE, 4 S, 5 SW, 6 W, 7 NW */
    static final long[][] RAY = new long[8][64];
    static final long[][] Z_PIECE = new long[12][64];
    static final long[] Z_CASTLE = new long[16], Z_EP = new long[8];
    static long Z_SIDE;
    static final int[] CASTLE_MASK = new int[64];

    static {
        int[][] kn = {{1, 2}, {2, 1}, {2, -1}, {1, -2}, {-1, -2}, {-2, -1}, {-2, 1}, {-1, 2}};
        int[][] dirs = {{0, 1}, {1, 1}, {1, 0}, {1, -1}, {0, -1}, {-1, -1}, {-1, 0}, {-1, 1}};
        for (int s = 0; s < 64; s++) {
            int f = s & 7, r = s >> 3;
            for (int[] d : kn) {
                int nf = f + d[0], nr = r + d[1];
                if (nf >= 0 && nf < 8 && nr >= 0 && nr < 8) KNIGHT_ATT[s] |= 1L << (nr * 8 + nf);
            }
            for (int[] d : dirs) {
                int nf = f + d[0], nr = r + d[1];
                if (nf >= 0 && nf < 8 && nr >= 0 && nr < 8) KING_ATT[s] |= 1L << (nr * 8 + nf);
            }
            for (int i = 0; i < 8; i++) {
                int nf = f + dirs[i][0], nr = r + dirs[i][1];
                while (nf >= 0 && nf < 8 && nr >= 0 && nr < 8) {
                    RAY[i][s] |= 1L << (nr * 8 + nf);
                    nf += dirs[i][0];
                    nr += dirs[i][1];
                }
            }
            if (r < 7) {
                if (f > 0) PAWN_ATT[WHITE][s] |= 1L << (s + 7);
                if (f < 7) PAWN_ATT[WHITE][s] |= 1L << (s + 9);
            }
            if (r > 0) {
                if (f > 0) PAWN_ATT[BLACK][s] |= 1L << (s - 9);
                if (f < 7) PAWN_ATT[BLACK][s] |= 1L << (s - 7);
            }
            CASTLE_MASK[s] = 15;
        }
        CASTLE_MASK[0] &= ~WQ;
        CASTLE_MASK[7] &= ~WK;
        CASTLE_MASK[4] &= ~(WK | WQ);
        CASTLE_MASK[56] &= ~BQ;
        CASTLE_MASK[63] &= ~BK;
        CASTLE_MASK[60] &= ~(BK | BQ);
        java.util.Random r = new java.util.Random(20251205L);
        for (int p = 0; p < 12; p++) for (int s = 0; s < 64; s++) Z_PIECE[p][s] = r.nextLong();
        for (int i = 0; i < 16; i++) Z_CASTLE[i] = r.nextLong();
        for (int i = 0; i < 8; i++) Z_EP[i] = r.nextLong();
        Z_SIDE = r.nextLong();
    }

    static long rayAtt(int dir, int s, long occ) {
        long a = RAY[dir][s], b = a & occ;
        if (b != 0) {
            // dirs 0,1,2,7 go "up" (higher squares): first blocker is the lowest bit
            int blk = (dir == 0 || dir == 1 || dir == 2 || dir == 7) ? Long.numberOfTrailingZeros(b) : 63 - Long.numberOfLeadingZeros(b);
            a ^= RAY[dir][blk];
        }
        return a;
    }

    static long rookAtt(int s, long occ) { return rayAtt(0, s, occ) | rayAtt(2, s, occ) | rayAtt(4, s, occ) | rayAtt(6, s, occ); }

    static long bishopAtt(int s, long occ) { return rayAtt(1, s, occ) | rayAtt(3, s, occ) | rayAtt(5, s, occ) | rayAtt(7, s, occ); }

    // ------------------------------------------------------------------ setup
    static final String START = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1";

    Board() { load(START); }

    Board(String fen) { load(fen); }

    Board copy() {
        Board b = new Board(fen());
        return b;
    }

    void clear() {
        java.util.Arrays.fill(bb, 0);
        occ[0] = occ[1] = all = 0;
        java.util.Arrays.fill(sq, -1);
        castle = 0;
        ep = -1;
        half = 0;
        full = 1;
        ply = 0;
        side = WHITE;
    }

    void put(int code, int s) {
        bb[code] |= 1L << s;
        occ[code / 6] |= 1L << s;
        all |= 1L << s;
        sq[s] = code;
        key ^= Z_PIECE[code][s];
    }

    void remove(int s) {
        int code = sq[s];
        if (code < 0) return;
        bb[code] &= ~(1L << s);
        occ[code / 6] &= ~(1L << s);
        all &= ~(1L << s);
        sq[s] = -1;
        key ^= Z_PIECE[code][s];
    }

    static final String PCH = "PNBRQKpnbrqk";

    boolean load(String fen) {
        clear();
        key = 0;
        try {
            String[] p = fen.trim().split("\\s+");
            int r = 7, f = 0;
            for (char ch : p[0].toCharArray()) {
                if (ch == '/') { r--; f = 0; }
                else if (Character.isDigit(ch)) f += ch - '0';
                else { put(PCH.indexOf(ch), r * 8 + f); f++; }
            }
            side = p.length > 1 && p[1].equals("b") ? BLACK : WHITE;
            if (p.length > 2) for (char ch : p[2].toCharArray()) castle |= ch == 'K' ? WK : ch == 'Q' ? WQ : ch == 'k' ? BK : ch == 'q' ? BQ : 0;
            if (p.length > 3 && !p[3].equals("-")) ep = (p[3].charAt(1) - '1') * 8 + (p[3].charAt(0) - 'a');
            if (p.length > 4) half = Integer.parseInt(p[4]);
            if (p.length > 5) full = Integer.parseInt(p[5]);
        } catch (RuntimeException e) {
            return false;
        }
        key ^= Z_CASTLE[castle];
        if (ep >= 0) key ^= Z_EP[ep & 7];
        if (side == BLACK) key ^= Z_SIDE;
        return true;
    }

    String fen() {
        StringBuilder b = new StringBuilder();
        for (int r = 7; r >= 0; r--) {
            int e = 0;
            for (int f = 0; f < 8; f++) {
                int c = sq[r * 8 + f];
                if (c < 0) e++;
                else {
                    if (e > 0) { b.append(e); e = 0; }
                    b.append(PCH.charAt(c));
                }
            }
            if (e > 0) b.append(e);
            if (r > 0) b.append('/');
        }
        b.append(side == WHITE ? " w " : " b ");
        String c = (castle & WK) != 0 ? "K" : "";
        c += (castle & WQ) != 0 ? "Q" : "";
        c += (castle & BK) != 0 ? "k" : "";
        c += (castle & BQ) != 0 ? "q" : "";
        b.append(c.isEmpty() ? "-" : c).append(' ');
        b.append(ep < 0 ? "-" : sqName(ep)).append(' ').append(half).append(' ').append(full);
        return b.toString();
    }

    static String sqName(int s) { return "" + (char) ('a' + (s & 7)) + (char) ('1' + (s >> 3)); }

    // ------------------------------------------------------------------ attacks
    boolean attacked(int s, int by) {
        if ((PAWN_ATT[by ^ 1][s] & bb[by * 6 + PAWN]) != 0) return true;
        if ((KNIGHT_ATT[s] & bb[by * 6 + KNIGHT]) != 0) return true;
        if ((KING_ATT[s] & bb[by * 6 + KING]) != 0) return true;
        long rq = bb[by * 6 + ROOK] | bb[by * 6 + QUEEN];
        if (rq != 0 && (rookAtt(s, all) & rq) != 0) return true;
        long bq = bb[by * 6 + BISHOP] | bb[by * 6 + QUEEN];
        return bq != 0 && (bishopAtt(s, all) & bq) != 0;
    }

    /** all pieces of color `by` attacking square s */
    long attackers(int s, int by, long occAll) {
        return (PAWN_ATT[by ^ 1][s] & bb[by * 6 + PAWN]) | (KNIGHT_ATT[s] & bb[by * 6 + KNIGHT]) | (KING_ATT[s] & bb[by * 6 + KING])
                | (rookAtt(s, occAll) & (bb[by * 6 + ROOK] | bb[by * 6 + QUEEN])) | (bishopAtt(s, occAll) & (bb[by * 6 + BISHOP] | bb[by * 6 + QUEEN]));
    }

    int kingSq(int c) { long k = bb[c * 6 + KING]; return k == 0 ? -1 : Long.numberOfTrailingZeros(k); }

    boolean inCheck() { int k = kingSq(side); return k >= 0 && attacked(k, side ^ 1); }

    boolean inCheck(int c) { int k = kingSq(c); return k >= 0 && attacked(k, c ^ 1); }

    // ------------------------------------------------------------------ move generation (pseudo-legal)
    static int mv(int from, int to, int promo, int flags) { return from | to << 6 | promo << 12 | flags << 16; }

    static int from(int m) { return m & 63; }

    static int to(int m) { return (m >> 6) & 63; }

    static int promo(int m) { return (m >> 12) & 7; }

    static int flags(int m) { return m >>> 16; }

    /** fills list, returns count; capturesOnly for quiescence (also includes queen promotions) */
    int gen(int[] list, boolean capturesOnly) {
        int n = 0, us = side, them = us ^ 1;
        long own = occ[us], enemy = occ[them];
        long pawns = bb[us * 6 + PAWN];
        int fwd = us == WHITE ? 8 : -8;
        long lastRank = us == WHITE ? 0xFF00000000000000L : 0xFFL;
        while (pawns != 0) {
            int s = Long.numberOfTrailingZeros(pawns);
            pawns &= pawns - 1;
            int t = s + fwd;
            if (t >= 0 && t < 64 && sq[t] < 0) {
                if (((1L << t) & lastRank) != 0) {
                    n = addPromos(list, n, s, t, 0, capturesOnly);
                } else if (!capturesOnly) {
                    list[n++] = mv(s, t, 0, 0);
                    int r = s >> 3;
                    if ((us == WHITE && r == 1) || (us == BLACK && r == 6)) {
                        int t2 = t + fwd;
                        if (sq[t2] < 0) list[n++] = mv(s, t2, 0, F_DOUBLE);
                    }
                }
            }
            long caps = PAWN_ATT[us][s] & enemy;
            while (caps != 0) {
                int c = Long.numberOfTrailingZeros(caps);
                caps &= caps - 1;
                if (((1L << c) & lastRank) != 0) n = addPromos(list, n, s, c, F_CAPTURE, false);
                else list[n++] = mv(s, c, 0, F_CAPTURE);
            }
            if (ep >= 0 && (PAWN_ATT[us][s] & (1L << ep)) != 0) list[n++] = mv(s, ep, 0, F_CAPTURE | F_EP);
        }
        long target = capturesOnly ? enemy : ~own;
        for (int pt = KNIGHT; pt <= KING; pt++) {
            long pcs = bb[us * 6 + pt];
            while (pcs != 0) {
                int s = Long.numberOfTrailingZeros(pcs);
                pcs &= pcs - 1;
                long a;
                switch (pt) {
                    case KNIGHT: a = KNIGHT_ATT[s]; break;
                    case BISHOP: a = bishopAtt(s, all); break;
                    case ROOK: a = rookAtt(s, all); break;
                    case QUEEN: a = rookAtt(s, all) | bishopAtt(s, all); break;
                    default: a = KING_ATT[s];
                }
                a &= target;
                while (a != 0) {
                    int t = Long.numberOfTrailingZeros(a);
                    a &= a - 1;
                    list[n++] = mv(s, t, 0, sq[t] >= 0 ? F_CAPTURE : 0);
                }
            }
        }
        if (!capturesOnly) {
            // castling
            if (us == WHITE) {
                if ((castle & WK) != 0 && sq[5] < 0 && sq[6] < 0 && sq[7] == ROOK && !attacked(4, BLACK) && !attacked(5, BLACK) && !attacked(6, BLACK))
                    list[n++] = mv(4, 6, 0, F_CASTLE);
                if ((castle & WQ) != 0 && sq[3] < 0 && sq[2] < 0 && sq[1] < 0 && sq[0] == ROOK && !attacked(4, BLACK) && !attacked(3, BLACK) && !attacked(2, BLACK))
                    list[n++] = mv(4, 2, 0, F_CASTLE);
            } else {
                if ((castle & BK) != 0 && sq[61] < 0 && sq[62] < 0 && sq[63] == 6 + ROOK && !attacked(60, WHITE) && !attacked(61, WHITE) && !attacked(62, WHITE))
                    list[n++] = mv(60, 62, 0, F_CASTLE);
                if ((castle & BQ) != 0 && sq[59] < 0 && sq[58] < 0 && sq[57] < 0 && sq[56] == 6 + ROOK && !attacked(60, WHITE) && !attacked(59, WHITE) && !attacked(58, WHITE))
                    list[n++] = mv(60, 58, 0, F_CASTLE);
            }
        }
        return n;
    }

    private static int addPromos(int[] list, int n, int s, int t, int fl, boolean queenOnly) {
        list[n++] = mv(s, t, QUEEN, fl);
        if (!queenOnly) {
            list[n++] = mv(s, t, KNIGHT, fl);
            list[n++] = mv(s, t, ROOK, fl);
            list[n++] = mv(s, t, BISHOP, fl);
        }
        return n;
    }

    // ------------------------------------------------------------------ make / unmake
    /** plays a pseudo-legal move; returns false (and undoes it) if it leaves the mover's king in check */
    boolean make(int m) {
        int from = from(m), to = to(m), fl = flags(m), pr = promo(m);
        int us = side, them = us ^ 1;
        int piece = sq[from];
        uMove[ply] = m;
        uCastle[ply] = castle;
        uEp[ply] = ep;
        uHalf[ply] = half;
        uKey[ply] = key;
        int cap = -1;
        if ((fl & F_EP) != 0) {
            int cs = to + (us == WHITE ? -8 : 8);
            cap = sq[cs];
            remove(cs);
        } else if (sq[to] >= 0) {
            cap = sq[to];
            remove(to);
        }
        uCap[ply] = cap;
        remove(from);
        put(pr != 0 ? us * 6 + pr : piece, to);
        if ((fl & F_CASTLE) != 0) {
            if (to == 6) { int r = sq[7]; remove(7); put(r, 5); }
            else if (to == 2) { int r = sq[0]; remove(0); put(r, 3); }
            else if (to == 62) { int r = sq[63]; remove(63); put(r, 61); }
            else if (to == 58) { int r = sq[56]; remove(56); put(r, 59); }
        }
        key ^= Z_CASTLE[castle];
        castle &= CASTLE_MASK[from] & CASTLE_MASK[to];
        key ^= Z_CASTLE[castle];
        if (ep >= 0) key ^= Z_EP[ep & 7];
        ep = (fl & F_DOUBLE) != 0 ? (from + to) / 2 : -1;
        if (ep >= 0) key ^= Z_EP[ep & 7];
        half = (piece % 6 == PAWN || cap >= 0) ? 0 : half + 1;
        if (us == BLACK) full++;
        side = them;
        key ^= Z_SIDE;
        ply++;
        if (inCheck(us)) {
            unmake();
            return false;
        }
        return true;
    }

    void unmake() {
        ply--;
        int m = uMove[ply];
        int from = from(m), to = to(m), fl = flags(m), pr = promo(m);
        side ^= 1;
        int us = side;
        if (us == BLACK) full--;
        int piece = sq[to];
        remove(to);
        put(pr != 0 ? us * 6 + PAWN : piece, from);
        if ((fl & F_CASTLE) != 0) {
            if (to == 6) { int r = sq[5]; remove(5); put(r, 7); }
            else if (to == 2) { int r = sq[3]; remove(3); put(r, 0); }
            else if (to == 62) { int r = sq[61]; remove(61); put(r, 63); }
            else if (to == 58) { int r = sq[59]; remove(59); put(r, 56); }
        }
        int cap = uCap[ply];
        if (cap >= 0) put(cap, (fl & F_EP) != 0 ? to + (us == WHITE ? -8 : 8) : to);
        castle = uCastle[ply];
        ep = uEp[ply];
        half = uHalf[ply];
        key = uKey[ply];
    }

    /** null move for the search */
    void makeNull() {
        uMove[ply] = 0;
        uCastle[ply] = castle;
        uEp[ply] = ep;
        uHalf[ply] = half;
        uKey[ply] = key;
        uCap[ply] = -1;
        if (ep >= 0) key ^= Z_EP[ep & 7];
        ep = -1;
        side ^= 1;
        key ^= Z_SIDE;
        ply++;
    }

    void unmakeNull() {
        ply--;
        side ^= 1;
        ep = uEp[ply];
        key = uKey[ply];
        half = uHalf[ply];
    }

    // ------------------------------------------------------------------ legal moves and game state
    int legal(int[] out) {
        int[] tmp = new int[256];
        int n = gen(tmp, false), k = 0;
        for (int i = 0; i < n; i++) if (make(tmp[i])) { unmake(); out[k++] = tmp[i]; }
        return k;
    }

    java.util.List<Integer> legalList() {
        int[] a = new int[256];
        int n = legal(a);
        java.util.List<Integer> l = new java.util.ArrayList<>(n);
        for (int i = 0; i < n; i++) l.add(a[i]);
        return l;
    }

    boolean hasLegal() {
        int[] tmp = new int[256];
        int n = gen(tmp, false);
        for (int i = 0; i < n; i++) if (make(tmp[i])) { unmake(); return true; }
        return false;
    }

    /** threefold repetition counting the current position */
    int repeats() {
        int c = 1;
        for (int i = ply - 2; i >= 0 && i >= ply - half; i -= 2) if (uKey[i] == key) c++;
        return c;
    }

    boolean insufficient() {
        if ((bb[PAWN] | bb[6 + PAWN] | bb[ROOK] | bb[6 + ROOK] | bb[QUEEN] | bb[6 + QUEEN]) != 0) return false;
        int wMinor = Long.bitCount(bb[KNIGHT] | bb[BISHOP]), bMinor = Long.bitCount(bb[6 + KNIGHT] | bb[6 + BISHOP]);
        if (wMinor + bMinor <= 1) return true;
        // only bishops, all on one colour
        if ((bb[KNIGHT] | bb[6 + KNIGHT]) == 0) {
            long b = bb[BISHOP] | bb[6 + BISHOP];
            long dark = 0xAA55AA55AA55AA55L;
            return (b & dark) == 0 || (b & ~dark) == 0;
        }
        return false;
    }

    static final int ONGOING = 0, MATE = 1, STALEMATE = 2, FIFTY = 3, REPETITION = 4, MATERIAL = 5;

    int state() {
        if (!hasLegal()) return inCheck() ? MATE : STALEMATE;
        if (half >= 100) return FIFTY;
        if (repeats() >= 3) return REPETITION;
        if (insufficient()) return MATERIAL;
        return ONGOING;
    }

    // ------------------------------------------------------------------ notation
    static final String SAN_P = " NBRQK";

    String san(int m) {
        int from = from(m), to = to(m), fl = flags(m), pt = sq[from] % 6;
        StringBuilder b = new StringBuilder();
        if ((fl & F_CASTLE) != 0) b.append((to & 7) == 6 ? "O-O" : "O-O-O");
        else {
            if (pt == PAWN) {
                if ((fl & F_CAPTURE) != 0) b.append((char) ('a' + (from & 7))).append('x');
                b.append(sqName(to));
                if (promo(m) != 0) b.append('=').append(SAN_P.charAt(promo(m)));
            } else {
                b.append(SAN_P.charAt(pt));
                // disambiguation
                int[] l = new int[256];
                int n = legal(l);
                boolean amb = false, sameFile = false, sameRank = false;
                for (int i = 0; i < n; i++) {
                    int o = l[i];
                    if (o != m && to(o) == to && from(o) != from && sq[from(o)] == sq[from]) {
                        amb = true;
                        if ((from(o) & 7) == (from & 7)) sameFile = true;
                        if ((from(o) >> 3) == (from >> 3)) sameRank = true;
                    }
                }
                if (amb) {
                    if (!sameFile) b.append((char) ('a' + (from & 7)));
                    else if (!sameRank) b.append((char) ('1' + (from >> 3)));
                    else b.append(sqName(from));
                }
                if ((fl & F_CAPTURE) != 0) b.append('x');
                b.append(sqName(to));
            }
        }
        if (make(m)) {
            if (inCheck()) b.append(hasLegal() ? '+' : '#');
            unmake();
        }
        return b.toString();
    }

    String uci(int m) {
        String s = sqName(from(m)) + sqName(to(m));
        if (promo(m) != 0) s += "nbrq".charAt(promo(m) - 1);
        return s;
    }

    /** find the legal move matching a UCI string like e2e4 / e7e8q, or 0 */
    int parseUci(String u) {
        if (u == null || u.length() < 4) return 0;
        int f = (u.charAt(1) - '1') * 8 + (u.charAt(0) - 'a'), t = (u.charAt(3) - '1') * 8 + (u.charAt(2) - 'a');
        int pr = u.length() > 4 ? "nbrq".indexOf(u.charAt(4)) + 1 : 0;
        int[] l = new int[256];
        int n = legal(l);
        for (int i = 0; i < n; i++) if (from(l[i]) == f && to(l[i]) == t && promo(l[i]) == pr) return l[i];
        return 0;
    }

    // ------------------------------------------------------------------ perft (move generator check)
    long perft(int d) {
        if (d == 0) return 1;
        int[] l = new int[256];
        int n = gen(l, false);
        long c = 0;
        for (int i = 0; i < n; i++) {
            if (!make(l[i])) continue;
            c += perft(d - 1);
            unmake();
        }
        return c;
    }
}
