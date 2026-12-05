package com.rechess.game;

import java.util.Random;

/**
 * The Re:Chess bot: iterative-deepening PVS alpha-beta with a transposition table, quiescence search,
 * null-move pruning, late-move reductions, killer/history ordering and a tapered evaluation
 * (PeSTO piece-square tables + mobility, king safety, pawn structure). Strength levels from Bot.
 */
final class Engine {
    static final int INF = 30000, MATE = 29000;
    final Board b;
    final Random rnd;
    Bot.Style style = Bot.Style.BALANCED;
    volatile boolean stop;
    long deadline, nodes;
    int maxDepth = 64;
    /** centipawns of random noise added to evaluation (weaker bots) */
    int noise;

    // transposition table
    static final int TT_BITS = 20, TT_SIZE = 1 << TT_BITS, TT_MASK = TT_SIZE - 1;
    final long[] ttKey = new long[TT_SIZE];
    final int[] ttMove = new int[TT_SIZE];
    final short[] ttScore = new short[TT_SIZE];
    final byte[] ttDepth = new byte[TT_SIZE], ttFlag = new byte[TT_SIZE];
    static final int EXACT = 0, LOWER = 1, UPPER = 2;

    final int[][] killers = new int[128][2];
    final int[][] history = new int[12][64];
    final int[][] moveBuf = new int[128][256];
    final int[][] scoreBuf = new int[128][256];

    int bestRoot, lastDepth, lastScore;

    Engine(Board b, long seed) {
        this.b = b;
        this.rnd = new Random(seed);
    }

