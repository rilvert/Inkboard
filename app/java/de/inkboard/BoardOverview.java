package de.inkboard;

import android.graphics.Bitmap;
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
    private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF content = new RectF();
    private final RectF bitmapWorld = new RectF();
    private Bitmap bitmap;
    private boolean contentDirty = true;
    private int contentCount;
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
        float previousWidth = inner.width(), previousHeight = inner.height();
        inner.set(bounds);
        inner.inset(8 * density, 8 * density);
        if (previousWidth != inner.width() || previousHeight != inner.height()) invalidateContent();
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

    void invalidateContent() { contentDirty = true; }

    void draw(Canvas canvas, RectF viewport, List<BoardItem> items, BoardSpatialIndex index) {
        if (inner.isEmpty() || viewport.isEmpty()) return;
        if (contentDirty || contentCount != items.size()) renderContent(items, index);
        if (!dragging || scale == 0) {
            world.set(viewport);
            if (!items.isEmpty()) {
                world.union(content.left, content.top);
                world.union(content.right, content.bottom);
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
        if (bitmap != null && !items.isEmpty()) {
            map(bitmapWorld);
            canvas.drawBitmap(bitmap, null, mapped, bitmapPaint);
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

    private void renderContent(List<BoardItem> items, BoardSpatialIndex index) {
        index.extent(itemBounds);
        boolean append = !contentDirty && bitmap != null && contentCount < items.size()
                && itemBounds.equals(content);
        contentDirty = false;
        int start = append ? contentCount : 0;
        contentCount = items.size();
        content.set(itemBounds);
        if (items.isEmpty()) return;
        float bitmapScale = Math.min((inner.width() - 2) / Math.max(1, content.width()),
                (inner.height() - 2) / Math.max(1, content.height()));
        if (!(bitmapScale > 0)) return;
        int width = Math.max(2, (int) Math.ceil(content.width() * bitmapScale) + 2);
        int height = Math.max(2, (int) Math.ceil(content.height() * bitmapScale) + 2);
        if (bitmap == null || bitmap.getWidth() != width || bitmap.getHeight() != height) {
            bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        } else if (!append) {
            bitmap.eraseColor(Color.TRANSPARENT);
        }
        bitmapWorld.set(content.left - 1 / bitmapScale, content.top - 1 / bitmapScale,
                content.left + (width - 1) / bitmapScale, content.top + (height - 1) / bitmapScale);
        Canvas bitmapCanvas = new Canvas(bitmap);
        paint.setColor(0xffd2d2d2);
        paint.setStyle(Paint.Style.FILL);
        float originX = bitmapWorld.left, originY = bitmapWorld.top;
        for (int position = start; position < items.size(); position++) {
            BoardItem item = resolve.apply(items.get(position));
            if (item.connectorPath != null) {
                paint.setStrokeWidth(Math.max(1, density));
                ConnectorPath route = item.connectorPath;
                for (int i = 1; i < route.size(); i++) {
                    bitmapCanvas.drawLine((route.x(i - 1) - originX) * bitmapScale,
                            (route.y(i - 1) - originY) * bitmapScale, (route.x(i) - originX) * bitmapScale,
                            (route.y(i) - originY) * bitmapScale, paint);
                }
                continue;
            }
            boolean frame = item.kind == BoardItem.Kind.FRAME;
            if (frame) item.alignmentBounds(itemBounds);
            else itemBounds.set(index.bounds(position));
            itemBounds.offset(-originX, -originY);
            mapped.set(itemBounds.left * bitmapScale, itemBounds.top * bitmapScale,
                    itemBounds.right * bitmapScale, itemBounds.bottom * bitmapScale);
            mapped.inset(-Math.max(0, (2 * density - mapped.width()) / 2),
                    -Math.max(0, (2 * density - mapped.height()) / 2));
            if (frame) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(1, density));
            }
            bitmapCanvas.drawRect(mapped, paint);
            if (frame) paint.setStyle(Paint.Style.FILL);
        }
    }

    private void map(RectF rect) {
        mapped.set(offsetX + rect.left * scale, offsetY + rect.top * scale,
                offsetX + rect.right * scale, offsetY + rect.bottom * scale);
    }
}
