package de.inkboard;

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

final class BoardItem {
    enum Kind { INK, RECTANGLE, ELLIPSE, LINE, NOTE }

    static final int NOTE_WIDTH = 224;
    static final int NOTE_PADDING = 14;
    final Kind kind;
    final float x, y, endX, endY, width;
    final String text;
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

    static BoardItem note(float x, float y, String text) {
        return new BoardItem(Kind.NOTE, x, y, 0, 0, 1, null, text);
    }

    private BoardItem(Kind kind, float x, float y, float endX, float endY, float width,
                      float[] points, String text) {
        this.kind = kind;
        this.x = x;
        this.y = y;
        this.endX = endX;
        this.endY = endY;
        this.width = width;
        this.points = points;
        this.text = text;
        if (kind == Kind.INK) {
            path = new Path();
            trace(path, points);
            localBounds = new RectF();
            path.computeBounds(localBounds, true);
            noteLayout = null;
        } else if (kind == Kind.NOTE) {
            TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            paint.setColor(Color.BLACK);
            paint.setTextSize(18);
            noteLayout = StaticLayout.Builder.obtain(text, 0, text.length(), paint,
                    NOTE_WIDTH - 2 * NOTE_PADDING)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setIncludePad(false)
                    .build();
            localBounds = new RectF(0, 0, NOTE_WIDTH,
                    Math.max(100, noteLayout.getHeight() + 2 * NOTE_PADDING));
            path = null;
        } else {
            localBounds = new RectF(Math.min(0, endX), Math.min(0, endY),
                    Math.max(0, endX), Math.max(0, endY));
            path = null;
            noteLayout = null;
        }
    }

    private BoardItem(BoardItem original, float dx, float dy) {
        kind = original.kind;
        x = original.x + dx;
        y = original.y + dy;
        endX = original.endX;
        endY = original.endY;
        width = original.width;
        text = original.text;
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
    }

    void draw(Canvas canvas, Paint paint) {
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
        } else {
            paint.setColor(Color.BLACK);
            paint.setStrokeWidth(width);
            paint.setStyle(Paint.Style.STROKE);
            drawOutline(canvas, paint);
        }
        canvas.restore();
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
            case LINE: canvas.drawLine(0, 0, endX, endY, paint); break;
            default: break;
        }
    }

    boolean hit(float boardX, float boardY, float radius) {
        float px = boardX - x;
        float py = boardY - y;
        float margin = radius + width / 2;
        if (px < localBounds.left - margin || px > localBounds.right + margin
                || py < localBounds.top - margin || py > localBounds.bottom + margin) {
            return false;
        }
        switch (kind) {
            case NOTE: return true;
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
        if (kind == Kind.NOTE) {
            result.put("text", text);
        }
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
        return new BoardItem(kind, (float) source.getDouble("x"), (float) source.getDouble("y"),
                (float) source.getDouble("endX"), (float) source.getDouble("endY"),
                (float) source.getDouble("width"), points, source.optString("text"));
    }
}