    // ================================================================== evaluation
    static final int[] MG_VAL = {82, 337, 365, 477, 1025, 0}, EG_VAL = {94, 281, 297, 512, 936, 0};
    static final int[] PHASE = {0, 1, 1, 2, 4, 0};
    // PeSTO tables from white's point of view, a8..h8 first row (index ^ 56 for white squares a1=0)
    static final int[][] MG_PST = {
            {0, 0, 0, 0, 0, 0, 0, 0, 98, 134, 61, 95, 68, 126, 34, -11, -6, 7, 26, 31, 65, 56, 25, -20, -14, 13, 6, 21, 23, 12, 17, -23, -27, -2, -5, 12, 17, 6, 10, -25, -26, -4, -4, -10, 3, 3, 33, -12, -35, -1, -20, -23, -15, 24, 38, -22, 0, 0, 0, 0, 0, 0, 0, 0},
            {-167, -89, -34, -49, 61, -97, -15, -107, -73, -41, 72, 36, 23, 62, 7, -17, -47, 60, 37, 65, 84, 129, 73, 44, -9, 17, 19, 53, 37, 69, 18, 22, -13, 4, 16, 13, 28, 19, 21, -8, -23, -9, 12, 10, 19, 17, 25, -16, -29, -53, -12, -3, -1, 18, -14, -19, -105, -21, -58, -33, -17, -28, -19, -23},
            {-29, 4, -82, -37, -25, -42, 7, -8, -26, 16, -18, -13, 30, 59, 18, -47, -16, 37, 43, 40, 35, 50, 37, -2, -4, 5, 19, 50, 37, 37, 7, -2, -6, 13, 13, 26, 34, 12, 10, 4, 0, 15, 15, 15, 14, 27, 18, 10, 4, 15, 16, 0, 7, 21, 33, 1, -33, -3, -14, -21, -13, -12, -39, -21},
            {32, 42, 32, 51, 63, 9, 31, 43, 27, 32, 58, 62, 80, 67, 26, 44, -5, 19, 26, 36, 17, 45, 61, 16, -24, -11, 7, 26, 24, 35, -8, -20, -36, -26, -12, -1, 9, -7, 6, -23, -45, -25, -16, -17, 3, 0, -5, -33, -44, -16, -20, -9, -1, 11, -6, -71, -19, -13, 1, 17, 16, 7, -37, -26},
            {-28, 0, 29, 12, 59, 44, 43, 45, -24, -39, -5, 1, -16, 57, 28, 54, -13, -17, 7, 8, 29, 56, 47, 57, -27, -27, -16, -16, -1, 17, -2, 1, -9, -26, -9, -10, -2, -4, 3, -3, -14, 2, -11, -2, -5, 2, 14, 5, -35, -8, 11, 2, 8, 15, -3, 1, -1, -18, -9, 10, -15, -25, -31, -50},
            {-65, 23, 16, -15, -56, -34, 2, 13, 29, -1, -20, -7, -8, -4, -38, -29, -9, 24, 2, -16, -20, 6, 22, -22, -17, -20, -12, -27, -30, -25, -14, -36, -49, -1, -27, -39, -46, -44, -33, -51, -14, -14, -22, -46, -44, -30, -15, -27, 1, 7, -8, -64, -43, -16, 9, 8, -15, 36, 12, -54, 8, -28, 24, 14}};
    static final int[][] EG_PST = {
            {0, 0, 0, 0, 0, 0, 0, 0, 178, 173, 158, 134, 147, 132, 165, 187, 94, 100, 85, 67, 56, 53, 82, 84, 32, 24, 13, 5, -2, 4, 17, 17, 13, 9, -3, -7, -7, -8, 3, -1, 4, 7, -6, 1, 0, -5, -1, -8, 13, 8, 8, 10, 13, 0, 2, -7, 0, 0, 0, 0, 0, 0, 0, 0},
            {-58, -38, -13, -28, -31, -27, -63, -99, -25, -8, -25, -2, -9, -25, -24, -52, -24, -20, 10, 9, -1, -9, -19, -41, -17, 3, 22, 22, 22, 11, 8, -18, -18, -6, 16, 25, 16, 17, 4, -18, -23, -3, -1, 15, 10, -3, -20, -22, -42, -20, -10, -5, -2, -20, -23, -44, -29, -51, -23, -15, -22, -18, -50, -64},
            {-14, -21, -11, -8, -7, -9, -17, -24, -8, -4, 7, -12, -3, -13, -4, -14, 2, -8, 0, -1, -2, 6, 0, 4, -3, 9, 12, 9, 14, 10, 3, 2, -6, 3, 13, 19, 7, 10, -3, -9, -12, -3, 8, 10, 13, 3, -7, -15, -14, -18, -7, -1, 4, -9, -15, -27, -23, -9, -23, -5, -9, -16, -5, -17},
            {13, 10, 18, 15, 12, 12, 8, 5, 11, 13, 13, 11, -3, 3, 8, 3, 7, 7, 7, 5, 4, -3, -5, -3, 4, 3, 13, 1, 2, 1, -1, 2, 3, 5, 8, 4, -5, -6, -8, -11, -4, 0, -5, -1, -7, -12, -8, -16, -6, -6, 0, 2, -9, -9, -11, -3, -9, 2, 3, -1, -5, -13, 4, -20},
            {-9, 22, 22, 27, 27, 19, 10, 20, -17, 20, 32, 41, 58, 25, 30, 0, -20, 6, 9, 49, 47, 35, 19, 9, 3, 22, 24, 45, 57, 40, 57, 36, -18, 28, 19, 47, 31, 34, 39, 23, -16, -27, 15, 6, 9, 17, 10, 5, -22, -23, -30, -16, -16, -23, -36, -32, -33, -28, -22, -43, -5, -32, -20, -41},
            {-74, -35, -18, -18, -11, 15, 4, -17, -12, 17, 14, 17, 17, 38, 23, 11, 10, 17, 23, 15, 20, 45, 44, 13, -8, 22, 24, 27, 26, 33, 26, 3, -18, -4, 21, 24, 27, 23, 9, -11, -19, -3, 11, 21, 23, 16, 7, -9, -27, -11, 4, 13, 14, 4, -5, -17, -53, -34, -21, -11, -28, -14, -24, -43}};
    static final int[][] MG = new int[12][64], EG = new int[12][64];
    static final long[] FILE = new long[8];
    static final long[][] PASSED = new long[2][64];

