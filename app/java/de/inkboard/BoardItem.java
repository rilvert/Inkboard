package de.inkboard;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextDirectionHeuristics;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.AlignmentSpan;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Collections;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

final class BoardItem {
    enum Kind {
        INK, RECTANGLE, ELLIPSE, LINE, NOTE, DIAMOND, ARROW, MARKDOWN,
        ROUNDED_RECTANGLE, STADIUM, PARALLELOGRAM, HEXAGON, CYLINDER, SUBROUTINE,
        TEXT, STICKY, CARD, FRAME, TABLE, MIND_MAP, KANBAN, TIMELINE, IMAGE, PDF, VECTOR
    }

    static final int DOCUMENT_WIDTH = 320;
    static final int DOCUMENT_HEIGHT = 260;

    static final int NOTE_WIDTH = 224;
    static final int NOTE_PADDING = 14;
    static final int TEXT_WIDTH = 280;
    static final int STICKY_SIZE = 156;
    static final int STICKY_RECT_WIDTH = 208;
    static final int CARD_WIDTH = 246;
    static final int CARD_HEIGHT = 156;
    static final int DEFAULT_STICKY_COLOR = 0xffffe796;
    static final int DEFAULT_CARD_COLOR = 0xff385267;
    private static final int DEFAULT_NOTE_COLOR = 0xffededed;
    private static final int FRAME_HEADING = 23;
    private static final int CARD_GAP = 6;
    private static final BoardTextStyle NOTE_TEXT = new BoardTextStyle(18, 0);
    private static final BoardTextStyle LABEL_TEXT = new BoardTextStyle(15, 0, Color.BLACK,
            BoardTextStyle.Alignment.CENTER, BoardTextStyle.Font.DEFAULT);
    private static final BoardTextStyle FREE_TEXT = new BoardTextStyle(22, 0);
    private static final BoardTextStyle STICKY_TEXT = new BoardTextStyle(20, BoardTextStyle.AUTO_SIZE,
            Color.BLACK, BoardTextStyle.Alignment.CENTER, BoardTextStyle.Font.DEFAULT);
    private static final BoardTextStyle CARD_TEXT = new BoardTextStyle(15, 0);
    private static final BoardTextStyle CARD_TITLE = new BoardTextStyle(17, BoardTextStyle.BOLD);
    private static final BoardTextStyle FRAME_TEXT = new BoardTextStyle(15, BoardTextStyle.BOLD);
    final Kind kind;
    final float x, y, endX, endY, width;
    final float rotation;
    final String text, id, from, to, title, group, layer;
    final boolean locked;
    final int strokeColor, fillColor, attachmentPage;
    final BoardTextStyle textStyle;
    final BoardCardDetails cardDetails;
    final Connector connector;
    final ConnectorPath connectorPath;
    private volatile Path renderedConnector;
    private static volatile DashPathEffect dash;
    private final float[] points;
    private final RectF localBounds;
    private final float rotationCos, rotationSin;
    private final Path path;
    private final BoardVector vector;
    private final StaticLayout noteLayout;
    private final StaticLayout titleLayout;
    private final BoardStructure structure;

    static BoardItem ink(List<PointF> points, float width) {
        return ink(points, width, Color.BLACK);
    }

    static BoardItem ink(List<PointF> points, float width, int color) {
        PointF first = points.get(0);
        float[] coordinates = new float[points.size() * 2];
        for (int i = 0; i < points.size(); i++) {
            coordinates[i * 2] = points.get(i).x - first.x;
            coordinates[i * 2 + 1] = points.get(i).y - first.y;
        }
        return new BoardItem(Kind.INK, first.x, first.y, 0, 0, width, coordinates,
                "", "", "", "", "", null, "", false, color, LABEL_TEXT);
    }

    static BoardItem shape(Kind kind, float x, float y, float endX, float endY, float width) {
        return new BoardItem(kind, x, y, endX, endY, width, null, "");
    }

