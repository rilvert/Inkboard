package de.inkboard;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.graphics.RectF;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;
import java.util.UUID;

final class BoardItem {
    enum Kind { INK, RECTANGLE, ELLIPSE, LINE, NOTE, DIAMOND, ARROW, MARKDOWN }

    static final int DOCUMENT_WIDTH = 320;
    static final int DOCUMENT_HEIGHT = 260;

    static final int NOTE_WIDTH = 224;
    static final int NOTE_PADDING = 14;
    final Kind kind;
    final float x, y, endX, endY, width;
    final String text, id, from, to, title;
    private final float[] points;
    private final RectF localBounds;
    private final Path path;
    private final StaticLayout noteLayout;

    static BoardItem ink(List<PointF> points, float width) {
        PointF first = points.get(0);
        float[] coordinates = new float[points.size() * 2];
        for (int i = 0; i < points.size(); i++) {
            coordinates[i * 2] = points.get(i).x - first.x;
            coordinates[i * 2 + 1] = points.get(i).y - first.y;
        }
        return new BoardItem(Kind.INK, first.x, first.y, 0, 0, width, coordinates, "");
    }

    static BoardItem shape(Kind kind, float x, float y, float endX, float endY, float width) {
        return new BoardItem(kind, x, y, endX, endY, width, null, "");
    }

    static BoardItem arrow(float x, float y, float endX, float endY, float width,
                           BoardItem start, BoardItem end) {
        return new BoardItem(Kind.ARROW, x, y, endX, endY, width, null, "", "",
                start == null ? "" : start.id, end == null ? "" : end.id, "");
    }

    static BoardItem markdown(float x, float y, String title, String source) {
        return new BoardItem(Kind.MARKDOWN, x, y, 0, 0, 1, null, source,
                UUID.randomUUID().toString(), "", "", title);
    }

    boolean isNode() {
        return kind == Kind.RECTANGLE || kind == Kind.ELLIPSE || kind == Kind.DIAMOND;
    }

    boolean canLabel() {
        return isNode() || kind == Kind.ARROW || kind == Kind.NOTE;
    }

    BoardItem withIdentity() {
        return new BoardItem(kind, x, y, endX, endY, width, points, text,
                UUID.randomUUID().toString(), from, to, title);
    }

    BoardItem withText(String value) {
        return new BoardItem(kind, x, y, endX, endY, width, points, value, id, from, to, title);
    }

    BoardItem resolveArrow(BoardItem first, BoardItem last) {
        if (first == null && last == null) {
            return this;
        }
        float firstX = first == null ? x : first.x + first.localBounds.centerX();
        float firstY = first == null ? y : first.y + first.localBounds.centerY();
        float lastX = last == null ? x + endX : last.x + last.localBounds.centerX();
        float lastY = last == null ? y + endY : last.y + last.localBounds.centerY();
        PointF start = first == null ? new PointF(firstX, firstY) : first.nodeEdge(lastX, lastY);
        PointF end = last == null ? new PointF(lastX, lastY) : last.nodeEdge(firstX, firstY);
        return new BoardItem(kind, start.x, start.y, end.x - start.x, end.y - start.y,
                width, null, text, id, from, to, title);
    }

    private PointF nodeEdge(float towardsX, float towardsY) {
        float cx = x + localBounds.centerX();
        float cy = y + localBounds.centerY();
        float dx = towardsX - cx;
        float dy = towardsY - cy;
        float rx = Math.max(0.5f, localBounds.width() / 2f);
        float ry = Math.max(0.5f, localBounds.height() / 2f);
        float s = (float) nodeDistance(dx, dy, rx, ry);
        return s == 0 ? new PointF(cx, cy) : new PointF(cx + dx / s, cy + dy / s);
    }

    boolean containsNode(float boardX, float boardY, float margin) {
        return isNode() && nodeDistance(boardX - x - localBounds.centerX(),
                boardY - y - localBounds.centerY(), Math.max(0.5f, localBounds.width() / 2 + margin),
                Math.max(0.5f, localBounds.height() / 2 + margin)) <= 1;
    }