    static {
        for (int pt = 0; pt < 6; pt++)
            for (int s = 0; s < 64; s++) {
                MG[pt][s] = MG_VAL[pt] + MG_PST[pt][s ^ 56];
                EG[pt][s] = EG_VAL[pt] + EG_PST[pt][s ^ 56];
                MG[6 + pt][s] = MG_VAL[pt] + MG_PST[pt][s];
                EG[6 + pt][s] = EG_VAL[pt] + EG_PST[pt][s];
            }
        for (int f = 0; f < 8; f++) FILE[f] = 0x0101010101010101L << f;
        for (int s = 0; s < 64; s++) {
            int f = s & 7, r = s >> 3;
            long span = FILE[f] | (f > 0 ? FILE[f - 1] : 0) | (f < 7 ? FILE[f + 1] : 0);
            long upW = r >= 7 ? 0 : -1L << ((r + 1) * 8), downB = r <= 0 ? 0 : (1L << (r * 8)) - 1;
            PASSED[0][s] = span & upW;
            PASSED[1][s] = span & downB;
        }
    }

    int evaluate() {
        int mg = 0, eg = 0, phase = 0;
        long occAll = b.all;
        for (int c = 0; c < 2; c++) {
            int sign = c == 0 ? 1 : -1;
            int mgc = 0, egc = 0, mob = 0;
            for (int pt = 0; pt < 6; pt++) {
                long p = b.bb[c * 6 + pt];
                while (p != 0) {
                    int s = Long.numberOfTrailingZeros(p);
                    p &= p - 1;
                    mgc += MG[c * 6 + pt][s];
                    egc += EG[c * 6 + pt][s];
                    phase += PHASE[pt];
                    switch (pt) {
                        case Board.KNIGHT: mob += Long.bitCount(Board.KNIGHT_ATT[s] & ~b.occ[c]) * 4; break;
                        case Board.BISHOP: mob += Long.bitCount(Board.bishopAtt(s, occAll) & ~b.occ[c]) * 5; break;
                        case Board.ROOK: mob += Long.bitCount(Board.rookAtt(s, occAll) & ~b.occ[c]) * 3; break;
                        case Board.QUEEN: mob += Long.bitCount((Board.rookAtt(s, occAll) | Board.bishopAtt(s, occAll)) & ~b.occ[c]) * 2; break;
                        default:
                    }
                }
            }
            // pawn structure
            long pawns = b.bb[c * 6], enemyPawns = b.bb[(c ^ 1) * 6];
            int ps = 0, pe = 0;
            for (int f = 0; f < 8; f++) {
                int n = Long.bitCount(pawns & FILE[f]);
                if (n > 1) { ps -= 12 * (n - 1); pe -= 20 * (n - 1); }
                if (n > 0) {
                    long adj = (f > 0 ? FILE[f - 1] : 0) | (f < 7 ? FILE[f + 1] : 0);
                    if ((pawns & adj) == 0) { ps -= 10 * n; pe -= 14 * n; }
                }
            }
            long pp = pawns;
            while (pp != 0) {
                int s = Long.numberOfTrailingZeros(pp);
                pp &= pp - 1;
                if ((PASSED[c][s] & enemyPawns) == 0) {
                    int rel = c == 0 ? s >> 3 : 7 - (s >> 3);
                    ps += rel * 5;
                    pe += rel * rel * 4;
                }
            }
            // bishop pair
            if (Long.bitCount(b.bb[c * 6 + Board.BISHOP]) >= 2) { mgc += 30; egc += 45; }
            // king safety: enemy pieces attacking the king zone, and the pawn shield
            int ks = 0, k = b.kingSq(c);
            if (k >= 0) {
                long zone = Board.KING_ATT[k] | (1L << k);
                int att = 0;
                for (int pt = Board.KNIGHT; pt <= Board.QUEEN; pt++) {
                    long ep = b.bb[(c ^ 1) * 6 + pt];
                    while (ep != 0) {
                        int s = Long.numberOfTrailingZeros(ep);
                        ep &= ep - 1;
                        long a = pt == Board.KNIGHT ? Board.KNIGHT_ATT[s] : pt == Board.BISHOP ? Board.bishopAtt(s, occAll)
                                : pt == Board.ROOK ? Board.rookAtt(s, occAll) : Board.rookAtt(s, occAll) | Board.bishopAtt(s, occAll);
                        int hits = Long.bitCount(a & zone);
                        if (hits > 0) att += hits * (pt == Board.QUEEN ? 4 : pt == Board.ROOK ? 3 : 2);
                    }
                }
                ks -= att * att / 2;
                long shield = Board.KING_ATT[k] & pawns;
                ks += Long.bitCount(shield) * 10;
            }
            mgc += (int) (mob * style.mobility) + (int) (ks * style.kingSafety) + (int) (ps * style.pawns);
            egc += mob + (int) (pe * style.pawns);
            mg += sign * mgc;
            eg += sign * egc;
        }
        // attacking styles like to keep pieces on and press the enemy king
        if (phase > 24) phase = 24;
        int score = (mg * phase + eg * (24 - phase)) / 24;
        // drive the lone king to the corner in won endgames
        if (phase <= 6) score += mopUp(score);
        score += 10 * (b.side == 0 ? 1 : -1); // tempo
        if (noise > 0) score += (int) ((rnd.nextGaussian()) * noise);
        return b.side == 0 ? score : -score;
    }

