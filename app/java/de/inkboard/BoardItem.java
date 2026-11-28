package de.inkboard;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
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

import java.util.Collections;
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
    final String text, id, from, to, title, group;
    final boolean locked;
    final Connector connector;
    final ConnectorPath connectorPath;
    private Path renderedConnector;
    private static DashPathEffect dash;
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

    static BoardItem connection(PointF start, PointF end, float width,
                                BoardItem first, BoardItem last, Connector connector) {
        return new BoardItem(Kind.ARROW, start.x, start.y, end.x - start.x, end.y - start.y,
                width, null, "", "", first == null ? "" : first.id,
                last == null ? "" : last.id, "", connector);
    }

    static BoardItem markdown(float x, float y, String title, String source) {
        return new BoardItem(Kind.MARKDOWN, x, y, 0, 0, 1, null, source,
                UUID.randomUUID().toString(), "", "", title);
    }

    boolean isNode() {
        return kind == Kind.RECTANGLE || kind == Kind.ELLIPSE || kind == Kind.DIAMOND;
    }

    boolean canConnect() {
        return isNode() || kind == Kind.NOTE || kind == Kind.MARKDOWN;
    }

    boolean canLabel() {
        return isNode() || connector != null || kind == Kind.NOTE;
    }

    BoardItem withIdentity() {
        return new BoardItem(kind, x, y, endX, endY, width, points, text,
                UUID.randomUUID().toString(), from, to, title, connector, group, locked);
    }

    BoardItem withShape(Kind replacement) {
        return new BoardItem(replacement, x, y, endX, endY, width, null, text, id, "", "", "", null, group, locked);
    }

    BoardItem clipboardItem(BoardItem geometry, String copiedFrom, String copiedTo) {
        if (connector == null) return this;
        Connector style = connector.withPorts(copiedFrom.isEmpty() ? geometry.connector.fromPort : connector.fromPort,
                copiedTo.isEmpty() ? geometry.connector.toPort : connector.toPort);
        return new BoardItem(kind, geometry.x, geometry.y, geometry.endX, geometry.endY,
                width, points, text, id, copiedFrom, copiedTo, title, style, group, locked);
    }

    BoardItem pasted(String newId, String newGroup, String newFrom, String newTo, float dx, float dy) {
        Connector style = connector == null ? null : connector.moved(dx, dy);
        return new BoardItem(kind, x + dx, y + dy, endX, endY, width, points, text,
                newId, newFrom, newTo, title, style, newGroup, false);
    }

    BoardItem withText(String value) {
        return new BoardItem(kind, x, y, endX, endY, width, points, value, id, from, to, title, connector, group, locked);
    }

    BoardItem withConnector(Connector style, float thickness) {
        return new BoardItem(Kind.ARROW, x, y, endX, endY, thickness, null, "", id, from, to, "", style, group, locked);
    }

    BoardItem withEndpoint(boolean start, PointF point, BoardItem target, Connector.Port port) {
        float sx = start ? point.x : x;
        float sy = start ? point.y : y;
        float tx = start ? x + endX : point.x;
        float ty = start ? y + endY : point.y;
        String targetId = target == null ? "" : target.id;
        Connector style = start ? connector.withPorts(port, connector.toPort)
                : connector.withPorts(connector.fromPort, port);
        return new BoardItem(Kind.ARROW, sx, sy, tx - sx, ty - sy, width, null, "", id,
                start ? targetId : from, start ? to : targetId, "", style, group, locked);
    }

    BoardItem resolveArrow(BoardItem first, BoardItem last) {
        if (first == null && last == null) return this;
        PointF startCenter = first == null ? new PointF(x, y) : first.center();
        PointF endCenter = last == null ? new PointF(x + endX, y + endY) : last.center();
        Connector.Port startPort = routedPort(connector.fromPort, startCenter, endCenter, first != null);
        Connector.Port endPort = routedPort(connector.toPort, endCenter, startCenter, last != null);
        PointF start = first == null ? startCenter : first.anchor(startPort, endCenter);
        PointF end = last == null ? endCenter : last.anchor(endPort, startCenter);
        return new BoardItem(kind, start.x, start.y, end.x - start.x, end.y - start.y,
                width, null, "", id, from, to, title, connector.withPorts(startPort, endPort), group, locked);
    }

    private Connector.Port routedPort(Connector.Port port, PointF center, PointF toward, boolean anchored) {
        if (!anchored || port != Connector.Port.AUTO || connector.route == Connector.Route.STRAIGHT) return port;
        float dx = toward.x - center.x;
        float dy = toward.y - center.y;
        if (Math.abs(dx) >= Math.abs(dy)) return dx < 0 ? Connector.Port.LEFT : Connector.Port.RIGHT;
        return dy < 0 ? Connector.Port.TOP : Connector.Port.BOTTOM;
    }

    PointF center() {
        return new PointF(x + localBounds.centerX(), y + localBounds.centerY());
    }

    PointF anchor(Connector.Port port, PointF toward) {
        PointF center = center();
        switch (port) {
            case TOP: return new PointF(center.x, y + localBounds.top);
            case RIGHT: return new PointF(x + localBounds.right, center.y);
            case BOTTOM: return new PointF(center.x, y + localBounds.bottom);
            case LEFT: return new PointF(x + localBounds.left, center.y);
            default:
                float dx = toward.x - center.x;
                float dy = toward.y - center.y;
                float rx = Math.max(0.5f, localBounds.width() / 2f);
                float ry = Math.max(0.5f, localBounds.height() / 2f);
                float s = (float) nodeDistance(dx, dy, rx, ry);
                return s == 0 ? center : new PointF(center.x + dx / s, center.y + dy / s);
        }
    }

    boolean containsNode(float boardX, float boardY, float margin) {
        return canConnect() && nodeDistance(boardX - x - localBounds.centerX(),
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
        return new BoardItem(Kind.NOTE, x, y, 0, 0, 1, null, text).withIdentity();
    }

    private BoardItem(Kind kind, float x, float y, float endX, float endY, float width,
                      float[] points, String text) {
        this(kind, x, y, endX, endY, width, points, text, "", "", "", "", null);
    }

    private BoardItem(Kind kind, float x, float y, float endX, float endY, float width,
                      float[] points, String text, String id, String from, String to, String title) {
        this(kind, x, y, endX, endY, width, points, text, id, from, to, title, null);
    }

    private BoardItem(Kind kind, float x, float y, float endX, float endY, float width,
                      float[] points, String text, String id, String from, String to, String title, Connector style) {
        this(kind, x, y, endX, endY, width, points, text, id, from, to, title, style, "", false);
    }

    private BoardItem(Kind kind, float x, float y, float endX, float endY, float width,
                      float[] points, String text, String id, String from, String to, String title,
                      Connector style, String group, boolean locked) {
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
        this.group = group;
        this.locked = locked;
        connector = kind == Kind.ARROW || kind == Kind.LINE
                ? style == null ? Connector.legacy(kind == Kind.ARROW, text) : style : null;
        connectorPath = connector == null ? null : ConnectorPath.create(x, y, x + endX, y + endY, connector);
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

    private BoardItem(BoardItem original, float dx, float dy, String group, boolean locked) {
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
        this.group = group;
        this.locked = locked;
        points = original.points;
        localBounds = original.localBounds;
        path = original.path;
        noteLayout = original.noteLayout;
        connector = original.connector == null ? null : original.connector.moved(dx, dy);
        connectorPath = connector == null ? null : dx == 0 && dy == 0 ? original.connectorPath
                : ConnectorPath.create(x, y, x + endX, y + endY, connector);
    }

    BoardItem moved(float dx, float dy) {
        return new BoardItem(this, dx, dy, group, locked);
    }

    BoardItem withGroup(String group) {
        return this.group.equals(group) ? this : new BoardItem(this, 0, 0, group, locked);
    }

    BoardItem withLock(boolean value) {
        return locked == value ? this : new BoardItem(this, 0, 0, group, value);
    }

    boolean isAttachedConnector() {
        return connector != null && (!from.isEmpty() || !to.isEmpty());
    }

    boolean intersects(SelectionArea area, RectF bounds) {
        if (!area.overlaps(bounds)) return false;
        if (connectorPath != null) {
            for (int i = 1; i < connectorPath.size(); i++) {
                if (area.intersectsSegment(connectorPath.x(i - 1), connectorPath.y(i - 1),
                        connectorPath.x(i), connectorPath.y(i))) return true;
            }
            for (Connector.Label label : connector.labels) {
                PointF center = connectorPath.point(label.position);
                float halfWidth = label.text.length() * 7f + 4;
                if (area.intersectsRect(center.x - halfWidth, center.y - 11,
                        center.x + halfWidth, center.y + 10)) return true;
            }
            return false;
        }
        if (kind == Kind.INK) {
            if (area.contains(x, y)) return true;
            for (int i = 2; i < points.length; i += 2) {
                if (area.intersectsSegment(x + points[i - 2], y + points[i - 1],
                        x + points[i], y + points[i + 1])) return true;
            }
            return false;
        }
        return area.intersectsRect(bounds.left, bounds.top, bounds.right, bounds.bottom);
    }

    private static void trace(Path path, float[] points) {
        path.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) {
            path.lineTo(points[i], points[i + 1]);
        }
    }

    void bounds(RectF result) {
        if (connectorPath == null) {
            result.set(localBounds);
            result.offset(x, y);
            result.inset(-width / 2, -width / 2);
            return;
        }
        connectorPath.bounds(result);
        result.inset(-headSize(), -headSize());
        for (Connector.Label label : connector.labels) {
            PointF point = connectorPath.point(label.position);
            float halfWidth = label.text.length() * 8f + 4;
            result.union(point.x - halfWidth, point.y - 14, point.x + halfWidth, point.y + 14);
        }
    }

    void draw(Canvas canvas, Paint paint) {
        draw(canvas, paint, null);
    }

    void draw(Canvas canvas, Paint paint, Bitmap thumbnail) {
        draw(canvas, paint, thumbnail, Collections.emptyList());
    }

    void draw(Canvas canvas, Paint paint, Bitmap thumbnail, List<ConnectorPath.Jump> jumps) {
        if (connectorPath != null) {
            drawConnection(canvas, paint, jumps);
            return;
        }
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

    private float headSize() {
        return Math.max(width / 2, Math.min(Math.max(10, width * 3), connectorPath.length * 0.4f));
    }

    private Path createPath(List<ConnectorPath.Jump> jumps) {
        Path path = new Path();
        path.moveTo(connectorPath.x(0), connectorPath.y(0));
        int jumpIndex = 0;
        for (int i = 1; i < connectorPath.size(); i++) {
            float x = connectorPath.x(i - 1);
            float y = connectorPath.y(i - 1);
            float dx = connectorPath.x(i) - x;
            float dy = connectorPath.y(i) - y;
            float endOfLastJump = 0;
            while (jumpIndex < jumps.size() && jumps.get(jumpIndex).segment == i) {
                ConnectorPath.Jump jump = jumps.get(jumpIndex++);
                if (jump.offset - jump.radius <= endOfLastJump) continue;
                float length = (float) Math.hypot(dx, dy);
                float ux = dx / length;
                float uy = dy / length;
                float nx = uy, ny = -ux;
                if (Math.abs(dx) >= Math.abs(dy) ? ny > 0 : nx < 0) {
                    nx = -nx;
                    ny = -ny;
                }
                float centerX = x + ux * jump.offset;
                float centerY = y + uy * jump.offset;
                path.lineTo(centerX - ux * jump.radius, centerY - uy * jump.radius);
                path.quadTo(centerX + nx * jump.radius * 2, centerY + ny * jump.radius * 2,
                        centerX + ux * jump.radius, centerY + uy * jump.radius);
                endOfLastJump = jump.offset + jump.radius;
            }
            path.lineTo(connectorPath.x(i), connectorPath.y(i));
        }
        return path;
    }

    private void drawConnection(Canvas canvas, Paint paint, List<ConnectorPath.Jump> jumps) {
        if (renderedConnector == null) renderedConnector = createPath(Collections.emptyList());
        paint.setColor(Color.BLACK);
        paint.setStrokeWidth(width);
        paint.setStyle(Paint.Style.STROKE);
        if (connector.dashed) {
            if (dash == null) dash = new DashPathEffect(new float[]{9, 6}, 0);
            paint.setPathEffect(dash);
        }
        canvas.drawPath(jumps.isEmpty() ? renderedConnector : createPath(jumps), paint);
        if (connector.dashed) paint.setPathEffect(null);
        drawHead(canvas, paint, connector.fromHead, 0, 1);
        drawHead(canvas, paint, connector.toHead, connectorPath.size() - 1, -1);
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(14);
        for (Connector.Label label : connector.labels) {
            PointF point = connectorPath.point(label.position);
            float textWidth = paint.measureText(label.text);
            float left = point.x - textWidth / 2;
            paint.setColor(Color.WHITE);
            canvas.drawRect(left - 4, point.y - 11, left + textWidth + 4, point.y + 10, paint);
            paint.setColor(Color.BLACK);
            canvas.drawText(label.text, left, point.y + 5, paint);
        }
    }

    private void drawHead(Canvas canvas, Paint paint, Connector.Head head, int tip, int step) {
        if (head == Connector.Head.NONE) return;
        float tipX = connectorPath.x(tip);
        float tipY = connectorPath.y(tip);
        for (int i = tip + step; i >= 0 && i < connectorPath.size(); i += step) {
            float dx = connectorPath.x(i) - tipX;
            float dy = connectorPath.y(i) - tipY;
            float length = (float) Math.hypot(dx, dy);
            if (length < 0.001f) continue;
            float ux = dx / length * headSize();
            float uy = dy / length * headSize();
            Path arrow = new Path();
            arrow.moveTo(tipX + ux - uy / 2, tipY + uy + ux / 2);
            arrow.lineTo(tipX, tipY);
            arrow.lineTo(tipX + ux + uy / 2, tipY + uy - ux / 2);
            boolean filled = head == Connector.Head.FILLED;
            if (filled) arrow.close();
            paint.setStyle(filled ? Paint.Style.FILL : Paint.Style.STROKE);
            canvas.drawPath(arrow, paint);
            return;
        }
    }

    int labelAt(float boardX, float boardY, float margin) {
        for (int i = connector.labels.size() - 1; i >= 0; i--) {
            Connector.Label label = connector.labels.get(i);
            PointF at = connectorPath.point(label.position);
            if (Math.abs(at.x - boardX) <= label.text.length() * 7f + margin
                    && Math.abs(at.y - boardY) <= 9 + margin) return i;
        }
        return -1;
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
            default: break;
        }
    }

    boolean hit(float boardX, float boardY, float radius) {
        float px = boardX - x;
        float py = boardY - y;
        float margin = radius + width / 2;
        if (connectorPath != null) {
            if (labelAt(boardX, boardY, margin) >= 0) return true;
            for (int i = 1; i < connectorPath.size(); i++) {
                if (nearSegment(boardX, boardY, connectorPath.x(i - 1), connectorPath.y(i - 1),
                        connectorPath.x(i), connectorPath.y(i), margin)) return true;
            }
            return false;
        }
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
        if (!group.isEmpty()) result.put("group", group);
        if (locked) result.put("locked", true);
        if (connector != null) result.put("from", from).put("to", to).put("connector", connector.toJson());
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
        JSONObject connection = source.optJSONObject("connector");
        BoardItem item = new BoardItem(kind, (float) source.getDouble("x"), (float) source.getDouble("y"),
                (float) source.getDouble("endX"), (float) source.getDouble("endY"),
                (float) source.getDouble("width"), points, source.optString("text"), id,
                source.optString("from"), source.optString("to"), source.optString("title"),
                connection == null ? null : Connector.fromJson(connection), source.optString("group"), source.optBoolean("locked"));
        return id.isEmpty() ? item.withIdentity() : item;
    }
}