    private double nodeDistance(float dx, float dy, float rx, float ry) {
        float px = Math.abs(dx / rx);
        float py = Math.abs(dy / ry);
        if (kind == Kind.DIAMOND) return px + py;
        if (kind == Kind.ELLIPSE) return Math.hypot(px, py);
        return Math.max(px, py);
    }

    static BoardItem note(float x, float y, String text) {
        return new BoardItem(Kind.NOTE, x, y, 0, 0, 1, null, text);
    }

    private BoardItem(Kind kind, float x, float y, float endX, float endY, float width,
                      float[] points, String text) {
        this(kind, x, y, endX, endY, width, points, text, "", "", "", "");
    }

    private BoardItem(Kind kind, float x, float y, float endX, float endY, float width,
                      float[] points, String text, String id, String from, String to, String title) {
        this.kind = kind;
        this.x = x;
        this.y = y;
        this.endX = endX;
        this.endY = endY;
        this.width = width;
        this.points = points;
        this.text = text;
        this.id = id;
        this.from = from;
        this.to = to;
        this.title = title;
        if (kind == Kind.INK) {
            path = new Path();
            trace(path, points);
            localBounds = new RectF();
            path.computeBounds(localBounds, true);
            noteLayout = null;
        } else if (kind == Kind.NOTE) {
            noteLayout = layout(text, NOTE_WIDTH - 2 * NOTE_PADDING, 18,
                    Layout.Alignment.ALIGN_NORMAL, Integer.MAX_VALUE);
            localBounds = new RectF(0, 0, NOTE_WIDTH,
                    Math.max(100, noteLayout.getHeight() + 2 * NOTE_PADDING));
            path = null;
        } else if (kind == Kind.MARKDOWN) {
            localBounds = new RectF(0, 0, DOCUMENT_WIDTH, DOCUMENT_HEIGHT);
            path = null;
            noteLayout = layout(title, DOCUMENT_WIDTH - 56, 15, Layout.Alignment.ALIGN_NORMAL, 1);
        } else {
            localBounds = new RectF(Math.min(0, endX), Math.min(0, endY),
                    Math.max(0, endX), Math.max(0, endY));
            if (kind == Kind.DIAMOND) {
                path = new Path();
                path.moveTo(localBounds.centerX(), localBounds.top);
                path.lineTo(localBounds.right, localBounds.centerY());
                path.lineTo(localBounds.centerX(), localBounds.bottom);
                path.lineTo(localBounds.left, localBounds.centerY());
                path.close();
            } else {
                path = null;
            }
            float textFraction = kind == Kind.RECTANGLE ? 0.9f : 0.64f;
            noteLayout = isNode() && !text.isEmpty() ? layout(text,
                    Math.max(1, (int) (localBounds.width() * textFraction)), 15,
                    Layout.Alignment.ALIGN_CENTER,
                    Math.max(1, (int) (localBounds.height() * textFraction / 18))) : null;
        }
    }