    List<PointF> inkPoints() {
        List<PointF> result = new ArrayList<>(points.length / 2);
        for (int i = 0; i < points.length; i += 2) {
            result.add(rotatedPoint(new PointF(x + points[i], y + points[i + 1])));
        }
        return result;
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

    static boolean isMermaidFile(String name) {
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        return lower.endsWith(".mmd") || lower.endsWith(".mermaid");
    }

    BoardItem withDocument(String name, String source) {
        return new BoardItem(kind, x, y, endX, endY, width, points, source,
                id, from, to, name, connector, group, locked, strokeColor, textStyle, fillColor,
                layer, attachmentPage, cardDetails, rotation);
    }

    boolean isNode() {
        switch (kind) {
            case RECTANGLE:
            case ELLIPSE:
            case DIAMOND:
            case ROUNDED_RECTANGLE:
            case STADIUM:
            case PARALLELOGRAM:
            case HEXAGON:
            case CYLINDER:
            case SUBROUTINE: return true;
            default: return false;
        }
    }

    boolean canConnect() {
        return isNode() || kind == Kind.NOTE || kind == Kind.MARKDOWN || kind == Kind.TEXT
                || kind == Kind.STICKY || kind == Kind.CARD || isAttachment();
    }

    boolean canLabel() {
        return isNode() || connector != null || kind == Kind.NOTE || kind == Kind.TEXT
                || kind == Kind.STICKY || kind == Kind.FRAME;
    }

    BoardItem withIdentity() {
        return new BoardItem(this, 0, 0, group, locked, fillColor, layer, rotation,
                UUID.randomUUID().toString(), from, to);
    }

    BoardItem withShape(Kind replacement) {
        return new BoardItem(replacement, x, y, endX, endY, width, null, text,
                id, "", "", "", null, group, locked, strokeColor, textStyle, fillColor,
                layer, attachmentPage, cardDetails, rotation);
    }

    BoardItem clipboardItem(BoardItem geometry, String copiedFrom, String copiedTo) {
        if (connector == null) return this;
        Connector style = connector.withPorts(copiedFrom.isEmpty() ? geometry.connector.fromPort : connector.fromPort,
                copiedTo.isEmpty() ? geometry.connector.toPort : connector.toPort);
        return new BoardItem(kind, geometry.x, geometry.y, geometry.endX, geometry.endY,
                width, points, text, id, copiedFrom, copiedTo, title, style, group, locked,
                strokeColor, textStyle, fillColor, layer, attachmentPage, cardDetails, rotation);
    }

    BoardItem pasted(String newId, String newGroup, String newFrom, String newTo, float dx, float dy) {
        return new BoardItem(this, dx, dy, newGroup, false, fillColor, layer, rotation, newId, newFrom, newTo);
    }

    BoardItem withText(String value) {
        return withText(value, textStyle);
    }

    BoardItem withText(String value, BoardTextStyle format) {
        return new BoardItem(kind, x, y, endX, endY, width, points, value,
                id, from, to, title, connector, group, locked, strokeColor, format, fillColor,
                layer, attachmentPage, cardDetails, rotation);
    }

    BoardItem withConnector(Connector style, float thickness) {
        return new BoardItem(kind, x, y, endX, endY, thickness, null, "", id, from, to, "", style, group,
                locked, strokeColor, textStyle, fillColor, layer, attachmentPage, cardDetails, rotation);
    }

    BoardItem withEndpoint(boolean start, PointF point, BoardItem target, Connector.Port port) {
        float sx = start ? point.x : x;
        float sy = start ? point.y : y;
        float tx = start ? x + endX : point.x;
        float ty = start ? y + endY : point.y;
        String targetId = target == null ? "" : target.id;
        Connector style = start ? connector.withPorts(port, connector.toPort)
                : connector.withPorts(connector.fromPort, port);
        return new BoardItem(kind, sx, sy, tx - sx, ty - sy, width, null, "", id,
                start ? targetId : from, start ? to : targetId, "", style, group, locked, strokeColor,
                textStyle, fillColor, layer, attachmentPage, cardDetails, rotation);
    }

    BoardItem resolveArrow(BoardItem first, BoardItem last) {
        if (first == null && last == null) return this;
        PointF startCenter = first == null ? new PointF(x, y) : first.center();
        PointF endCenter = last == null ? new PointF(x + endX, y + endY) : last.center();
        if (first == last && connector.route == Connector.Route.CURVED) {
            Connector.Port side = routedPort(connector.fromPort, first, connector.hasBend
                    ? new PointF(connector.bendX, connector.bendY)
                    : new PointF(startCenter.x, startCenter.y - 1));
            Connector.Port endSide = connector.toPort == Connector.Port.AUTO ? side : connector.toPort;
            PointF start = first.loopAnchor(side, -1);
            PointF end = first.loopAnchor(endSide, 1);
            Connector route = connector.withPorts(first.worldPort(side), last.worldPort(endSide));
            return new BoardItem(kind, start.x, start.y, end.x - start.x, end.y - start.y,
                    width, null, "", id, from, to, title, route, group, locked,
                    strokeColor, textStyle, fillColor, layer, attachmentPage, cardDetails, rotation);
        }
        Connector.Port startPort = routedPort(connector.fromPort, first, endCenter);
        Connector.Port endPort = routedPort(connector.toPort, last, startCenter);
        PointF start = first == null ? startCenter : first.anchor(startPort, endCenter);
        PointF end = last == null ? endCenter : last.anchor(endPort, startCenter);
        Connector route = connector.withPorts(first == null ? startPort : first.worldPort(startPort),
                last == null ? endPort : last.worldPort(endPort));
        return new BoardItem(kind, start.x, start.y, end.x - start.x, end.y - start.y,
                width, null, "", id, from, to, title, route, group, locked,
                strokeColor, textStyle, fillColor, layer, attachmentPage, cardDetails, rotation);
    }

    private Connector.Port routedPort(Connector.Port port, BoardItem item, PointF toward) {
        if (item == null || port != Connector.Port.AUTO || connector.route == Connector.Route.STRAIGHT) return port;
        PointF center = item.center();
        PointF approach = item.unrotatedPoint(toward);
        return nearestPort(approach.x - center.x, approach.y - center.y);
    }

    private Connector.Port worldPort(Connector.Port port) {
        if (rotation == 0 || port == Connector.Port.AUTO) return port;
        PointF direction = new PointF();
        offsetPort(direction, port, 1);
        return nearestPort(direction.x * rotationCos - direction.y * rotationSin,
                direction.x * rotationSin + direction.y * rotationCos);
    }

    private static Connector.Port nearestPort(float dx, float dy) {
        if (Math.abs(dx) >= Math.abs(dy)) return dx < 0 ? Connector.Port.LEFT : Connector.Port.RIGHT;
        return dy < 0 ? Connector.Port.TOP : Connector.Port.BOTTOM;
    }

    PointF center() {
        return new PointF(x + localBounds.centerX(), y + localBounds.centerY());
    }

    PointF rotatedPoint(PointF point) {
        return rotation == 0 ? point : transformPoint(point, rotationSin);
    }

    PointF unrotatedPoint(PointF point) {
        return rotation == 0 ? point : transformPoint(point, -rotationSin);
    }

    private PointF transformPoint(PointF point, float sin) {
        float cx = x + localBounds.centerX(), cy = y + localBounds.centerY();
        float dx = point.x - cx, dy = point.y - cy;
        return new PointF(cx + dx * rotationCos - dy * sin, cy + dx * sin + dy * rotationCos);
    }

    PointF anchor(Connector.Port port, PointF toward) {
        return rotatedPoint(unrotatedAnchor(port, toward == null ? null : unrotatedPoint(toward)));
    }

    PointF anchorWithOffset(Connector.Port port, float offset) {
        PointF point = unrotatedAnchor(port, null);
        offsetPort(point, port, offset);
        return rotatedPoint(point);
    }

    private static void offsetPort(PointF point, Connector.Port port, float offset) {
        switch (port) {
            case TOP: point.y -= offset; break;
            case RIGHT: point.x += offset; break;
            case BOTTOM: point.y += offset; break;
            case LEFT: point.x -= offset; break;
            default: break;
        }
    }

    private PointF unrotatedAnchor(Connector.Port port, PointF toward) {
        PointF center = center();
        switch (port) {
            case TOP: return new PointF(center.x, y + localBounds.top);
            case RIGHT: return new PointF(center.x + sideInset(), center.y);
            case BOTTOM: return new PointF(center.x, y + localBounds.bottom);
            case LEFT: return new PointF(center.x - sideInset(), center.y);
            default:
                if (toward == null) return center;
                float dx = toward.x - center.x;
                float dy = toward.y - center.y;
                float rx = Math.max(0.5f, localBounds.width() / 2f);
                float ry = Math.max(0.5f, localBounds.height() / 2f);
                float s = (float) nodeDistance(dx, dy, rx, ry);
                return s == 0 ? center : new PointF(center.x + dx / s, center.y + dy / s);
        }
    }

    private float sideInset() {
        return localBounds.width() * (kind == Kind.PARALLELOGRAM ? 0.4f : 0.5f);
    }

    private PointF loopAnchor(Connector.Port side, int offset) {
        PointF target = unrotatedAnchor(side, null);
        if (side == Connector.Port.LEFT || side == Connector.Port.RIGHT) {
            target.y += offset * localBounds.height() / 5;
        } else {
            target.x += offset * localBounds.width() / 5;
        }
        return rotatedPoint(unrotatedAnchor(Connector.Port.AUTO, target));
    }

    boolean containsNode(float boardX, float boardY, float margin) {
        if (!canConnect()) return false;
        if (rotation != 0) {
            PointF unrotated = unrotatedPoint(new PointF(boardX, boardY));
            boardX = unrotated.x;
            boardY = unrotated.y;
        }
        return containsUnrotatedNode(boardX, boardY, margin);
    }

    private boolean containsUnrotatedNode(float boardX, float boardY, float margin) {
        float dx = boardX - x - localBounds.centerX();
        float dy = boardY - y - localBounds.centerY();
        float rx = Math.max(0.5f, localBounds.width() / 2 + margin);
        float ry = Math.max(0.5f, localBounds.height() / 2 + margin);
        if (hasRoundedBoundary()) return insideRoundedBoundary(dx, dy, rx, ry);
        return nodeDistance(dx, dy, rx, ry) <= 1;
    }

    private double nodeDistance(float dx, float dy, float rx, float ry) {
        float px = Math.abs(dx / rx);
        float py = Math.abs(dy / ry);
        if (kind == Kind.DIAMOND) return px + py;
        if (kind == Kind.ELLIPSE) return Math.hypot(px, py);
        if (kind == Kind.HEXAGON) return Math.max(py, px + 0.25f * py);
        if (kind == Kind.PARALLELOGRAM) return Math.max(py, Math.abs(dx / rx + 0.2f * dy / ry) / 0.8f);
        float distance = Math.max(px, py);
        if (!hasRoundedBoundary() || distance == 0) return distance;
        float edgeX = dx / distance, edgeY = dy / distance;
        if (insideRoundedBoundary(edgeX, edgeY, rx, ry)) return distance;
        // Intersect the ray from the shape's center with the rounded outline.
        float inside = 0, outside = 1;
        for (int i = 0; i < 16; i++) {
            float middle = (inside + outside) / 2;
            if (insideRoundedBoundary(edgeX * middle, edgeY * middle, rx, ry)) inside = middle;
            else outside = middle;
        }
        return distance / ((inside + outside) / 2);
    }

    private boolean hasRoundedBoundary() {
        return kind == Kind.ROUNDED_RECTANGLE || kind == Kind.STADIUM || kind == Kind.CYLINDER;
    }

    private boolean insideRoundedBoundary(float dx, float dy, float rx, float ry) {
        float roundX = kind == Kind.CYLINDER ? rx : cornerRadius(rx, ry);
        float roundY = kind == Kind.CYLINDER ? ry * 0.36f : roundX;
        float cornerX = Math.max(0, Math.abs(dx) - (rx - roundX)) / roundX;
        float cornerY = Math.max(0, Math.abs(dy) - (ry - roundY)) / roundY;
        return cornerX * cornerX + cornerY * cornerY <= 1;
    }

    private float cornerRadius(float halfWidth, float halfHeight) {
        return Math.min(halfWidth, halfHeight) * (kind == Kind.STADIUM ? 1f : 0.36f);
    }

    private float labelFraction() {
        switch (kind) {
            case RECTANGLE: return 1f;
            case DIAMOND: return 0.5f;
            case CYLINDER: return 0.48f;
            case PARALLELOGRAM: return 0.65f;
            case ROUNDED_RECTANGLE: return 0.8f;
            default: return 0.7f;
        }
    }

    static BoardItem note(float x, float y, String text) {
        return note(x, y, text, NOTE_TEXT);
    }

    static BoardItem note(float x, float y, String text, BoardTextStyle format) {
        return new BoardItem(Kind.NOTE, x, y, 0, 0, 1, null, text,
                UUID.randomUUID().toString(), "", "", "", null, "", false, Color.BLACK, format, DEFAULT_NOTE_COLOR);
    }

    static BoardItem text(float x, float y, String text, BoardTextStyle format) {
        return content(Kind.TEXT, x, y, TEXT_WIDTH, 0, text, "", format, Color.TRANSPARENT);
    }

    static BoardItem diagramLabel(float x, float baseline, float width, String text,
                                  BoardTextStyle format, float angle) {
        TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextSize(format.size);
        paint.setTypeface(format.typeface());
        float layoutWidth = Math.max(width, (float) Math.ceil(paint.measureText(text)) + 2);
        BoardItem label = content(Kind.TEXT, x, baseline, layoutWidth, 0, text, "", format, Color.TRANSPARENT);
        float offset = label.noteLayout.getLineBaseline(0);
        label = label.moved(0, -offset).rotated(angle);
        PointF origin = label.rotatedPoint(new PointF(x, baseline));
        return label.moved(x - origin.x, baseline - origin.y);
    }

    static BoardItem vector(float x, float y, float width, float height, float strokeWidth,
                            int stroke, int fill, float[] path, String group) {
        return new BoardItem(Kind.VECTOR, x, y, width, height, strokeWidth, path, "",
                UUID.randomUUID().toString(), "", "", "", null, group, false, stroke, LABEL_TEXT, fill);
    }

    static BoardItem sticky(float x, float y, String text, BoardTextStyle format,
                            int color, boolean rectangular) {
        return content(Kind.STICKY, x, y, rectangular ? STICKY_RECT_WIDTH : STICKY_SIZE,
                STICKY_SIZE, text, "", format, color);
    }

    static BoardItem card(float x, float y, String title, String description, BoardTextStyle format,
                          int color) {
        return content(Kind.CARD, x, y, CARD_WIDTH, CARD_HEIGHT, description, title, format, color);
    }

    static BoardItem frame(float x, float y, float endX, float endY, String title) {
        return content(Kind.FRAME, Math.min(x, x + endX), Math.min(y, y + endY), Math.abs(endX),
                Math.abs(endY), title, "", FRAME_TEXT, Color.TRANSPARENT);
    }

    static BoardItem structure(Kind kind, float x, float y) {
        return content(kind, x, y, 0, 0, BoardStructure.defaultContent(kind), "",
                defaultTextStyle(kind), Color.TRANSPARENT);
    }

    static BoardItem attachment(Kind kind, float x, float y, float width, float height, String name,
                                String reference) {
        if (kind != Kind.IMAGE && kind != Kind.PDF) throw new IllegalArgumentException(kind.name());
        return content(kind, x, y, width, height, reference, name, NOTE_TEXT, Color.TRANSPARENT);
    }

    private static BoardItem content(Kind kind, float x, float y, float endX, float endY, String text,
                                     String title, BoardTextStyle style, int color) {
        return new BoardItem(kind, x, y, endX, endY, 1, null, text, UUID.randomUUID().toString(),
                "", "", title, null, "", false, Color.BLACK, style, color);
    }

    boolean isAttachment() {
        return kind == Kind.IMAGE || kind == Kind.PDF;
    }

    BoardItem withAttachmentPage(int page) {
        if (kind != Kind.PDF || page == attachmentPage) return this;
        return new BoardItem(kind, x, y, endX, endY, width, points, text, id, from, to, title,
                connector, group, locked, strokeColor, textStyle, fillColor, layer, page, cardDetails, rotation);
    }

    BoardItem withAttachmentReference(String reference) {
        return !isAttachment() || text.equals(reference) ? this : withText(reference);
    }

    BoardItem withCard(String title, String description, BoardTextStyle style) {
        return withCard(title, description, style, cardDetails);
    }

    BoardItem withCard(String title, String description, BoardTextStyle style, int color) {
        return withCard(title, description, style).withFill(color);
    }

    BoardItem withCard(String title, String description, BoardTextStyle style, BoardCardDetails details) {
        if (kind != Kind.CARD || (this.title.equals(title) && text.equals(description)
                && textStyle.equals(style) && cardDetails.equals(details))) return this;
        return new BoardItem(kind, x, y, endX, endY, width, points, description, id, from, to, title,
                null, group, locked, strokeColor, style, fillColor, layer, attachmentPage, details, rotation);
    }

    BoardItem withStickyShape(boolean rectangular) {
        if (kind != Kind.STICKY) return this;
        return resized(x, y, localBounds.height() * (rectangular ? 4f / 3f : 1f), localBounds.height());
    }

    String searchText() {
        if (structure != null) return structure.searchText();
        if (isAttachment()) return title;
        if (connector != null) {
            StringBuilder labels = new StringBuilder();
            for (Connector.Label label : connector.labels) labels.append(label.text).append('\n');
            return labels.toString();
        }
        if (kind == Kind.CARD) return title + '\n' + text + '\n' + cardDetails.tags + '\n'
                + cardDetails.link + '\n' + cardDetails.startDate + '\n' + cardDetails.dueDate;
        return title.isEmpty() ? text : title + '\n' + text;
    }

    static BoardTextStyle defaultTextStyle(Kind kind) {
        switch (kind) {
            case NOTE:
            case IMAGE:
            case PDF: return NOTE_TEXT;
            case TEXT: return FREE_TEXT;
            case STICKY: return STICKY_TEXT;
            case CARD: return CARD_TEXT;
            case FRAME: return FRAME_TEXT;
            default: return LABEL_TEXT;
        }
    }

    private static int defaultFillColor(Kind kind) {
        switch (kind) {
            case NOTE: return DEFAULT_NOTE_COLOR;
            case STICKY: return DEFAULT_STICKY_COLOR;
            case CARD: return DEFAULT_CARD_COLOR;
            default: return Color.TRANSPARENT;
        }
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
        this(kind, x, y, endX, endY, width, points, text, id, from, to, title, style, group, locked,
                Color.BLACK, defaultTextStyle(kind));
    }

    private BoardItem(Kind kind, float x, float y, float endX, float endY, float width,
                      float[] points, String text, String id, String from, String to, String title,
                      Connector style, String group, boolean locked, int strokeColor, BoardTextStyle textStyle) {
        this(kind, x, y, endX, endY, width, points, text, id, from, to, title, style, group, locked,
                strokeColor, textStyle, defaultFillColor(kind));
    }

    private BoardItem(Kind kind, float x, float y, float endX, float endY, float width,
                      float[] points, String text, String id, String from, String to, String title,
                      Connector style, String group, boolean locked, int strokeColor, BoardTextStyle textStyle,
                      int fillColor) {
        this(kind, x, y, endX, endY, width, points, text, id, from, to, title, style, group, locked,
                strokeColor, textStyle, fillColor, "", 0, BoardCardDetails.EMPTY, 0);
    }

    private BoardItem(Kind kind, float x, float y, float endX, float endY, float width,
                      float[] points, String text, String id, String from, String to, String title,
                      Connector style, String group, boolean locked, int strokeColor, BoardTextStyle textStyle,
                      int fillColor, String layer, int attachmentPage, BoardCardDetails cardDetails,
                      float rotation) {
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
        this.layer = layer;
        this.locked = locked;
        this.strokeColor = strokeColor;
        this.fillColor = fillColor;
        this.textStyle = textStyle;
        this.attachmentPage = Math.max(0, attachmentPage);
        this.cardDetails = cardDetails;
        this.rotation = canRotate() ? normalizeRotation(rotation) : 0;
        double radians = Math.toRadians(this.rotation);
        rotationCos = (float) Math.cos(radians);
        rotationSin = (float) Math.sin(radians);
        connector = kind == Kind.ARROW || kind == Kind.LINE
                ? style == null ? Connector.legacy(kind == Kind.ARROW, text) : style : null;
        connectorPath = connector == null ? null : ConnectorPath.create(x, y, x + endX, y + endY, connector);
        structure = BoardStructure.supports(kind) ? BoardStructure.parse(kind, text) : null;
        vector = kind == Kind.VECTOR ? new BoardVector(points, endX, endY, width) : null;
        titleLayout = kind == Kind.CARD
                ? layout(title, textWidth(endX, 2 * NOTE_PADDING), CARD_TITLE, 2) : null;
        if (kind == Kind.INK) {
            path = new Path();
            trace(path, points);
            localBounds = new RectF();
            path.computeBounds(localBounds, true);
            noteLayout = null;
        } else if (kind == Kind.VECTOR) {
            localBounds = new RectF(0, 0, endX, endY);
            path = null;
            noteLayout = null;
        } else if (kind == Kind.NOTE) {
            float noteWidth = endX > 0 ? endX : NOTE_WIDTH;
            noteLayout = layout(text, textWidth(noteWidth, 2 * NOTE_PADDING), textStyle, Integer.MAX_VALUE);
            localBounds = new RectF(0, 0, noteWidth,
                    Math.max(endY > 0 ? endY : 100, noteLayout.getHeight() + 2 * NOTE_PADDING));
            path = null;
        } else if (kind == Kind.MARKDOWN) {
            localBounds = new RectF(0, 0, DOCUMENT_WIDTH, DOCUMENT_HEIGHT);
            path = null;
            noteLayout = layout(title, DOCUMENT_WIDTH - 56, CARD_TEXT, 1);
        } else if (kind == Kind.TEXT) {
            noteLayout = layout(text, textWidth(endX, 0), textStyle, Integer.MAX_VALUE);
            localBounds = new RectF(0, 0, endX, Math.max(20, noteLayout.getHeight()));
            path = null;
        } else if (kind == Kind.STICKY) {
            noteLayout = stickyLayout(text, textWidth(endX, 2 * NOTE_PADDING),
                    Math.max(1, (int) endY - 2 * NOTE_PADDING), textStyle);
            localBounds = new RectF(0, 0, endX, endY);
            path = null;
        } else if (kind == Kind.CARD) {
            int space = Math.max(1, (int) endY - 2 * NOTE_PADDING - titleLayout.getHeight()
                    - CARD_GAP - (cardDetails.equals(BoardCardDetails.EMPTY) ? 0 : 20));
            noteLayout = clippedLayout(text, textWidth(endX, 2 * NOTE_PADDING), space, textStyle);
            localBounds = new RectF(0, 0, endX, endY);
            path = null;
        } else if (kind == Kind.FRAME) {
            noteLayout = layout(text, textWidth(endX, 0), textStyle, 1);
            localBounds = new RectF(0, 0, endX, endY);
            path = null;
        } else if (isAttachment()) {
            noteLayout = layout(title, textWidth(endX, 2 * NOTE_PADDING), CARD_TEXT, 2);
            localBounds = new RectF(0, 0, endX, endY);
            path = null;
        } else if (structure != null) {
            localBounds = new RectF(0, 0, structure.width(), structure.height());
            noteLayout = null;
            path = null;
        } else {
            localBounds = new RectF(Math.min(0, endX), Math.min(0, endY),
                    Math.max(0, endX), Math.max(0, endY));
            if (isNode() && !text.isEmpty()) {
                // The centered text box stays inside a rectangle inscribed in the shape.
                float fraction = labelFraction();
                int padding = 12;
                int textWidth = Math.max(1, (int) (localBounds.width() * fraction) - padding);
                StaticLayout label = layout(text, textWidth, textStyle, Integer.MAX_VALUE);
                if (label.getHeight() + padding > localBounds.height() * fraction && textWidth < 128) {
                    float requiredWidth = (128 + padding) / fraction;
                    localBounds.inset((localBounds.width() - requiredWidth) / 2f, 0);
                    label = layout(text, 128, textStyle, Integer.MAX_VALUE);
                }
                float requiredHeight = (label.getHeight() + padding) / fraction;
                localBounds.inset(0, -Math.max(0, requiredHeight - localBounds.height()) / 2f);
                noteLayout = label;
            } else {
                noteLayout = null;
            }
            path = shapePath();
        }
    }

    private Path shapePath() {
        float left = localBounds.left, top = localBounds.top;
        float right = localBounds.right, bottom = localBounds.bottom;
        float w = localBounds.width(), h = localBounds.height();
        switch (kind) {
            case DIAMOND:
                return polygon(localBounds.centerX(), top, right, localBounds.centerY(),
                        localBounds.centerX(), bottom, left, localBounds.centerY());
            case PARALLELOGRAM:
                return polygon(left + 0.2f * w, top, right, top, right - 0.2f * w, bottom, left, bottom);
            case HEXAGON:
                return polygon(left + w / 8, top, right - w / 8, top, right, localBounds.centerY(),
                        right - w / 8, bottom, left + w / 8, bottom, left, localBounds.centerY());
            case CYLINDER:
                Path cylinder = new Path();
                float cap = 0.18f * h;
                cylinder.arcTo(left, top, right, top + 2 * cap, 180, 180, true);
                cylinder.lineTo(right, bottom - cap);
                cylinder.arcTo(left, bottom - 2 * cap, right, bottom, 0, 180, false);
                cylinder.close();
                return cylinder;
            default: return null;
        }
    }

    private static Path polygon(float... vertices) {
        Path path = new Path();
        path.moveTo(vertices[0], vertices[1]);
        for (int i = 2; i < vertices.length; i += 2) path.lineTo(vertices[i], vertices[i + 1]);
        path.close();
        return path;
    }

    private static int textWidth(float width, int padding) {
        return Math.max(1, (int) width - padding);
    }

    private static StaticLayout layout(String text, int width, BoardTextStyle format, int maxLines) {
        TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(format.color);
        paint.setTextSize(format.size);
        paint.setTypeface(format.typeface());
        paint.setUnderlineText(format.has(BoardTextStyle.UNDERLINE));
        paint.setStrikeThruText(format.has(BoardTextStyle.STRIKETHROUGH));
        CharSequence paragraphs = format.alignment == BoardTextStyle.Alignment.CENTER
                ? text : alignedParagraphs(text, format.alignment == BoardTextStyle.Alignment.RIGHT);
        return StaticLayout.Builder.obtain(paragraphs, 0, text.length(), paint, width)
                .setAlignment(format.alignment == BoardTextStyle.Alignment.CENTER
                        ? Layout.Alignment.ALIGN_CENTER : Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .setMaxLines(maxLines)
                .setEllipsize(TextUtils.TruncateAt.END)
                .build();
    }

    private static CharSequence alignedParagraphs(String text, boolean rightAligned) {
        SpannableString paragraphs = new SpannableString(text);
        int start = 0;
        while (start < text.length()) {
            int newline = text.indexOf('\n', start);
            int end = newline == -1 ? text.length() : newline + 1;
            boolean rightToLeft = TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(text, start, end - start);
            if (rightToLeft != rightAligned) {
                paragraphs.setSpan(new AlignmentSpan.Standard(Layout.Alignment.ALIGN_OPPOSITE),
                        start, end, Spanned.SPAN_PARAGRAPH);
            }
            start = end;
        }
        return paragraphs;
    }

    private static StaticLayout clippedLayout(String text, int width, int height, BoardTextStyle format) {
        StaticLayout full = layout(text, width, format, Integer.MAX_VALUE);
        return clippedLayout(text, width, height, format, full);
    }

    private static StaticLayout clippedLayout(String text, int width, int height, BoardTextStyle format,
                                              StaticLayout full) {
        if (full.getHeight() <= height) return full;
        int lastLine = full.getLineForVertical(height - 1);
        int count = full.getLineBottom(lastLine) <= height ? lastLine + 1 : lastLine;
        return layout(text, width, format, Math.max(1, count));
    }

    private static StaticLayout stickyLayout(String text, int width, int height, BoardTextStyle format) {
        StaticLayout full = layout(text, width, format, Integer.MAX_VALUE);
        if (!format.has(BoardTextStyle.AUTO_SIZE) || full.getHeight() <= height) {
            return clippedLayout(text, width, height, format, full);
        }
        int low = BoardTextStyle.MIN_SIZE, high = format.size - 1;
        BoardTextStyle smallest = format.withSize(low);
        StaticLayout best = clippedLayout(text, width, height, smallest);
        while (low <= high) {
            int size = (low + high) / 2;
            StaticLayout candidate = layout(text, width, format.withSize(size), Integer.MAX_VALUE);
            if (candidate.getHeight() <= height) {
                best = candidate;
                low = size + 1;
            } else {
                high = size - 1;
            }
        }
        return best;
    }

    private BoardItem(BoardItem original, float dx, float dy, String group, boolean locked, int fillColor,
                      String layer) {
        this(original, dx, dy, group, locked, fillColor, layer, original.rotation);
    }

    private BoardItem(BoardItem original, float dx, float dy, String group, boolean locked, int fillColor,
                      String layer, float rotation) {
        this(original, dx, dy, group, locked, fillColor, layer, rotation, original.id, original.from, original.to);
    }

    private BoardItem(BoardItem original, float dx, float dy, String group, boolean locked, int fillColor,
                      String layer, float rotation, String id, String from, String to) {
        kind = original.kind;
        x = original.x + dx;
        y = original.y + dy;
        endX = original.endX;
        endY = original.endY;
        width = original.width;
        text = original.text;
        this.id = id;
        this.from = from;
        this.to = to;
        title = original.title;
        this.group = group;
        this.layer = layer;
        this.locked = locked;
        strokeColor = original.strokeColor;
        this.fillColor = fillColor;
        attachmentPage = original.attachmentPage;
        textStyle = original.textStyle;
        cardDetails = original.cardDetails;
        this.rotation = rotation;
        double radians = Math.toRadians(rotation);
        rotationCos = rotation == original.rotation ? original.rotationCos : (float) Math.cos(radians);
        rotationSin = rotation == original.rotation ? original.rotationSin : (float) Math.sin(radians);
        points = original.points;
        localBounds = original.localBounds;
        path = original.path;
        vector = original.vector;
        noteLayout = original.noteLayout;
        titleLayout = original.titleLayout;
        structure = original.structure;
        connector = original.connector == null ? null : original.connector.moved(dx, dy);
        connectorPath = connector == null ? null : dx == 0 && dy == 0 ? original.connectorPath
                : ConnectorPath.create(x, y, x + endX, y + endY, connector);
    }

    BoardItem moved(float dx, float dy) {
        return new BoardItem(this, dx, dy, group, locked, fillColor, layer);
    }

    BoardItem withGroup(String group) {
        return this.group.equals(group) ? this : new BoardItem(this, 0, 0, group, locked, fillColor, layer);
    }

    BoardItem withLock(boolean value) {
        return locked == value ? this : new BoardItem(this, 0, 0, group, value, fillColor, layer);
    }

    BoardItem withLayer(String value) {
        return layer.equals(value) ? this : new BoardItem(this, 0, 0, group, locked, fillColor, value);
    }

    boolean canFill() {
        return isNode() || kind == Kind.NOTE || kind == Kind.STICKY || kind == Kind.CARD
                || kind == Kind.TEXT || kind == Kind.FRAME || kind == Kind.VECTOR;
    }

    BoardItem withFill(int color) {
        return !canFill() || fillColor == color ? this : new BoardItem(this, 0, 0, group, locked, color, layer);
    }

    boolean canStroke() {
        return isNode() || kind == Kind.INK || connector != null || kind == Kind.FRAME || kind == Kind.VECTOR;
    }

    BoardItem withStroke(int color, float thickness) {
        if (!canStroke() || strokeColor == color && width == thickness) return this;
        return new BoardItem(kind, x, y, endX, endY, thickness, points, text, id, from, to, title,
                connector, group, locked, color, textStyle, fillColor, layer, attachmentPage, cardDetails,
                rotation);
    }

    boolean canResize() {
        return isNode() || kind == Kind.NOTE || kind == Kind.TEXT || kind == Kind.STICKY
                || kind == Kind.CARD || kind == Kind.FRAME || kind == Kind.VECTOR || isAttachment();
    }

    boolean canRotate() {
        return kind == Kind.INK || (kind != Kind.FRAME && canResize());
    }

    BoardItem rotated(float degrees) {
        float angle = normalizeRotation(degrees);
        if (!canRotate() || angle == rotation) return this;
        return new BoardItem(this, 0, 0, group, locked, fillColor, layer, angle);
    }

    private static float normalizeRotation(float degrees) {
        if (!Float.isFinite(degrees)) return 0;
        float angle = degrees % 360;
        return angle < 0 ? angle + 360 : angle;
    }

    BoardItem resized(float x, float y, float width, float height) {
        if (!canResize()) return this;
        float newWidth = Math.max(minimumWidth(), width);
        float newHeight = kind == Kind.TEXT ? 0 : Math.max(minimumHeight(), height);
        if (this.x == x && this.y == y && endX == newWidth && endY == newHeight) return this;
        return new BoardItem(kind, x, y, newWidth, newHeight, this.width, points, text,
                id, from, to, title, connector, group, locked, strokeColor, textStyle, fillColor,
                layer, attachmentPage, cardDetails, rotation);
    }

    private float minimumWidth() {
        switch (kind) {
            case CARD: return 90;
            case NOTE:
            case STICKY: return 56;
            case FRAME: return 48;
            case VECTOR: return 1;
            default: return 24;
        }
    }

    private float minimumHeight() {
        switch (kind) {
            case CARD: return 70;
            case STICKY: return 56;
            case FRAME: return 48;
            case VECTOR: return 1;
            default: return 24;
        }
    }

    BoardItem resizedFromCorner(int corner, float worldX, float worldY) {
        if (!canResize()) return this;
        RectF bounds = new RectF();
        unrotatedBounds(bounds);
        boolean draggingLeft = (corner & 1) == 0;
        boolean draggingTop = corner < 2;
        PointF fixed = new PointF(draggingLeft ? bounds.right : bounds.left,
                draggingTop ? bounds.bottom : bounds.top);
        PointF anchor = rotatedPoint(fixed);
        PointF pointer = unrotatedPoint(new PointF(worldX, worldY));
        float width = Math.max(minimumWidth(), draggingLeft ? fixed.x - pointer.x : pointer.x - fixed.x);
        float height = Math.max(minimumHeight(), draggingTop ? fixed.y - pointer.y : pointer.y - fixed.y);
        BoardItem resized = resized(draggingLeft ? fixed.x - width : fixed.x,
                draggingTop ? fixed.y - height : fixed.y, width, height);
        resized.unrotatedBounds(bounds);
        PointF newAnchor = resized.rotatedPoint(new PointF(draggingLeft ? bounds.right : bounds.left,
                draggingTop ? bounds.bottom : bounds.top));
        float dx = anchor.x - newAnchor.x, dy = anchor.y - newAnchor.y;
        return dx == 0 && dy == 0 ? resized : resized.moved(dx, dy);
    }

    boolean isAttachedConnector() {
        return connector != null && (!from.isEmpty() || !to.isEmpty());
    }

    boolean intersects(SelectionArea area, RectF bounds) {
        if (!area.overlaps(bounds)) return false;
        if (rotation != 0) {
            area = area.transformed(this::unrotatedPoint);
            bounds = new RectF();
            unrotatedBounds(bounds);
            bounds.inset(-width / 2, -width / 2);
        }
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
        if (vector != null && Color.alpha(fillColor) == 0) {
            float[] outline = vector.outline();
            for (int i = 3; i < outline.length; i += 3) {
                if (outline[i] != outline[i - 3] && area.intersectsSegment(
                        x + outline[i - 2], y + outline[i - 1], x + outline[i + 1], y + outline[i + 2])) {
                    return true;
                }
            }
            return false;
        }
        if (kind == Kind.RECTANGLE && Color.alpha(fillColor) == 0 && text.isEmpty()) {
            return area.intersectsRectOutline(x + localBounds.left, y + localBounds.top,
                    x + localBounds.right, y + localBounds.bottom);
        }
        if (kind == Kind.FRAME) {
            if (area.intersectsRectOutline(x, y, x + endX, y + endY)) return true;
            if (text.isEmpty()) return false;
            synchronized (noteLayout) {
                return area.intersectsRect(x + noteLayout.getLineLeft(0), y - FRAME_HEADING,
                        x + noteLayout.getLineRight(0), y);
            }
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
            alignmentBounds(result);
            if (kind == Kind.FRAME && !text.isEmpty()) result.top -= FRAME_HEADING;
            result.inset(-width / 2, -width / 2);
            return;
        }
        connectorPath.bounds(result);
        result.inset(-headSize(), -headSize());
        for (Connector.Label label : connector.labels) {
            PointF point = connectorPath.point(label.position);
            float halfWidth = label.longestLine * 8f + 4;
            float halfHeight = label.lines.length * 9f + 5;
            result.union(point.x - halfWidth, point.y - halfHeight, point.x + halfWidth, point.y + halfHeight);
        }
    }

    void alignmentBounds(RectF result) {
        unrotatedBounds(result);
        if (rotation != 0) {
            float halfWidth = result.width() / 2, halfHeight = result.height() / 2;
            float extentX = Math.abs(rotationCos) * halfWidth + Math.abs(rotationSin) * halfHeight;
            float extentY = Math.abs(rotationSin) * halfWidth + Math.abs(rotationCos) * halfHeight;
            float centerX = result.centerX(), centerY = result.centerY();
            result.set(centerX - extentX, centerY - extentY, centerX + extentX, centerY + extentY);
        }
    }

    void unrotatedBounds(RectF result) {
        if (connectorPath != null) {
            connectorPath.bounds(result);
        } else {
            result.set(localBounds);
            result.offset(x, y);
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
        if (rotation != 0) canvas.rotate(rotation, localBounds.centerX(), localBounds.centerY());
        if (kind == Kind.NOTE) {
            if (Color.alpha(fillColor) != 0) fillRect(canvas, paint, fillColor);
            paint.setColor(Color.BLACK);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.5f);
            canvas.drawRect(localBounds, paint);
            canvas.translate(NOTE_PADDING, NOTE_PADDING);
            drawLayout(canvas, noteLayout);
        } else if (kind == Kind.MARKDOWN) {
            drawDocument(canvas, paint, thumbnail);
        } else if (kind == Kind.TEXT) {
            if (Color.alpha(fillColor) != 0) fillRect(canvas, paint, fillColor);
            drawLayout(canvas, noteLayout);
        } else if (kind == Kind.STICKY) {
            drawSticky(canvas, paint);
        } else if (kind == Kind.CARD) {
            drawCard(canvas, paint);
        } else if (kind == Kind.FRAME) {
            drawFrame(canvas, paint);
        } else if (vector != null) {
            vector.draw(canvas, paint, fillColor, strokeColor);
        } else if (isAttachment()) {
            drawAttachment(canvas, paint, thumbnail);
        } else if (structure != null) {
            Typeface previousTypeface = paint.getTypeface();
            structure.draw(canvas, paint, localBounds);
            paint.setTypeface(previousTypeface);
        } else {
            if (isNode() && Color.alpha(fillColor) != 0) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(fillColor);
                drawShape(canvas, paint);
            }
            paint.setColor(strokeColor);
            paint.setStrokeWidth(width);
            paint.setStyle(Paint.Style.STROKE);
            drawShape(canvas, paint);
            if (isNode() && noteLayout != null) {
                canvas.clipRect(localBounds);
                canvas.translate(labelLeft(), labelTop());
                drawLayout(canvas, noteLayout);
            }
        }
        canvas.restore();
    }

    private static void drawLayout(Canvas canvas, StaticLayout layout) {
        synchronized (layout) {
            layout.draw(canvas);
        }
    }

    private void fillRect(Canvas canvas, Paint paint, int color) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawRect(localBounds, paint);
    }

