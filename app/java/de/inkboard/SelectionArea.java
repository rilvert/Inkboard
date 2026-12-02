package de.inkboard;

import android.graphics.PointF;
import android.graphics.RectF;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

final class SelectionArea {
    private final List<PointF> points;
    private final RectF bounds;

    static SelectionArea rectangle(float x, float y, float endX, float endY) {
        return new SelectionArea(Arrays.asList(new PointF(x, y), new PointF(endX, y),
                new PointF(endX, endY), new PointF(x, endY)));
    }

    SelectionArea(List<PointF> points) {
        this.points = points;
        PointF first = points.get(0);
        bounds = new RectF(first.x, first.y, first.x, first.y);
        for (PointF point : points) bounds.union(point.x, point.y);
    }

    SelectionArea transformed(Function<PointF, PointF> transform) {
        List<PointF> result = new ArrayList<>(points.size());
        for (PointF point : points) result.add(transform.apply(point));
        return new SelectionArea(result);
    }

    void bounds(RectF result) { result.set(bounds); }

    boolean overlaps(RectF rect) {
        return bounds.left <= rect.right && bounds.right >= rect.left
                && bounds.top <= rect.bottom && bounds.bottom >= rect.top;
    }

    boolean contains(float x, float y) {
        boolean inside = false;
        PointF previous = points.get(points.size() - 1);
        for (PointF next : points) {
            if (onSegment(previous.x, previous.y, next.x, next.y, x, y)) return true;
            if ((next.y > y) != (previous.y > y)
                    && x < (previous.x - next.x) * (y - next.y) / (previous.y - next.y) + next.x) {
                inside = !inside;
            }
            previous = next;
        }
        return inside;
    }

    boolean intersectsRect(float left, float top, float right, float bottom) {
        for (PointF point : points) {
            if (point.x >= left && point.x <= right && point.y >= top && point.y <= bottom) return true;
        }
        return intersectsRectOutline(left, top, right, bottom);
    }

    boolean intersectsRectOutline(float left, float top, float right, float bottom) {
        return intersectsSegment(left, top, right, top) || intersectsSegment(right, top, right, bottom)
                || intersectsSegment(right, bottom, left, bottom) || intersectsSegment(left, bottom, left, top);
    }

    boolean intersectsSegment(float x, float y, float endX, float endY) {
        if (contains(x, y) || contains(endX, endY)) return true;
        PointF previous = points.get(points.size() - 1);
        for (PointF next : points) {
            float a = cross(x, y, endX, endY, previous.x, previous.y);
            float b = cross(x, y, endX, endY, next.x, next.y);
            float c = cross(previous.x, previous.y, next.x, next.y, x, y);
            float d = cross(previous.x, previous.y, next.x, next.y, endX, endY);
            if (opposite(a, b) && opposite(c, d)
                    || onSegment(x, y, endX, endY, next.x, next.y)
                    || onSegment(x, y, endX, endY, previous.x, previous.y)) return true;
            previous = next;
        }
        return false;
    }

    private static boolean opposite(float a, float b) {
        return a < 0 && b > 0 || a > 0 && b < 0;
    }

    private static boolean onSegment(float x, float y, float endX, float endY, float px, float py) {
        return px >= Math.min(x, endX) && px <= Math.max(x, endX)
                && py >= Math.min(y, endY) && py <= Math.max(y, endY)
                && Math.abs(cross(x, y, endX, endY, px, py)) < 0.001f;
    }

    private static float cross(float x, float y, float endX, float endY, float px, float py) {
        return (endX - x) * (py - y) - (endY - y) * (px - x);
    }
}