    int mopUp(int score) {
        if (Math.abs(score) < 300) return 0;
        int strong = score > 0 ? 0 : 1;
        int wk = b.kingSq(strong), lk = b.kingSq(strong ^ 1);
        if (wk < 0 || lk < 0) return 0;
        int cd = Math.max(3 - (lk & 7), (lk & 7) - 4) + Math.max(3 - (lk >> 3), (lk >> 3) - 4);
        int kd = Math.abs((wk & 7) - (lk & 7)) + Math.abs((wk >> 3) - (lk >> 3));
        int bonus = cd * 10 + (14 - kd) * 4;
        return strong == 0 ? bonus : -bonus;
    }

    // ================================================================== search
    static final int[] SEE_VAL = {100, 320, 330, 500, 900, 20000};

    void score(int[] moves, int[] sc, int n, int ttm, int ply) {
        for (int i = 0; i < n; i++) {
            int m = moves[i];
            if (m == ttm) sc[i] = 1 << 30;
            else if ((Board.flags(m) & Board.F_CAPTURE) != 0) {
                int victim = (Board.flags(m) & Board.F_EP) != 0 ? 0 : b.sq[Board.to(m)] % 6;
                int attacker = b.sq[Board.from(m)] % 6;
                sc[i] = (1 << 28) + SEE_VAL[victim] * 10 - SEE_VAL[attacker] / 10;
            } else if (Board.promo(m) == Board.QUEEN) sc[i] = (1 << 28) + 8000;
            else if (m == killers[ply][0]) sc[i] = (1 << 27) + 2;
            else if (m == killers[ply][1]) sc[i] = (1 << 27) + 1;
            else sc[i] = history[b.sq[Board.from(m)]][Board.to(m)];
        }
    }

    static void pick(int[] moves, int[] sc, int i, int n) {
        int best = i;
        for (int j = i + 1; j < n; j++) if (sc[j] > sc[best]) best = j;
        if (best != i) {
            int t = moves[i]; moves[i] = moves[best]; moves[best] = t;
            t = sc[i]; sc[i] = sc[best]; sc[best] = t;
        }
    }