    private void drawSticky(Canvas canvas, Paint paint) {
        fillRect(canvas, paint, fillColor);
        paint.setColor(0xff665a3e);
        paint.setStrokeWidth(1);
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawRect(localBounds, paint);
        canvas.clipRect(NOTE_PADDING, NOTE_PADDING, endX - NOTE_PADDING, endY - NOTE_PADDING);
        canvas.translate(NOTE_PADDING, Math.max(NOTE_PADDING, (endY - noteLayout.getHeight()) / 2));
        drawLayout(canvas, noteLayout);
    }

    private void drawCard(Canvas canvas, Paint paint) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.WHITE);
        canvas.drawRoundRect(localBounds, 7, 7, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1);
        paint.setColor(0xff3d4145);
        canvas.drawRoundRect(localBounds, 7, 7, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(fillColor);
        canvas.drawRoundRect(4, 6, 8, endY - 6, 2, 2, paint);
        canvas.clipRect(NOTE_PADDING, NOTE_PADDING, endX - NOTE_PADDING, endY - 8);
        canvas.save();
        canvas.translate(NOTE_PADDING, NOTE_PADDING);
        drawLayout(canvas, titleLayout);
        canvas.translate(0, titleLayout.getHeight() + CARD_GAP);
        boolean hasDetails = !cardDetails.equals(BoardCardDetails.EMPTY);
        if (hasDetails) {
            canvas.clipRect(0, 0, endX - 2 * NOTE_PADDING,
                    endY - 2 * NOTE_PADDING - titleLayout.getHeight() - CARD_GAP - 20);
        }
        drawLayout(canvas, noteLayout);
        canvas.restore();
        if (hasDetails) drawCardDetails(canvas, paint);
    }

    private void drawCardDetails(Canvas canvas, Paint paint) {
        float left = NOTE_PADDING;
        float baseline = endY - 11;
        if (cardDetails.status != BoardCardDetails.Status.NONE) {
            paint.setColor(0xff3d4145);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.3f);
            float center = baseline - 3;
            canvas.drawCircle(left + 5, center, 4, paint);
            if (cardDetails.status == BoardCardDetails.Status.IN_PROGRESS) {
                canvas.drawLine(left + 5, center, left + 5, center - 3, paint);
                canvas.drawLine(left + 5, center, left + 8, center, paint);
            } else if (cardDetails.status == BoardCardDetails.Status.DONE) {
                canvas.drawLine(left + 3, center, left + 5, center + 2, paint);
                canvas.drawLine(left + 5, center + 2, left + 7, center - 2, paint);
            }
            left += 14;
        }
        if (!cardDetails.link.isEmpty()) {
            paint.setColor(0xff3d4145);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.3f);
            canvas.save();
            canvas.rotate(-34, left + 5, baseline - 3);
            canvas.drawRoundRect(left, baseline - 5, left + 6, baseline - 1, 2, 2, paint);
            canvas.drawRoundRect(left + 4, baseline - 5, left + 10, baseline - 1, 2, 2, paint);
            canvas.restore();
            left += 14;
        }
        String metadata = cardDetails.tags;
        if (!cardDetails.dueDate.isEmpty()) {
            metadata = metadata.isEmpty() ? cardDetails.dueDate : metadata + "  ·  " + cardDetails.dueDate;
        } else if (!cardDetails.startDate.isEmpty()) {
            metadata = metadata.isEmpty() ? cardDetails.startDate : metadata + "  ·  " + cardDetails.startDate;
        }
        if (!metadata.isEmpty()) {
            TextPaint footerPaint = new TextPaint(paint);
            footerPaint.setStyle(Paint.Style.FILL);
            footerPaint.setColor(0xff3d4145);
            footerPaint.setTextSize(11);
            footerPaint.setTypeface(CARD_TEXT.typeface());
            CharSequence footer = TextUtils.ellipsize(metadata.replace('\n', ' '), footerPaint,
                    Math.max(0, endX - left - NOTE_PADDING), TextUtils.TruncateAt.END);
            canvas.drawText(footer, 0, footer.length(), left, baseline, footerPaint);
        }
    }

    private void drawFrame(Canvas canvas, Paint paint) {
        if (Color.alpha(fillColor) != 0) fillRect(canvas, paint, fillColor);
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(strokeColor);
        paint.setStrokeWidth(width);
        canvas.drawRect(localBounds, paint);
        if (!text.isEmpty()) {
            canvas.translate(0, -FRAME_HEADING);
            drawLayout(canvas, noteLayout);
        }
    }

    private void drawAttachment(Canvas canvas, Paint paint, Bitmap thumbnail) {
        fillRect(canvas, paint, Color.WHITE);
        if (thumbnail != null) {
            float scale = Math.min(endX / thumbnail.getWidth(), endY / thumbnail.getHeight());
            float halfWidth = thumbnail.getWidth() * scale / 2;
            float halfHeight = thumbnail.getHeight() * scale / 2;
            RectF page = new RectF(endX / 2 - halfWidth, endY / 2 - halfHeight,
                    endX / 2 + halfWidth, endY / 2 + halfHeight);
            paint.setFilterBitmap(true);
            canvas.drawBitmap(thumbnail, null, page, paint);
        } else {
            canvas.save();
            canvas.clipRect(localBounds);
            canvas.translate(NOTE_PADDING, NOTE_PADDING);
            drawLayout(canvas, noteLayout);
            canvas.restore();
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(0xff565d64);
        paint.setStrokeWidth(1);
        canvas.drawRect(localBounds, paint);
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
        drawLayout(canvas, noteLayout);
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

    void prepareForDrawing() {
        if (connectorPath != null && renderedConnector == null) {
            renderedConnector = createPath(Collections.emptyList());
        }
    }

    private void drawConnection(Canvas canvas, Paint paint, List<ConnectorPath.Jump> jumps) {
        prepareForDrawing();
        paint.setColor(strokeColor);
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
            float textWidth = 0;
            for (String line : label.lines) textWidth = Math.max(textWidth, paint.measureText(line));
            float top = point.y - label.lines.length * 9f;
            paint.setColor(Color.WHITE);
            canvas.drawRect(point.x - textWidth / 2 - 4, top - 2,
                    point.x + textWidth / 2 + 4, point.y + label.lines.length * 9f + 1, paint);
            paint.setColor(Color.BLACK);
            float baseline = top + 14;
            for (String line : label.lines) {
                canvas.drawText(line, point.x - paint.measureText(line) / 2, baseline, paint);
                baseline += 18;
            }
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
            if (head == Connector.Head.CIRCLE) {
                float radius = headSize() / 3;
                paint.setColor(Color.WHITE);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(tipX + ux / 2, tipY + uy / 2, radius, paint);
                paint.setColor(strokeColor);
                paint.setStyle(Paint.Style.STROKE);
                canvas.drawCircle(tipX + ux / 2, tipY + uy / 2, radius, paint);
                return;
            }
            if (head == Connector.Head.CROSS) {
                paint.setStyle(Paint.Style.STROKE);
                canvas.drawLine(tipX - uy / 3, tipY + ux / 3, tipX + ux + uy / 3, tipY + uy - ux / 3, paint);
                canvas.drawLine(tipX + uy / 3, tipY - ux / 3, tipX + ux - uy / 3, tipY + uy + ux / 3, paint);
                return;
            }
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
            if (Math.abs(at.x - boardX) <= label.longestLine * 7f + margin
                    && Math.abs(at.y - boardY) <= label.lines.length * 9f + margin) return i;
        }
        return -1;
    }

    private void drawShape(Canvas canvas, Paint paint) {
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
            case ROUNDED_RECTANGLE:
            case STADIUM:
                float round = cornerRadius(localBounds.width() / 2, localBounds.height() / 2);
                canvas.drawRoundRect(localBounds, round, round, paint);
                break;
            case DIAMOND:
            case PARALLELOGRAM:
            case HEXAGON: canvas.drawPath(path, paint); break;
            case CYLINDER:
                canvas.drawPath(path, paint);
                if (paint.getStyle() == Paint.Style.STROKE) {
                    canvas.drawArc(localBounds.left, localBounds.top, localBounds.right,
                            localBounds.top + 0.36f * localBounds.height(), 0, 180, false, paint);
                }
                break;
            case SUBROUTINE:
                canvas.drawRect(localBounds, paint);
                if (paint.getStyle() == Paint.Style.FILL) break;
                float inset = localBounds.width() * 0.12f;
                canvas.drawLine(localBounds.left + inset, localBounds.top, localBounds.left + inset,
                        localBounds.bottom, paint);
                canvas.drawLine(localBounds.right - inset, localBounds.top, localBounds.right - inset,
                        localBounds.bottom, paint);
                break;
            default: break;
        }
    }

    private float labelLeft() {
        return localBounds.centerX() - noteLayout.getWidth() / 2f;
    }

    private float labelTop() {
        float offset = kind == Kind.CYLINDER ? localBounds.height() * 0.14f : 0;
        return localBounds.centerY() + offset - noteLayout.getHeight() / 2f;
    }

    boolean hitsShapeLabel(float boardX, float boardY) {
        if (!isNode() || noteLayout == null) return false;
        PointF point = unrotatedPoint(new PointF(boardX, boardY));
        float py = point.y - y;
        float px = point.x - x;
        if (!localBounds.contains(px, py)) return false;
        py -= labelTop();
        if (py < 0 || py >= noteLayout.getHeight()) return false;
        px -= labelLeft();
        int line = noteLayout.getLineForVertical((int) py);
        return layoutLineContains(line, px, 0);
    }

    private boolean layoutLineContains(int line, float x, float margin) {
        synchronized (noteLayout) {
            return x >= noteLayout.getLineLeft(line) - margin && x <= noteLayout.getLineRight(line) + margin;
        }
    }

    boolean hit(float boardX, float boardY, float radius) {
        if (rotation != 0) {
            PointF point = unrotatedPoint(new PointF(boardX, boardY));
            boardX = point.x;
            boardY = point.y;
        }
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
        if (kind == Kind.FRAME && !text.isEmpty() && py >= -FRAME_HEADING - margin && py < 0
                && layoutLineContains(0, px, margin)) return true;
        if (px < localBounds.left - margin || px > localBounds.right + margin
                || py < localBounds.top - margin || py > localBounds.bottom + margin) {
            return false;
        }
        if (isNode() && Color.alpha(fillColor) != 0 && containsUnrotatedNode(boardX, boardY, 0)) return true;
        if (structure != null) return true;
        switch (kind) {
            case NOTE:
            case TEXT:
            case STICKY:
            case CARD:
            case IMAGE:
            case PDF:
            case MARKDOWN: return true;
            case DIAMOND:
            case ROUNDED_RECTANGLE:
            case STADIUM:
            case PARALLELOGRAM:
            case HEXAGON:
            case CYLINDER: return containsUnrotatedNode(boardX, boardY, margin)
                    && !containsUnrotatedNode(boardX, boardY, -margin);
            case SUBROUTINE:
                float inset = localBounds.width() * 0.12f;
                if (Math.abs(px - localBounds.left - inset) <= margin
                        || Math.abs(px - localBounds.right + inset) <= margin) return true;
            case RECTANGLE:
            case FRAME:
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
            case VECTOR:
                if (Color.alpha(fillColor) != 0 && vector.contains(px, py)) return true;
                float[] outline = vector.outline();
                for (int i = 3; i < outline.length; i += 3) {
                    if (outline[i] != outline[i - 3] && nearSegment(px, py,
                            outline[i - 2], outline[i - 1], outline[i + 1], outline[i + 2], margin)) {
                        return true;
                    }
                }
                return false;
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
        if (!layer.isEmpty()) result.put("layer", layer);
        if (locked) result.put("locked", true);
        if (strokeColor != Color.BLACK) result.put("strokeColor", strokeColor);
        if (fillColor != defaultFillColor(kind)) result.put("fillColor", fillColor);
        BoardTextStyle defaults = defaultTextStyle(kind);
        if (textStyle.size != defaults.size) result.put("textSize", textStyle.size);
        if (textStyle.flags != defaults.flags) result.put("textFlags", textStyle.flags);
        if (textStyle.color != defaults.color) result.put("textColor", textStyle.color);
        if (textStyle.alignment != defaults.alignment) result.put("textAlignment", textStyle.alignment.name());
        if (textStyle.font != defaults.font) result.put("textFont", textStyle.font.name());
        if (connector != null) result.put("from", from).put("to", to).put("connector", connector.toJson());
        if (kind == Kind.MARKDOWN || kind == Kind.CARD || isAttachment()) result.put("title", title);
        if (kind == Kind.CARD && !cardDetails.equals(BoardCardDetails.EMPTY)) result.put("card", cardDetails.toJson());
        if (attachmentPage != 0) result.put("page", attachmentPage);
        if (rotation != 0) result.put("rotation", rotation);
        return result;
    }

    static BoardItem fromJson(JSONObject source) throws JSONException {
        Kind kind = Kind.valueOf(source.getString("kind"));
        float[] points = null;
        if (kind == Kind.INK || kind == Kind.VECTOR) {
            JSONArray values = source.getJSONArray("points");
            if (kind == Kind.INK && (values.length() < 2 || values.length() % 2 != 0)
                    || kind == Kind.VECTOR && values.length() > 500000) {
                throw new JSONException("Invalid stroke");
            }
            points = new float[values.length()];
            for (int i = 0; i < points.length; i++) {
                points[i] = (float) values.getDouble(i);
            }
            if (kind == Kind.VECTOR && !BoardVector.valid(points)) {
                throw new JSONException("Invalid vector path");
            }
        }
        String id = source.optString("id");
        JSONObject connection = source.optJSONObject("connector");
        BoardTextStyle defaults = defaultTextStyle(kind);
        BoardTextStyle format = new BoardTextStyle(source.optInt("textSize", defaults.size),
                source.optInt("textFlags", defaults.flags), source.optInt("textColor", defaults.color),
                readEnum(source.optString("textAlignment"), defaults.alignment),
                readEnum(source.optString("textFont"), defaults.font));
        BoardItem item = new BoardItem(kind, (float) source.getDouble("x"), (float) source.getDouble("y"),
                (float) source.getDouble("endX"), (float) source.getDouble("endY"),
                (float) source.getDouble("width"), points, source.optString("text"), id,
                source.optString("from"), source.optString("to"), source.optString("title"),
                connection == null ? null : Connector.fromJson(connection), source.optString("group"),
                source.optBoolean("locked"), source.optInt("strokeColor", Color.BLACK), format,
                source.optInt("fillColor", defaultFillColor(kind)), source.optString("layer"),
                source.optInt("page"), BoardCardDetails.fromJson(source.optJSONObject("card")),
                (float) source.optDouble("rotation", 0));
        return id.isEmpty() ? item.withIdentity() : item;
    }

    private static <E extends Enum<E>> E readEnum(String name, E fallback) {
        if (name.isEmpty()) return fallback;
        try {
            return Enum.valueOf(fallback.getDeclaringClass(), name);
        } catch (IllegalArgumentException unknown) {
            return fallback;
        }
    }
}