    private static StaticLayout layout(String text, int width, float size, Layout.Alignment alignment,
                                       int maxLines) {
        TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.BLACK);
        paint.setTextSize(size);
        return StaticLayout.Builder.obtain(text, 0, text.length(), paint, width)
                .setAlignment(alignment)
                .setIncludePad(false)
                .setMaxLines(maxLines)
                .setEllipsize(android.text.TextUtils.TruncateAt.END)
                .build();
    }

    private BoardItem(BoardItem original, float dx, float dy) {
        kind = original.kind;
        x = original.x + dx;
        y = original.y + dy;
        endX = original.endX;
        endY = original.endY;
        width = original.width;
        text = original.text;
        id = original.id;
        from = original.from;
        to = original.to;
        title = original.title;
        points = original.points;
        localBounds = original.localBounds;
        path = original.path;
        noteLayout = original.noteLayout;
    }

    BoardItem moved(float dx, float dy) {
        return new BoardItem(this, dx, dy);
    }

    private static void trace(Path path, float[] points) {
        path.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) {
            path.lineTo(points[i], points[i + 1]);
        }
    }

    void bounds(RectF result) {
        result.set(localBounds);
        result.offset(x, y);
        result.inset(-width / 2, -width / 2);
        if (kind == Kind.ARROW) {
            result.inset(-arrowHead(), -arrowHead());
            if (!text.isEmpty()) {
                float mid = x + endX / 2;
                float halfLabel = text.length() * 8f;
                result.union(mid - halfLabel, y + endY / 2 - 18, mid + halfLabel, y + endY / 2 + 18);
            }
        }
    }

    void draw(Canvas canvas, Paint paint) {
        draw(canvas, paint, null);
    }

    void draw(Canvas canvas, Paint paint, Bitmap thumbnail) {
        canvas.save();
        canvas.translate(x, y);
        if (kind == Kind.NOTE) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xffededed);
            canvas.drawRect(localBounds, paint);
            paint.setColor(Color.BLACK);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.5f);
            canvas.drawRect(localBounds, paint);
            canvas.translate(NOTE_PADDING, NOTE_PADDING);
            noteLayout.draw(canvas);
        } else if (kind == Kind.MARKDOWN) {
            drawDocument(canvas, paint, thumbnail);
        } else {
            paint.setColor(Color.BLACK);
            paint.setStrokeWidth(width);
            paint.setStyle(Paint.Style.STROKE);
            drawOutline(canvas, paint);
            if (isNode() && noteLayout != null) {
                canvas.clipRect(localBounds);
                canvas.translate(localBounds.centerX() - noteLayout.getWidth() / 2f,
                        localBounds.centerY() - noteLayout.getHeight() / 2f);
                noteLayout.draw(canvas);
            }
        }
        canvas.restore();
    }

    private void drawDocument(Canvas canvas, Paint paint, Bitmap thumbnail) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.WHITE);
        canvas.drawRect(localBounds, paint);
        if (thumbnail != null) {
            RectF page = new RectF(1, 38, DOCUMENT_WIDTH - 1, DOCUMENT_HEIGHT - 1);
            paint.setFilterBitmap(true);
            canvas.drawBitmap(thumbnail, null, page, paint);
        }
        paint.setColor(0xffe5e5e5);
        canvas.drawRect(0, 0, DOCUMENT_WIDTH, 38, paint);
        paint.setColor(Color.BLACK);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.5f);
        canvas.drawRect(localBounds, paint);
        canvas.drawLine(0, 38, DOCUMENT_WIDTH, 38, paint);
        canvas.drawRect(12, 10, 25, 27, paint);
        canvas.drawLine(15, 16, 22, 16, paint);
        canvas.drawLine(15, 21, 22, 21, paint);
        canvas.translate(33, 10);
        noteLayout.draw(canvas);
    }

    private float arrowHead() {
        return Math.min(Math.max(10, width * 3), (float) Math.hypot(endX, endY) * 0.45f);
    }

    private void drawArrow(Canvas canvas, Paint paint) {
        canvas.drawLine(0, 0, endX, endY, paint);
        float length = (float) Math.hypot(endX, endY);
        if (length == 0) return;
        float head = arrowHead();
        float ux = endX / length;
        float uy = endY / length;
        float hx = endX - head * ux;
        float hy = endY - head * uy;
        canvas.drawLine(endX, endY, hx - uy * head * 0.5f, hy + ux * head * 0.5f, paint);
        canvas.drawLine(endX, endY, hx + uy * head * 0.5f, hy - ux * head * 0.5f, paint);
        if (!text.isEmpty()) {
            paint.setStyle(Paint.Style.FILL);
            paint.setTextSize(14);
            float x = endX / 2 - paint.measureText(text) / 2;
            float y = endY / 2 + 5;
            paint.setColor(Color.WHITE);
            canvas.drawRect(x - 4, y - 15, x + paint.measureText(text) + 4, y + 4, paint);
            paint.setColor(Color.BLACK);
            canvas.drawText(text, x, y, paint);
        }
    }

    private void drawOutline(Canvas canvas, Paint paint) {
        switch (kind) {
            case INK:
                if (points.length == 2) {
                    canvas.drawPoint(0, 0, paint);
                } else {
                    canvas.drawPath(path, paint);
                }
                break;
            case RECTANGLE: canvas.drawRect(localBounds, paint); break;
            case ELLIPSE: canvas.drawOval(localBounds, paint); break;
            case DIAMOND: canvas.drawPath(path, paint); break;
            case LINE: canvas.drawLine(0, 0, endX, endY, paint); break;
            case ARROW: drawArrow(canvas, paint); break;
            default: break;
        }
    }

    boolean hit(float boardX, float boardY, float radius) {
        float px = boardX - x;
        float py = boardY - y;
        float margin = radius + width / 2;
        if (kind == Kind.ARROW && !text.isEmpty() && Math.abs(px - endX / 2) <= text.length() * 8f
                && Math.abs(py - endY / 2) <= 10 + margin) return true;
        if (px < localBounds.left - margin || px > localBounds.right + margin
                || py < localBounds.top - margin || py > localBounds.bottom + margin) {
            return false;
        }
        switch (kind) {
            case NOTE:
            case MARKDOWN: return true;
            case DIAMOND: return containsNode(boardX, boardY, margin)
                    && !containsNode(boardX, boardY, -margin);
            case RECTANGLE:
                return Math.min(Math.min(Math.abs(px - localBounds.left), Math.abs(px - localBounds.right)),
                        Math.min(Math.abs(py - localBounds.top), Math.abs(py - localBounds.bottom))) <= margin;
            case ELLIPSE:
                float rx = Math.max(0.5f, localBounds.width() / 2);
                float ry = Math.max(0.5f, localBounds.height() / 2);
                float ox = px - localBounds.centerX();
                float oy = py - localBounds.centerY();
                double outer = Math.hypot(ox / (rx + margin), oy / (ry + margin));
                if (rx <= margin || ry <= margin) {
                    return outer <= 1;
                }
                return outer <= 1 && Math.hypot(ox / (rx - margin), oy / (ry - margin)) >= 1;
            case ARROW:
            case LINE: return nearSegment(px, py, 0, 0, endX, endY, margin);
            case INK:
                if (points.length == 2) {
                    return Math.hypot(px, py) <= margin;
                }
                for (int i = 2; i < points.length; i += 2) {
                    if (nearSegment(px, py, points[i - 2], points[i - 1], points[i], points[i + 1], margin)) {
                        return true;
                    }
                }
                return false;
            default: return false;
        }
    }

    private static boolean nearSegment(float px, float py, float ax, float ay, float bx, float by,
                                       float margin) {
        float dx = bx - ax;
        float dy = by - ay;
        float length = dx * dx + dy * dy;
        float t = length == 0 ? 0 : Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / length));
        float offsetX = px - ax - t * dx;
        float offsetY = py - ay - t * dy;
        return offsetX * offsetX + offsetY * offsetY <= margin * margin;
    }

    JSONObject toJson() throws JSONException {
        JSONObject result = new JSONObject()
                .put("kind", kind.name()).put("x", x).put("y", y)
                .put("endX", endX).put("endY", endY).put("width", width);
        if (points != null) {
            JSONArray values = new JSONArray();
            for (float coordinate : points) {
                values.put(coordinate);
            }
            result.put("points", values);
        }
        if (!text.isEmpty()) result.put("text", text);
        if (!id.isEmpty()) result.put("id", id);
        if (kind == Kind.ARROW) result.put("from", from).put("to", to);
        if (kind == Kind.MARKDOWN) result.put("title", title);
        return result;
    }

    static BoardItem fromJson(JSONObject source) throws JSONException {
        Kind kind = Kind.valueOf(source.getString("kind"));
        float[] points = null;
        if (kind == Kind.INK) {
            JSONArray values = source.getJSONArray("points");
            if (values.length() < 2 || values.length() % 2 != 0) {
                throw new JSONException("Invalid stroke");
            }
            points = new float[values.length()];
            for (int i = 0; i < points.length; i++) {
                points[i] = (float) values.getDouble(i);
            }
        }
        String id = source.optString("id");
        BoardItem item = new BoardItem(kind, (float) source.getDouble("x"), (float) source.getDouble("y"),
                (float) source.getDouble("endX"), (float) source.getDouble("endY"),
                (float) source.getDouble("width"), points, source.optString("text"), id,
                source.optString("from"), source.optString("to"), source.optString("title"));
        return id.isEmpty() && (item.isNode() || kind == Kind.MARKDOWN) ? item.withIdentity() : item;
    }
}