    boolean timeUp() {
        if ((nodes & 2047) == 0 && System.currentTimeMillis() > deadline) stop = true;
        return stop;
    }

    int quiesce(int alpha, int beta, int ply) {
        nodes++;
        if (timeUp()) return 0;
        int stand = evaluate();
        if (stand >= beta) return stand;
        if (stand > alpha) alpha = stand;
        if (ply >= 120) return stand;
        int[] moves = moveBuf[Math.min(ply, 127)], sc = scoreBuf[Math.min(ply, 127)];
        int n = b.gen(moves, true);
        score(moves, sc, n, 0, Math.min(ply, 127));
        for (int i = 0; i < n; i++) {
            pick(moves, sc, i, n);
            int m = moves[i];
            // delta pruning
            if ((Board.flags(m) & Board.F_CAPTURE) != 0 && Board.promo(m) == 0) {
                int victim = (Board.flags(m) & Board.F_EP) != 0 ? 0 : b.sq[Board.to(m)] % 6;
                if (stand + SEE_VAL[victim] + 200 < alpha) continue;
            }
            if (!b.make(m)) continue;
            int s = -quiesce(-beta, -alpha, ply + 1);
            b.unmake();
            if (stop) return 0;
            if (s >= beta) return s;
            if (s > alpha) alpha = s;
        }
        return alpha;
    }

    int search(int depth, int alpha, int beta, int ply, boolean allowNull) {
        if (ply > 0 && (b.half >= 100 || b.repeats() >= 2 || b.insufficient())) return 0;
        boolean check = b.inCheck();
        if (check) depth++;
        if (depth <= 0) return quiesce(alpha, beta, ply);
        nodes++;
        if (timeUp()) return 0;
        if (ply >= 120) return evaluate();
        // mate distance pruning
        alpha = Math.max(alpha, -MATE + ply);
        beta = Math.min(beta, MATE - ply);
        if (alpha >= beta) return alpha;

        int idx = (int) (b.key & TT_MASK), ttm = 0;
        boolean pv = beta - alpha > 1;
        if (ttKey[idx] == b.key) {
            ttm = ttMove[idx];
            if (ttDepth[idx] >= depth && !pv && ply > 0) {
                int s = ttScore[idx];
                if (s > MATE - 200) s -= ply; else if (s < -MATE + 200) s += ply;
                int f = ttFlag[idx];
                if (f == EXACT || (f == LOWER && s >= beta) || (f == UPPER && s <= alpha)) return s;
            }
        }
        int staticEval = check ? -INF : evaluate();
        // reverse futility
        if (!pv && !check && depth <= 3 && staticEval - 120 * depth >= beta && Math.abs(beta) < MATE - 200) return staticEval;
        // null move
        if (allowNull && !pv && !check && depth >= 3 && staticEval >= beta && hasPieces(b.side)) {
            int r = depth > 6 ? 3 : 2;
            b.makeNull();
            int s = -search(depth - 1 - r, -beta, -beta + 1, ply + 1, false);
            b.unmakeNull();
            if (stop) return 0;
            if (s >= beta) return s >= MATE - 200 ? beta : s;
        }
        int p = Math.min(ply, 127);
        int[] moves = moveBuf[p], sc = scoreBuf[p];
        int n = b.gen(moves, false);
        score(moves, sc, n, ttm, p);
        int best = -INF, bestMove = 0, legalN = 0, origAlpha = alpha;
        for (int i = 0; i < n; i++) {
            pick(moves, sc, i, n);
            int m = moves[i];
            boolean quiet = (Board.flags(m) & Board.F_CAPTURE) == 0 && Board.promo(m) == 0;
            // futility pruning of quiet moves near the leaves
            if (!pv && !check && quiet && legalN > 0 && depth <= 2 && staticEval + 150 * depth < alpha) continue;
            if (!b.make(m)) continue;
            legalN++;
            int s;
            if (legalN == 1) s = -search(depth - 1, -beta, -alpha, ply + 1, true);
            else {
                int red = 0;
                if (depth >= 3 && quiet && !check && legalN > 3 && !b.inCheck()) {
                    red = 1 + (legalN > 8 ? 1 : 0) + (depth > 7 ? 1 : 0);
                    if (pv) red--;
                }
                s = -search(depth - 1 - red, -alpha - 1, -alpha, ply + 1, true);
                if (s > alpha && red > 0) s = -search(depth - 1, -alpha - 1, -alpha, ply + 1, true);
                if (s > alpha && s < beta) s = -search(depth - 1, -beta, -alpha, ply + 1, true);
            }
            b.unmake();
            if (stop) return 0;
            if (s > best) {
                best = s;
                bestMove = m;
                if (ply == 0) bestRoot = m;
            }
            if (s > alpha) alpha = s;
            if (alpha >= beta) {
                if (quiet) {
                    if (killers[p][0] != m) { killers[p][1] = killers[p][0]; killers[p][0] = m; }
                    int pc = b.sq[Board.from(m)];
                    if (pc >= 0) history[pc][Board.to(m)] += depth * depth;
                }
                break;
            }
        }
        if (legalN == 0) return check ? -MATE + ply : 0;
        int f = best >= beta ? LOWER : best > origAlpha ? EXACT : UPPER;
        int store = best;
        if (store > MATE - 200) store += ply; else if (store < -MATE + 200) store -= ply;
        ttKey[idx] = b.key;
        ttMove[idx] = bestMove;
        ttScore[idx] = (short) Math.max(-32000, Math.min(32000, store));
        ttDepth[idx] = (byte) Math.min(127, depth);
        ttFlag[idx] = (byte) f;
        return best;
    }

