package com.rechess.game;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;

import java.util.HashMap;

/** Staunton-style chess pieces drawn with vector paths (no image files), cached as bitmaps per size. */
final class PieceArt {
    private PieceArt() {}

    /** piece sets: 0 Classic, 1 Royal (gold / obsidian), 2 Neon */
    static final String[] SET_NAME = {"Classic", "Royal", "Neon"};
    static final int SETS = 3;
    private static final HashMap<Long, Bitmap> cache = new HashMap<>();

    static Bitmap get(int code, int size, int set) {
        long k = ((long) set << 40) | ((long) size << 8) | code;
        Bitmap b = cache.get(k);
        if (b == null) {
            if (cache.size() > 200) cache.clear();
            b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            draw(new Canvas(b), code, size, set);
            cache.put(k, b);
        }
        return b;
    }

    static void clear() { cache.clear(); }

    /** draws piece `code` (color * 6 + type) into a size x size square */
    static void draw(Canvas c, int code, float size, int set) {
        int color = code / 6, type = code % 6;
        float k = size / 100f;
        c.save();
        c.scale(k, k);
        Path p = path(type);
        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setStrokeCap(Paint.Cap.ROUND);
        int[] col;
        int outline, detail;
        if (set == 1) {
            col = color == 0 ? new int[]{0xFFFFF4C8, 0xFFF0C24A, 0xFFB07A10} : new int[]{0xFF6A5A8A, 0xFF2A2238, 0xFF0C0814};
            outline = color == 0 ? 0xFF5A3A00 : 0xFFE8C060;
            detail = color == 0 ? 0xFF7A5208 : 0xFFE8C060;
        } else if (set == 2) {
            col = color == 0 ? new int[]{0xFFE8FFFF, 0xFF7AF0FF, 0xFF1A8AB0} : new int[]{0xFFFF9AE0, 0xFFC02A9A, 0xFF3A0A30};
            outline = color == 0 ? 0xFF00303A : 0xFF1A0016;
            detail = color == 0 ? 0xFF00303A : 0xFFFFD0F0;
        } else {
            col = color == 0 ? new int[]{0xFFFFFFFF, 0xFFF1ECE0, 0xFFC9C0AE} : new int[]{0xFF5C6272, 0xFF2C303C, 0xFF12151C};
            outline = color == 0 ? 0xFF2A2620 : 0xFF050608;
            detail = color == 0 ? 0xFF2A2620 : 0xFFB8BECC;
        }
        // soft shadow
        Paint sh = new Paint(Paint.ANTI_ALIAS_FLAG);
        sh.setColor(0x40000000);
        c.drawOval(new RectF(20, 86, 80, 96), sh);
        fill.setShader(new LinearGradient(20, 10, 80, 92, col, new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        c.drawPath(p, fill);
        fill.setShader(null);
        // a highlight down the left side
        Paint hl = new Paint(Paint.ANTI_ALIAS_FLAG);
        hl.setShader(new LinearGradient(25, 0, 55, 0, color == 0 ? 0x66FFFFFF : 0x40FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        c.save();
        c.clipPath(p);
        c.drawRect(0, 0, 50, 100, hl);
        c.restore();
        line.setColor(outline);
        line.setStrokeWidth(3.2f);
        c.drawPath(p, line);
        // details
        line.setStrokeWidth(2.2f);
        line.setColor(detail);
        switch (type) {
            case Board.PAWN:
                c.drawLine(36, 60, 64, 60, line);
                break;
            case Board.KNIGHT: {
                Paint eye = new Paint(Paint.ANTI_ALIAS_FLAG);
                eye.setColor(detail);
                c.drawCircle(46, 33, 3.2f, eye);
                Path mane = new Path();
                mane.moveTo(58, 20);
                mane.quadTo(70, 35, 66, 58);
                c.drawPath(mane, line);
                c.drawLine(28, 47, 33, 45, line);
                break;
            }
            case Board.BISHOP:
                c.drawLine(44, 30, 55, 41, line);
                c.drawLine(34, 66, 66, 66, line);
                break;
            case Board.ROOK:
                c.drawLine(32, 36, 68, 36, line);
                c.drawLine(30, 72, 70, 72, line);
                break;
            case Board.QUEEN:
                c.drawLine(31, 47, 69, 47, line);
                c.drawLine(28, 74, 72, 74, line);
                break;
            case Board.KING:
                c.drawLine(31, 48, 69, 48, line);
                c.drawLine(28, 74, 72, 74, line);
                break;
            default:
        }
        // queen crown balls
        if (type == Board.QUEEN) {
            Paint ball = new Paint(Paint.ANTI_ALIAS_FLAG);
            float[][] bs = {{22, 24}, {35, 15}, {50, 11}, {65, 15}, {78, 24}};
            for (float[] q : bs) {
                ball.setShader(new LinearGradient(q[0] - 4, q[1] - 4, q[0] + 4, q[1] + 4, col[0], col[2], Shader.TileMode.CLAMP));
                c.drawCircle(q[0], q[1], 5f, ball);
                line.setColor(outline);
                line.setStrokeWidth(2.4f);
                c.drawCircle(q[0], q[1], 5f, line);
            }
        }
        c.restore();
    }

    static Path path(int type) {
        Path p = new Path();
        switch (type) {
            case Board.PAWN:
                p.moveTo(27, 90);
                p.lineTo(73, 90);
                p.quadTo(74, 80, 66, 77);
                p.quadTo(58, 70, 58, 60);
                p.lineTo(62, 60);
                p.quadTo(64, 55, 58, 53);
                p.quadTo(63, 47, 63, 40);
                p.cubicTo(63, 30, 56, 24, 50, 24);
                p.cubicTo(44, 24, 37, 30, 37, 40);
                p.quadTo(37, 47, 42, 53);
                p.quadTo(36, 55, 38, 60);
                p.lineTo(42, 60);
                p.quadTo(42, 70, 34, 77);
                p.quadTo(26, 80, 27, 90);
                p.close();
                break;
            case Board.ROOK:
                p.moveTo(24, 90);
                p.lineTo(76, 90);
                p.lineTo(76, 82);
                p.lineTo(70, 78);
                p.lineTo(66, 42);
                p.lineTo(72, 36);
                p.lineTo(72, 18);
                p.lineTo(62, 18);
                p.lineTo(62, 25);
                p.lineTo(55, 25);
                p.lineTo(55, 18);
                p.lineTo(45, 18);
                p.lineTo(45, 25);
                p.lineTo(38, 25);
                p.lineTo(38, 18);
                p.lineTo(28, 18);
                p.lineTo(28, 36);
                p.lineTo(34, 42);
                p.lineTo(30, 78);
                p.lineTo(24, 82);
                p.close();
                break;
            case Board.KNIGHT:
                p.moveTo(28, 90);
                p.lineTo(76, 90);
                p.quadTo(78, 80, 72, 76);
                p.cubicTo(74, 58, 74, 32, 60, 20);
                p.quadTo(56, 12, 50, 12);
                p.lineTo(48, 18);
                p.quadTo(40, 18, 36, 26);
                p.cubicTo(30, 34, 22, 42, 20, 48);
                p.quadTo(19, 55, 26, 56);
                p.quadTo(32, 54, 36, 50);
                p.quadTo(42, 50, 46, 46);
                p.cubicTo(48, 54, 38, 62, 34, 70);
                p.quadTo(30, 76, 30, 78);
                p.quadTo(26, 82, 28, 90);
                p.close();
                break;
            case Board.BISHOP:
                p.moveTo(25, 90);
                p.lineTo(75, 90);
                p.quadTo(76, 82, 68, 79);
                p.quadTo(60, 76, 60, 68);
                p.lineTo(64, 66);
                p.quadTo(66, 62, 60, 60);
                p.cubicTo(70, 52, 70, 38, 58, 26);
                p.quadTo(54, 22, 54, 20);
                p.cubicTo(58, 18, 57, 10, 50, 10);
                p.cubicTo(43, 10, 42, 18, 46, 20);
                p.quadTo(46, 22, 42, 26);
                p.cubicTo(30, 38, 30, 52, 40, 60);
                p.quadTo(34, 62, 36, 66);
                p.lineTo(40, 68);
                p.quadTo(40, 76, 32, 79);
                p.quadTo(24, 82, 25, 90);
                p.close();
                break;
            case Board.QUEEN:
                p.moveTo(22, 90);
                p.lineTo(78, 90);
                p.quadTo(79, 81, 71, 77);
                p.lineTo(68, 54);
                p.lineTo(78, 26);
                p.lineTo(65, 42);
                p.lineTo(65, 18);
                p.lineTo(56, 40);
                p.lineTo(50, 14);
                p.lineTo(44, 40);
                p.lineTo(35, 18);
                p.lineTo(35, 42);
                p.lineTo(22, 26);
                p.lineTo(32, 54);
                p.lineTo(29, 77);
                p.quadTo(21, 81, 22, 90);
                p.close();
                break;
            default: // king
                p.moveTo(22, 90);
                p.lineTo(78, 90);
                p.quadTo(79, 81, 71, 77);
                p.lineTo(68, 55);
                p.cubicTo(80, 46, 78, 30, 64, 30);
                p.quadTo(57, 30, 53, 36);
                p.lineTo(53, 24);
                p.lineTo(60, 24);
                p.lineTo(60, 18);
                p.lineTo(53, 18);
                p.lineTo(53, 10);
                p.lineTo(47, 10);
                p.lineTo(47, 18);
                p.lineTo(40, 18);
                p.lineTo(40, 24);
                p.lineTo(47, 24);
                p.lineTo(47, 36);
                p.quadTo(43, 30, 36, 30);
                p.cubicTo(22, 30, 20, 46, 32, 55);
                p.lineTo(29, 77);
                p.quadTo(21, 81, 22, 90);
                p.close();
        }
        return p;
    }
}
