package de.inkboard;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PointF;
import android.graphics.RectF;

final class BoardSnap {
    private static final float AXIS_SLOPE = 0.14f; // About eight degrees.

    private final Axis x = new Axis();
    private final Axis y = new Axis();
    private final RectF bounds = new RectF();
    private boolean drawing;
    private float startX, startY, endX, endY;

    void begin(RectF source) {
        clear();
        bounds.set(source);
        drawing = false;
    }

    void begin(float startX, float startY, float endX, float endY) {
        clear();
        this.startX = startX;
        this.startY = startY;
        this.endX = endX;
        this.endY = endY;
        bounds.set(Math.min(startX, endX), Math.min(startY, endY),
                Math.max(startX, endX), Math.max(startY, endY));
        drawing = true;
    }

    void consider(RectF target, float tolerance) {
        consider(x, bounds.left, bounds.right, startX, target.left, target.right,
                target.top, target.bottom, tolerance);
        consider(y, bounds.top, bounds.bottom, startY, target.top, target.bottom,
                target.left, target.right, tolerance);
    }

    private void consider(Axis axis, float low, float high, float start, float targetLow, float targetHigh,
                          float crossLow, float crossHigh, float tolerance) {
        if (drawing) {
            // Only the dragged edge moves. A center correction needs twice the pointer movement.
            float end = start == low ? high : low;
            tolerance = Math.min(tolerance, Math.abs(end - start) / 2);
            axis.edges(end, targetLow, targetHigh, crossLow, crossHigh, tolerance);
        } else {
            axis.edges(low, targetLow, targetHigh, crossLow, crossHigh, tolerance);
            axis.edges(high, targetLow, targetHigh, crossLow, crossHigh, tolerance);
        }
        axis.match((low + high) / 2, (targetLow + targetHigh) / 2,
                crossLow, crossHigh, tolerance, drawing ? 2 : 1);
    }

    float dx() { return x.offset; }
    float dy() { return y.offset; }

    void draw(Canvas canvas, Paint paint, float zoom) {
        if (!x.matched && !y.matched) return;
        paint.setColor(0xff3d6480);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.25f / zoom);
        float padding = 12 / zoom;
        if (x.matched) {
            float top = drawing ? Math.min(startY, endY + dy()) : bounds.top + dy();
            float bottom = drawing ? Math.max(startY, endY + dy()) : bounds.bottom + dy();
            canvas.drawLine(x.guide, Math.min(top, x.crossLow) - padding,
                    x.guide, Math.max(bottom, x.crossHigh) + padding, paint);
        }
        if (y.matched) {
            float left = drawing ? Math.min(startX, endX + dx()) : bounds.left + dx();
            float right = drawing ? Math.max(startX, endX + dx()) : bounds.right + dx();
            canvas.drawLine(Math.min(left, y.crossLow) - padding, y.guide,
                    Math.max(right, y.crossHigh) + padding, y.guide, paint);
        }
    }

    void clear() {
        x.clear();
        y.clear();
    }

    static void alignLine(PointF start, PointF end) {
        float dx = Math.abs(end.x - start.x), dy = Math.abs(end.y - start.y);
        if (dy <= dx * AXIS_SLOPE) end.y = start.y;
        else if (dx <= dy * AXIS_SLOPE) end.x = start.x;
    }

    private static final class Axis {
        boolean matched;
        float offset, guide, crossLow, crossHigh;

        void clear() {
            matched = false;
            offset = 0;
        }

        void edges(float source, float low, float high, float crossLow, float crossHigh, float tolerance) {
            match(source, low, crossLow, crossHigh, tolerance, 1);
            match(source, high, crossLow, crossHigh, tolerance, 1);
        }

        void match(float source, float target, float low, float high, float tolerance, int multiplier) {
            float correction = (target - source) * multiplier;
            if (Math.abs(correction) > tolerance || matched && Math.abs(correction) >= Math.abs(offset)) return;
            matched = true;
            offset = correction;
            guide = target;
            crossLow = low;
            crossHigh = high;
        }
    }
}
