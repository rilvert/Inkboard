package de.inkboard;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.RectF;

import java.util.List;
import java.util.function.Function;

final class BoardOverview {
    private final float density;
    private final Rect bounds = new Rect();
    private final RectF inner = new RectF();
    private final RectF world = new RectF();
    private final RectF itemBounds = new RectF();
    private final RectF mapped = new RectF();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Function<BoardItem, BoardItem> resolve;
    private float scale, offsetX, offsetY;
    private boolean dragging;

    BoardOverview(float density, Function<BoardItem, BoardItem> resolve) {
        this.density = density;
        this.resolve = resolve;
    }

    void layout(int width, int height) {
        int margin = Math.round(12 * density);
        int mapWidth = Math.min(Math.round(164 * density), Math.max(0, width - 2 * margin));
        int mapHeight = Math.min(Math.round(112 * density), Math.max(0, height / 2 - margin));
        bounds.set(width - margin - mapWidth, height - margin - mapHeight,
                width - margin, height - margin);
        inner.set(bounds);
        inner.inset(8 * density, 8 * density);
    }

    Rect hitBounds() {
        return bounds;
    }

    boolean hit(float x, float y) {
        return scale > 0 && bounds.contains((int) x, (int) y);
    }

    PointF worldAt(float x, float y) {
        dragging = true;
        float mapX = Math.max(inner.left, Math.min(inner.right, x));
        float mapY = Math.max(inner.top, Math.min(inner.bottom, y));
        return new PointF((mapX - offsetX) / scale, (mapY - offsetY) / scale);
    }

    void endDrag() {
        dragging = false;
    }

    void draw(Canvas canvas, RectF viewport, List<BoardItem> items) {
        if (inner.isEmpty() || viewport.isEmpty()) return;
        if (!dragging || scale == 0) {
            world.set(viewport);
            for (BoardItem item : items) {
                resolve.apply(item).bounds(itemBounds);
                world.union(itemBounds);
            }
            world.inset(-world.width() * 0.05f, -world.height() * 0.05f);
            scale = Math.min(inner.width() / world.width(), inner.height() / world.height());
            offsetX = inner.centerX() - world.centerX() * scale;
            offsetY = inner.centerY() - world.centerY() * scale;
        }

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.WHITE);
        canvas.drawRect(bounds, paint);
        canvas.save();
        canvas.clipRect(inner);
        paint.setColor(0xffd2d2d2);
        for (BoardItem item : items) {
            BoardItem geometry = resolve.apply(item);
            if (geometry.connectorPath != null) {
                paint.setStrokeWidth(Math.max(1, density));
                ConnectorPath route = geometry.connectorPath;
                for (int i = 1; i < route.size(); i++) {
                    canvas.drawLine(offsetX + route.x(i - 1) * scale, offsetY + route.y(i - 1) * scale,
                            offsetX + route.x(i) * scale, offsetY + route.y(i) * scale, paint);
                }
            } else {
                boolean frame = geometry.kind == BoardItem.Kind.FRAME;
                if (frame) geometry.alignmentBounds(itemBounds);
                else geometry.bounds(itemBounds);
                map(itemBounds);
                mapped.inset(-Math.max(0, (2 * density - mapped.width()) / 2),
                        -Math.max(0, (2 * density - mapped.height()) / 2));
                if (frame) {
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(Math.max(1, density));
                }
                canvas.drawRect(mapped, paint);
                if (frame) paint.setStyle(Paint.Style.FILL);
            }
        }
        map(viewport);
        paint.setColor(Color.BLACK);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1, density * 1.65f));
        canvas.drawRect(mapped, paint);
        canvas.restore();
        paint.setStrokeWidth(Math.max(1, density));
        canvas.drawRect(bounds, paint);
    }

    private void map(RectF rect) {
        mapped.set(offsetX + rect.left * scale, offsetY + rect.top * scale,
                offsetX + rect.right * scale, offsetY + rect.bottom * scale);
    }
}