    boolean hasPieces(int c) {
        return (b.bb[c * 6 + Board.KNIGHT] | b.bb[c * 6 + Board.BISHOP] | b.bb[c * 6 + Board.ROOK] | b.bb[c * 6 + Board.QUEEN]) != 0;
    }

    /** best move within the time / depth limits */
    int think(long millis, int depthLimit) {
        stop = false;
        nodes = 0;
        long start = System.currentTimeMillis();
        deadline = start + Math.max(20, millis);
        for (int[] k : killers) { k[0] = 0; k[1] = 0; }
        for (int[] h : history) java.util.Arrays.fill(h, 0);
        int[] legal = new int[256];
        int n = b.legal(legal);
        if (n == 0) return 0;
        if (n == 1) return legal[0];
        int best = legal[0];
        for (int d = 1; d <= Math.min(depthLimit, maxDepth); d++) {
            bestRoot = 0;
            int s = search(d, -INF, INF, 0, false);
            if (stop && d > 1) break;
            if (bestRoot != 0) {
                best = bestRoot;
                lastScore = s;
                lastDepth = d;
            }
            if (Math.abs(s) > MATE - 100) break;
            // the next depth takes several times longer: don't start it past ~45% of the budget
            if (System.currentTimeMillis() - start > millis * 0.45) break;
        }
        return best;
    }

    /** every legal move with a shallow search score (for weaker bots that sometimes choose second-best) */
    int[][] rootScores(int depth, long millis) {
        stop = false;
        nodes = 0;
        deadline = System.currentTimeMillis() + Math.max(30, millis);
        int[] legal = new int[256];
        int n = b.legal(legal);
        int[][] out = new int[n][2];
        for (int i = 0; i < n; i++) {
            b.make(legal[i]);
            int s = depth <= 1 ? -quiesce(-INF, INF, 1) : -search(depth - 1, -INF, INF, 1, true);
            b.unmake();
            out[i][0] = legal[i];
            out[i][1] = s;
            if (stop) { for (int j = i + 1; j < n; j++) { out[j][0] = legal[j]; out[j][1] = -INF; } break; }
        }
        return out;
    }
}
