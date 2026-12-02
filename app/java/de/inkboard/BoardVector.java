package de.inkboard;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Region;

/** A Bézier path in local coordinates normalized to the element's width and height. */
final class BoardVector {
    // Fill rule, cap, join, miter limit, dash offset, and dash count precede the dash
    // intervals and the command stream. The intervals are in board units.
    private static final int HEADER_LENGTH = 6;
    private static final int MOVE = 0, LINE = 1, QUAD = 2, CUBIC = 3, CLOSE = 4;
    private static final int[] COORDINATES = {2, 2, 4, 6, 0};

    private final Path path = new Path();
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float width;
    private final float height;
    private volatile float[] outline;
    private volatile Region interior;

    BoardVector(float[] data, float width, float height, float strokeWidth) {
        this.width = width;
        this.height = height;
        path.setFillType(data[0] == 1 ? Path.FillType.EVEN_ODD : Path.FillType.WINDING);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(strokeWidth);
        strokePaint.setStrokeCap(Paint.Cap.values()[(int) data[1]]);
        strokePaint.setStrokeJoin(Paint.Join.values()[(int) data[2]]);
        strokePaint.setStrokeMiter(data[3]);
        int dashCount = (int) data[5];
        if (dashCount > 0) {
            float[] intervals = new float[dashCount];
            System.arraycopy(data, HEADER_LENGTH, intervals, 0, dashCount);
            strokePaint.setPathEffect(new DashPathEffect(intervals, data[4]));
        }
        for (int i = HEADER_LENGTH + dashCount; i < data.length;) {
            int command = (int) data[i++];
            switch (command) {
                case MOVE: path.moveTo(data[i] * width, data[i + 1] * height); break;
                case LINE: path.lineTo(data[i] * width, data[i + 1] * height); break;
                case QUAD: path.quadTo(data[i] * width, data[i + 1] * height,
                        data[i + 2] * width, data[i + 3] * height); break;
                case CUBIC: path.cubicTo(data[i] * width, data[i + 1] * height,
                        data[i + 2] * width, data[i + 3] * height,
                        data[i + 4] * width, data[i + 5] * height); break;
                case CLOSE: path.close(); break;
                default: throw new IllegalArgumentException("Invalid path command");
            }
            i += COORDINATES[command];
        }
    }

    static boolean valid(float[] data) {
        if (data.length < HEADER_LENGTH + 4 || data[0] != 0 && data[0] != 1
                || !integer(data[1], 0, 2) || !integer(data[2], 0, 2)
                || !Float.isFinite(data[3]) || data[3] < 0 || !Float.isFinite(data[4])
                || !integer(data[5], 0, 128)) return false;
        int dashCount = (int) data[5];
        int start = HEADER_LENGTH + dashCount;
        if (start + 3 >= data.length || dashCount % 2 != 0 || data[start] != MOVE) return false;
        for (int i = HEADER_LENGTH; i < start; i++) {
            if (!(data[i] > 0) || !Float.isFinite(data[i])) return false;
        }
        boolean segment = false;
        for (int i = start; i < data.length;) {
            if (!integer(data[i], MOVE, CLOSE)) return false;
            int command = (int) data[i++];
            int end = i + COORDINATES[command];
            if (end > data.length) return false;
            for (; i < end; i++) if (!(data[i] >= 0 && data[i] <= 1)) return false;
            segment |= command != MOVE;
        }
        return segment;
    }

    static void scaleDashes(float[] data, float scale) {
        data[4] *= scale;
        int end = HEADER_LENGTH + (int) data[5];
        for (int i = HEADER_LENGTH; i < end; i++) data[i] *= scale;
    }

    private static boolean integer(float number, int min, int max) {
        return number == (int) number && number >= min && number <= max;
    }

    synchronized void draw(Canvas canvas, Paint fillPaint, int fill, int stroke) {
        if (Color.alpha(fill) != 0) {
            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(fill);
            canvas.drawPath(path, fillPaint);
        }
        if (Color.alpha(stroke) != 0 && strokePaint.getStrokeWidth() > 0) {
            strokePaint.setColor(stroke);
            canvas.drawPath(path, strokePaint);
        }
    }

    boolean contains(float x, float y) {
        Region region = interior;
        if (region == null) {
            region = new Region();
            region.setPath(path, new Region(0, 0, (int) Math.ceil(width) + 1, (int) Math.ceil(height) + 1));
            interior = region;
        }
        return region.contains((int) Math.floor(x), (int) Math.floor(y));
    }

    float[] outline() {
        float[] points = outline;
        if (points == null) {
            points = path.approximate(0.75f);
            outline = points;
        }
        return points;
    }
}
