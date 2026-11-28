package de.inkboard;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.UUID;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.List;

final class BoardView extends View {
    enum Tool { SELECT, HAND, PEN, RECTANGLE, ELLIPSE, LINE, ERASER, DIAMOND, ARROW }
    enum SelectionMode { SINGLE, TOGGLE, RECTANGLE, LASSO }
    private enum Gesture { NONE, PAN, PINCH, DRAW, SHAPE, ERASE, MOVE, MINIMAP, CONNECT, ENDPOINT, BEND, LABEL,
        TOGGLE, AREA, MOVE_SELECTION }

    private static final float MIN_ZOOM = 0.15f;
    private static final float MAX_ZOOM = 8f;
    private static final int HISTORY_LIMIT = 40;
    private static final Connector.Port[] SIDES = {Connector.Port.TOP, Connector.Port.RIGHT,
            Connector.Port.BOTTOM, Connector.Port.LEFT};

    private final float density;
    private final boolean booxDevice;
    private final Runnable onEdit;
    private final Runnable onInteraction;
    private final Consumer<BoardItem> openDocument;
    private final Consumer<BoardItem> editShape;
    private final BiConsumer<BoardItem, PointF> showContextActions;
    private final Runnable longPress = this::openContextActions;
    private final int touchSlop, doubleTapSlop;
    private final Function<BoardItem, Bitmap> thumbnail;
    private final BoardOverview overview;
    private final Map<String, BoardItem> nodes = new HashMap<>();
    private final Set<String> lockedGroups = new HashSet<>();
    private final Map<BoardItem, BoardItem> connections = new IdentityHashMap<>();
    private final Map<BoardItem, List<ConnectorPath.Jump>> jumps = new IdentityHashMap<>();
    private final ArrayList<BoardItem> items;
    private final ArrayDeque<ArrayList<BoardItem>> undo = new ArrayDeque<>();
    private final ArrayDeque<ArrayList<BoardItem>> redo = new ArrayDeque<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF itemBounds = new RectF();
    private final RectF visible = new RectF();
    private final Path preview = new Path();
    private final Path selectionOutline = new Path();
    private final RectF groupBounds = new RectF();
    private final Set<String> selectedIds = new LinkedHashSet<>();
    private final Map<String, BoardItem> selectionPreview = new HashMap<>();
    private final ArrayList<PointF> selectionPoints = new ArrayList<>();
    private final ArrayList<PointF> points = new ArrayList<>();

    private Tool tool = Tool.PEN;
    private SelectionMode selectionMode = SelectionMode.SINGLE;
    private boolean selectionDragged;
    private int toggleIndex = -1;
    private float selectionX, selectionY;
    private Gesture gesture = Gesture.NONE;
    private float centerX, centerY, zoom;
    private float startX, startY, lastX, lastY, lastSpan;
    private float penWidth = 3f;
    private int pointer = -1, secondPointer = -1, selected = -1;
    private boolean nativeStylus;
    private boolean minimapVisible;
    private boolean viewportChanged;
    private BoardItem shape, moving, arrowStart, snapTarget;
    private Connector.Port startPort = Connector.Port.AUTO;
    private Connector.Port hoverPort = Connector.Port.AUTO;
    private BoardItem hoverStep, hoverLink;
    private DashPathEffect hoverStroke;
    private boolean startEndpoint;
    private int draggedLabel = -1;
    private BoardItem lastBendTap;
    private long lastBendTapTime;
    private ArrayList<BoardItem> beforeErase;
    private BoardClipboard clipboard;
    private BoardItem lastShapeTap;
    private PointF lastShapeTapPosition;
    private long lastShapeTapTime;
    private boolean pendingLongPress;
    private PointF pressPosition;

    BoardView(Context context, BoardStore.State state, boolean booxDevice,
              Runnable onEdit, Runnable onInteraction, Consumer<BoardItem> openDocument,
              Function<BoardItem, Bitmap> thumbnail, Consumer<BoardItem> editShape,
              BiConsumer<BoardItem, PointF> showContextActions) {
        super(context);
        this.booxDevice = booxDevice;
        this.onEdit = onEdit;
        this.onInteraction = onInteraction;
        this.openDocument = openDocument;
        this.editShape = editShape;
        this.showContextActions = showContextActions;
        this.thumbnail = thumbnail;
        ViewConfiguration gestures = ViewConfiguration.get(context);
        touchSlop = gestures.getScaledTouchSlop();
        doubleTapSlop = gestures.getScaledDoubleTapSlop();
        density = getResources().getDisplayMetrics().density;
        overview = new BoardOverview(density, item -> resolved(displayItem(item)));
        items = new ArrayList<>(state.items.size());
        for (BoardItem item : state.items) items.add(identified(item));
        rebuildNodes();
        centerX = state.centerX;
        centerY = state.centerY;
        zoom = clampZoom(state.zoom);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        setContentDescription(context.getString(R.string.canvas));
    }

    void setTool(Tool next) {
        cancelGesture();
        lastShapeTap = null;
        clearPortPreview();
        tool = next;
        selectionMode = SelectionMode.SINGLE;
        if (tool == Tool.SELECT) promoteSingleSelection();
        else clearSelection();
        invalidate();
    }

    boolean minimapVisible() {
        return minimapVisible;
    }

    void setMinimapVisible(boolean visible) {
        minimapVisible = visible;
        if (gesture == Gesture.MINIMAP) cancelGesture();
        invalidate();
    }

    boolean isMinimapHit(float x, float y) {
        return minimapVisible && overview.hit(x, y);
    }

    Rect penExclusion() {
        return minimapVisible ? new Rect(overview.hitBounds()) : new Rect();
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        overview.layout(width, height);
    }

    @Override
    protected void onDetachedFromWindow() {
        stopLongPress();
        lastShapeTap = null;
        super.onDetachedFromWindow();
    }

    void setPenWidth(float width) { penWidth = width; }
    int getPenColor() { return Color.BLACK; }
    float getPenWidthPx() { return penWidth * scale(); }
    boolean wantsNativePen() { return tool == Tool.PEN && gesture == Gesture.NONE; }
    void setNativeStylus(boolean enabled) { nativeStylus = enabled; }
    boolean canUndo() { return !undo.isEmpty(); }
    boolean canRedo() { return !redo.isEmpty(); }
    int zoomPercent() { return Math.round(zoom * 100); }

    BoardStore.State snapshot() { return new BoardStore.State(items, centerX, centerY, zoom); }

    void undo() { restore(undo, redo); }
    void redo() { restore(redo, undo); }

    private void restore(ArrayDeque<ArrayList<BoardItem>> from, ArrayDeque<ArrayList<BoardItem>> to) {
        cancelGesture();
        if (from.isEmpty()) {
            return;
        }
        to.push(new ArrayList<>(items));
        items.clear();
        items.addAll(from.pop());
        clearSelection();
        changed();
    }

    private void record(ArrayList<BoardItem> previous) {
        undo.push(previous);
        if (undo.size() > HISTORY_LIMIT) {
            undo.removeLast();
        }
        redo.clear();
    }

    void zoomBy(float factor) {
        zoom = clampZoom(zoom * factor);
        changed();
    }

    void fit() {
        if (items.isEmpty()) {
            centerX = centerY = 0;
            zoom = 1;
        } else {
            RectF all = new RectF();
            for (BoardItem item : items) {
                resolved(item).bounds(itemBounds);
                all.union(itemBounds);
            }
            centerX = all.centerX();
            centerY = all.centerY();
            float availableWidth = Math.max(getWidth() / density - 64, 1);
            float availableHeight = Math.max(getHeight() / density - 64, 1);
            zoom = clampZoom(Math.min(2f, Math.min(availableWidth / all.width(),
                    availableHeight / all.height())));
        }
        changed();
    }

    void addNote(String text) {
        float x = centerX - BoardItem.NOTE_WIDTH / 2f;
        float y = centerY - 50;
        // Keep successive notes individually reachable.
        while (hasCardAt(BoardItem.Kind.NOTE, x, y)) {
            x += 24;
            y += 24;
        }
        clearSelection();
        addItem(BoardItem.note(x, y, text));
        selected = items.size() - 1;
        onInteraction.run();
    }

    private boolean hasCardAt(BoardItem.Kind kind, float x, float y) {
        for (BoardItem item : items) {
            if (item.kind == kind && item.x == x && item.y == y) {
                return true;
            }
        }
        return false;
    }

    BoardItem selectedItem() {
        return selected < 0 ? null : items.get(selected);
    }

    SelectionMode selectionMode() { return selectionMode; }

    void setSelectionMode(SelectionMode mode) {
        cancelGesture();
        if (mode != SelectionMode.SINGLE && selectedItem() != null) {
            selectedIds.add(selectedItem().id);
            selected = -1;
        }
        selectionMode = mode;
        if (mode == SelectionMode.SINGLE) promoteSingleSelection();
        invalidate();
        onInteraction.run();
    }

    private void promoteSingleSelection() {
        if (selectedIds.size() != 1) return;
        for (int i = 0; i < items.size(); i++) {
            BoardItem item = items.get(i);
            if (isSelected(item) && item.group.isEmpty()) {
                selectedIds.clear();
                selected = i;
                return;
            }
        }
    }

    boolean hasSelection() { return selected >= 0 || !selectedIds.isEmpty(); }

    private boolean isSelected(BoardItem item) { return selectedIds.contains(item.id); }

    private Set<String> currentSelection() {
        if (selected >= 0) return Collections.singleton(selectedItem().id);
        return selectedIds;
    }

    private List<BoardItem> selectionItems() {
        Set<String> ids = currentSelection();
        List<BoardItem> selection = new ArrayList<>();
        for (BoardItem item : items) {
            if (ids.contains(item.id)) selection.add(item);
        }
        return selection;
    }

    boolean canLockSelection() { return selectionItems().stream().anyMatch(item -> !item.locked); }

    boolean canUnlockSelection() { return selectionItems().stream().anyMatch(item -> item.locked); }

    void setSelectionLocked(boolean lock) {
        if (!(lock ? canLockSelection() : canUnlockSelection())) return;
        cancelGesture();
        Set<String> ids = currentSelection();
        record(new ArrayList<>(items));
        for (int i = 0; i < items.size(); i++) {
            BoardItem item = items.get(i);
            if (ids.contains(item.id)) items.set(i, item.withLock(lock));
        }
        changed();
    }

    private boolean isMovementLocked(BoardItem item) {
        return item.locked || lockedGroups.contains(item.group);
    }

    SelectionLayout selectionLayout() {
        return new SelectionLayout(selectionItems(), this::resolved, this::isMovementLocked);
    }

    boolean canArrangeSelection() {
        return selectedIds.size() >= 2 && selectionLayout().canApply(SelectionLayout.Action.LEFT);
    }

    void arrangeSelection(SelectionLayout.Action action) {
        cancelGesture();
        previewMovements(selectionLayout().offsets(action));
        commitSelectionMovement();
    }

    private void clearSelection() {
        selected = -1;
        selectedIds.clear();
    }

    boolean canGroupSelection() {
        if (selectedIds.size() < 2) return false;
        String group = null;
        for (BoardItem item : items) {
            if (!isSelected(item)) continue;
            if (item.group.isEmpty() || group != null && !group.equals(item.group)) return true;
            group = item.group;
        }
        return false;
    }

    boolean canUngroupSelection() {
        for (BoardItem item : items) {
            if (isSelected(item) && !item.group.isEmpty()) return true;
        }
        return false;
    }

    void groupSelection() {
        if (canGroupSelection()) setSelectionGroup(UUID.randomUUID().toString());
    }

    void ungroupSelection() {
        if (canUngroupSelection()) setSelectionGroup("");
    }

    private void setSelectionGroup(String group) {
        cancelGesture();
        record(new ArrayList<>(items));
        for (int i = 0; i < items.size(); i++) {
            BoardItem item = items.get(i);
            if (isSelected(item)) items.set(i, item.withGroup(group));
        }
        changed();
    }

    void deleteSelection() {
        if (!hasSelection()) return;
        cancelGesture();
        Set<String> removed = new HashSet<>(selectedIds);
        if (selected >= 0) removed.add(selectedItem().id);
        record(new ArrayList<>(items));
        items.removeIf(item -> removed.contains(item.id) || removed.contains(item.from) || removed.contains(item.to));
        removeEmptyGroups();
        clearSelection();
        changed();
    }

    private void removeEmptyGroups() {
        Map<String, Integer> sizes = new HashMap<>();
        for (BoardItem item : items) {
            if (!item.group.isEmpty()) sizes.merge(item.group, 1, Integer::sum);
        }
        for (int i = 0; i < items.size(); i++) {
            BoardItem item = items.get(i);
            if (!item.group.isEmpty() && sizes.get(item.group) == 1) items.set(i, item.withGroup(""));
        }
    }

    PointF documentDropPosition(float x, float y) {
        return new PointF(worldX(x), worldY(y));
    }

    void addDocument(String title, String source, PointF position) {
        float x = (position == null ? centerX : position.x) - BoardItem.DOCUMENT_WIDTH / 2f;
        float y = (position == null ? centerY : position.y) - BoardItem.DOCUMENT_HEIGHT / 2f;
        while (hasCardAt(BoardItem.Kind.MARKDOWN, x, y)) {
            x += 28;
            y += 28;
        }
        clearSelection();
        addItem(BoardItem.markdown(x, y, title, source));
        selected = items.size() - 1;
        onInteraction.run();
    }

    BoardClipboard clipboard() { return clipboard; }

    void restoreClipboard(BoardClipboard copy) { clipboard = copy; }

    void copyShape(BoardItem item) {
        if (item != null && item.isNode()) {
            clipboard = new BoardClipboard(Collections.singletonList(item),
                    Collections.singleton(item.id), node -> node);
        }
    }

    void copySelection() {
        if (hasSelection()) clipboard = selectionCopy();
    }

    private BoardClipboard selectionCopy() {
        return new BoardClipboard(items, currentSelection(), this::resolved);
    }

    void duplicateSelection() {
        if (!hasSelection()) return;
        BoardClipboard copy = selectionCopy();
        PointF position = copy.center();
        position.offset(24 / zoom, 24 / zoom);
        insertCopy(copy, position);
    }

    void pasteShape(PointF position) {
        if (clipboard != null) insertCopy(clipboard, position);
    }

    private void insertCopy(BoardClipboard copy, PointF position) {
        cancelGesture();
        List<BoardItem> pasted = copy.pasteAt(position);
        if (pasted.isEmpty()) return;
        record(new ArrayList<>(items));
        clearSelection();
        if (pasted.size() == 1 && selectionMode == SelectionMode.SINGLE) selected = items.size();
        else for (BoardItem item : pasted) selectedIds.add(item.id);
        items.addAll(pasted);
        changed();
    }

    void changeShape(BoardItem item, BoardItem.Kind replacement) {
        int index = items.indexOf(item);
        if (index < 0 || !item.isNode() || item.kind == replacement) return;
        record(new ArrayList<>(items));
        items.set(index, item.withShape(replacement));
        changed();
    }

    void editLabel(BoardItem item, String text) {
        int index = items.indexOf(item);
        if (index >= 0 && !item.text.equals(text)) {
            record(new ArrayList<>(items));
            items.set(index, item.withText(text));
            changed();
        }
    }

    private void rebuildNodes() {
        nodes.clear();
        lockedGroups.clear();
        connections.clear();
        jumps.clear();
        for (BoardItem item : items) {
            if (item.canConnect()) nodes.put(item.id, item);
            if (item.locked && !item.group.isEmpty()) lockedGroups.add(item.group);
        }
    }

    private BoardItem node(String id) {
        BoardItem groupMove = selectionPreview.get(id);
        if (groupMove != null) return groupMove;
        return moving != null && moving.canConnect() && moving.id.equals(id) ? moving : nodes.get(id);
    }

    private BoardItem displayItem(BoardItem item) {
        return selectionPreview.getOrDefault(item.id, item);
    }

    private BoardItem resolved(BoardItem item) {
        if (item.connector == null || item.from.isEmpty() && item.to.isEmpty()) return item;
        BoardItem first = node(item.from);
        BoardItem last = node(item.to);
        if (item == shape || item == moving || !selectionPreview.isEmpty()
                || moving != null && (first == moving || last == moving)) {
            return item.resolveArrow(first, last);
        }
        BoardItem cached = connections.get(item);
        if (cached == null) {
            cached = item.resolveArrow(first, last);
            connections.put(item, cached);
        }
        return cached;
    }

    void updateConnection(BoardItem old, Connector style, float thickness) {
        int index = items.indexOf(old);
        if (index < 0) return;
        record(new ArrayList<>(items));
        items.set(index, old.withConnector(style, thickness));
        changed();
    }

    boolean canInsertStep(BoardItem item) {
        if (item == null || item.connector == null || item.from.isEmpty() || item.to.isEmpty()) return false;
        ConnectorPath route = resolved(item).connectorPath;
        PointF midpoint = route.point(0.5f);
        if (near(midpoint, route.point(0), 63) || near(midpoint, route.point(1), 63)) return false;
        RectF space = new RectF(midpoint.x - 54, midpoint.y - 31, midpoint.x + 54, midpoint.y + 31);
        RectF other = new RectF();
        BoardItem first = node(item.from), last = node(item.to);
        if (first == null || last == null) return false;
        first.bounds(other);
        if (RectF.intersects(space, other)) return false;
        last.bounds(other);
        return !RectF.intersects(space, other);
    }

    void insertStep(BoardItem item, BoardItem.Kind kind) {
        int index = items.indexOf(item);
        if (index < 0 || !canInsertStep(item)) return;
        ConnectorPath route = resolved(item).connectorPath;
        PointF midpoint = route.point(0.5f);
        BoardItem step = BoardItem.shape(kind, midpoint.x - 50, midpoint.y - 27, 100, 54, 2).withIdentity();
        Connector style = item.connector.withBend(null);
        List<Connector.Label> before = new ArrayList<>();
        List<Connector.Label> after = new ArrayList<>();
        for (Connector.Label label : style.labels) {
            if (label.position <= 0.5f) before.add(new Connector.Label(label.text, label.position * 1.6f));
            else after.add(new Connector.Label(label.text, 0.2f + (label.position - 0.5f) * 1.6f));
        }
        BoardItem first = BoardItem.connection(route.point(0), midpoint, item.width, node(item.from), step,
                style.withPorts(style.fromPort, Connector.Port.AUTO).withLabels(before));
        BoardItem last = BoardItem.connection(midpoint, route.point(1), item.width, step, node(item.to),
                style.withPorts(Connector.Port.AUTO, style.toPort)
                        .withStyle(style.route, Connector.Head.NONE, style.toHead, style.dashed).withLabels(after));
        record(new ArrayList<>(items));
        items.set(index, identified(first));
        items.add(index + 1, identified(last));
        items.add(step);
        clearSelection();
        selected = items.size() - 1;
        changed();
    }

    private void addItem(BoardItem item) {
        record(new ArrayList<>(items));
        items.add(identified(item));
        changed();
    }

    private static BoardItem identified(BoardItem item) {
        return item.id.isEmpty() ? item.withIdentity() : item;
    }

    private void changed() {
        clearPortPreview();
        rebuildNodes();
        invalidate();
        onEdit.run();
    }

    private float scale() { return density * zoom; }
    private float worldX(float x) { return centerX + (x - getWidth() / 2f) / scale(); }
    private float worldY(float y) { return centerY + (y - getHeight() / 2f) / scale(); }

    PointF viewportPoint(PointF world) {
        return new PointF(getWidth() / 2f + (world.x - centerX) * scale(),
                getHeight() / 2f + (world.y - centerY) * scale());
    }

    private static float clampZoom(float zoom) {
        return Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoom));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        visible.set(worldX(0), worldY(0), worldX(getWidth()), worldY(getHeight()));
        canvas.save();
        canvas.translate(getWidth() / 2f, getHeight() / 2f);
        canvas.scale(scale(), scale());
        canvas.translate(-centerX, -centerY);
        drawGrid(canvas);
        int documentPreviews = 0;
        groupBounds.setEmpty();
        for (int index = 0; index < items.size(); index++) {
            BoardItem item = resolved(index == selected && moving != null ? moving : displayItem(items.get(index)));
            item.bounds(itemBounds);
            if (isSelected(item)) groupBounds.union(itemBounds);
            if (RectF.intersects(itemBounds, visible)) {
                Bitmap image = null;
                if (item.kind == BoardItem.Kind.MARKDOWN && zoom >= 0.4f && documentPreviews < 12) {
                    image = thumbnail.apply(item);
                    documentPreviews++;
                }
                item.draw(canvas, paint, image, connectionJumps(index, item));
                if ((index == selected && (item.connector == null || isMovementLocked(item))) || isSelected(item)) {
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(1.5f / zoom);
                    paint.setColor(0xff606060);
                    itemBounds.inset(-5 / zoom, -5 / zoom);
                    canvas.drawRect(itemBounds, paint);
                    if (isMovementLocked(item)) drawLock(canvas, itemBounds);
                }
            }
        }
        drawSelectionArea(canvas);
        if (shape != null) {
            resolved(shape).draw(canvas, paint);
        }
        if (hoverLink != null) {
            hoverLink.draw(canvas, paint);
            if (hoverStep != null) {
                if (hoverStroke == null) hoverStroke = new DashPathEffect(new float[]{7, 5}, 0);
                paint.setPathEffect(hoverStroke);
                hoverStep.draw(canvas, paint);
                paint.setPathEffect(null);
            }
        }
        if (snapTarget != null) {
            snapTarget.bounds(itemBounds);
            itemBounds.inset(-4 / zoom, -4 / zoom);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2 / zoom);
            paint.setColor(Color.BLACK);
            canvas.drawRect(itemBounds, paint);
            for (Connector.Port port : SIDES) drawHandle(canvas, portHandle(snapTarget, port), false);
        }
        BoardItem chosen = selectedItem();
        if (tool == Tool.SELECT && chosen != null && !isMovementLocked(chosen)) {
            drawHandles(canvas, resolved(moving == null ? chosen : moving));
        }
        if (gesture == Gesture.DRAW && !points.isEmpty()) {
            paint.setColor(Color.BLACK);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(penWidth);
            if (points.size() == 1) {
                canvas.drawPoint(startX, startY, paint);
            } else {
                canvas.drawPath(preview, paint);
            }
        }
        canvas.restore();
        if (minimapVisible) overview.draw(canvas, visible, items);
    }

    private List<ConnectorPath.Jump> connectionJumps(int index, BoardItem rendered) {
        if (!usesJumps(rendered)) return Collections.emptyList();
        if (moving == null && selectionPreview.isEmpty() && jumps.containsKey(rendered)) return jumps.get(rendered);
        List<ConnectorPath.Jump> crossings = new ArrayList<>();
        float radius = Math.max(6, rendered.width + 3);
        for (int other = 0; other < items.size(); other++) {
            BoardItem item = resolved(other == selected && moving != null ? moving : displayItem(items.get(other)));
            if (index == other || item.connector == null || item.connector.route == Connector.Route.CURVED
                    || other > index && usesJumps(item)) continue;
            rendered.connectorPath.collectJumps(item.connectorPath, radius, crossings);
        }
        crossings.sort(Comparator.comparingInt((ConnectorPath.Jump jump) -> jump.segment)
                .thenComparingDouble(jump -> jump.offset));
        if (moving == null && selectionPreview.isEmpty()) jumps.put(rendered, crossings);
        return crossings;
    }

    private static boolean usesJumps(BoardItem item) {
        return item.connector != null && item.connector.jumps && item.connector.route != Connector.Route.CURVED;
    }

    private void drawSelectionArea(Canvas canvas) {
        if (selectedIds.size() > 1 && !groupBounds.isEmpty()) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2 / zoom);
            paint.setColor(Color.BLACK);
            groupBounds.inset(-9 / zoom, -9 / zoom);
            canvas.drawRect(groupBounds, paint);
        }
        if (gesture != Gesture.AREA || !selectionDragged) return;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2 / zoom);
        paint.setColor(Color.BLACK);
        if (selectionMode == SelectionMode.RECTANGLE) {
            canvas.drawRect(Math.min(startX, selectionX), Math.min(startY, selectionY),
                    Math.max(startX, selectionX), Math.max(startY, selectionY), paint);
        } else {
            selectionOutline.reset();
            selectionOutline.moveTo(startX, startY);
            for (PointF point : selectionPoints) selectionOutline.lineTo(point.x, point.y);
            canvas.drawPath(selectionOutline, paint);
        }
    }

    private void drawLock(Canvas canvas, RectF bounds) {
        float size = 7 / zoom;
        float x = bounds.right;
        float y = bounds.top;
        paint.setColor(Color.WHITE);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawRect(x - size, y - size, x + size, y + size, paint);
        paint.setColor(Color.BLACK);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.1f / zoom);
        canvas.drawRoundRect(x - size / 2, y - size * 0.65f, x + size / 2, y + size / 2,
                size / 2, size / 2, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawRect(x - size * 0.7f, y, x + size * 0.7f, y + size * 0.75f, paint);
    }

    private void drawHandles(Canvas canvas, BoardItem item) {
        if (item.connector != null) {
            drawHandle(canvas, item.connectorPath.point(0), false);
            drawHandle(canvas, item.connectorPath.point(1), false);
            drawHandle(canvas, bendHandle(item), true);
        } else if (item.canConnect()) {
            for (Connector.Port port : SIDES) drawHandle(canvas, portHandle(item, port), false);
        }
    }

    private void drawHandle(Canvas canvas, PointF point, boolean bend) {
        float radius = (bend ? 4.5f : 5.5f) / zoom;
        paint.setColor(Color.WHITE);
        paint.setStyle(Paint.Style.FILL);
        if (bend) canvas.drawRect(point.x - radius, point.y - radius, point.x + radius, point.y + radius, paint);
        else canvas.drawCircle(point.x, point.y, radius, paint);
        paint.setColor(Color.BLACK);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.5f / zoom);
        if (bend) canvas.drawRect(point.x - radius, point.y - radius, point.x + radius, point.y + radius, paint);
        else canvas.drawCircle(point.x, point.y, radius, paint);
    }

    private PointF portHandle(BoardItem item, Connector.Port port) {
        PointF point = item.anchor(port, null);
        float offset = 11 / zoom;
        if (port == Connector.Port.TOP) point.y -= offset;
        if (port == Connector.Port.RIGHT) point.x += offset;
        if (port == Connector.Port.BOTTOM) point.y += offset;
        if (port == Connector.Port.LEFT) point.x -= offset;
        return point;
    }

    private PointF bendHandle(BoardItem resolved) {
        PointF point = resolved.connectorPath.bend();
        if (resolved.labelAt(point.x, point.y, 5 / zoom) >= 0) point.y -= 17 / zoom;
        return point;
    }

    private void drawGrid(Canvas canvas) {
        float step = 24;
        while (step * zoom < 16) {
            step *= 2;
        }
        paint.setColor(0xffbdbdbd);
        paint.setStyle(Paint.Style.FILL);
        float radius = 0.85f / zoom;
        for (float y = (float) Math.floor(visible.top / step) * step; y <= visible.bottom; y += step) {
            for (float x = (float) Math.floor(visible.left / step) * step; x <= visible.right; x += step) {
                canvas.drawCircle(x, y, radius, paint);
            }
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int index = event.getActionIndex();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (!usesNativeInput(event, index)) {
                    start(event, index);
                }
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                stopLongPress();
                lastShapeTap = null;
                if (gesture != Gesture.NONE && gesture != Gesture.MINIMAP && secondPointer < 0 && isFinger(event, index)) {
                    int first = event.findPointerIndex(pointer);
                    if (first >= 0 && isFinger(event, first)) {
                        beginPinch(event, first, index);
                    }
                }
                break;
            case MotionEvent.ACTION_MOVE:
                update(event);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                int lifted = event.getPointerId(index);
                if (gesture == Gesture.PINCH && (lifted == pointer || lifted == secondPointer)) {
                    int remaining = event.findPointerIndex(lifted == pointer ? secondPointer : pointer);
                    if (remaining >= 0) {
                        gesture = Gesture.PAN;
                        secondPointer = -1;
                        pointer = event.getPointerId(remaining);
                        lastX = event.getX(remaining);
                        lastY = event.getY(remaining);
                    } else {
                        finish();
                    }
                } else if (lifted == pointer) {
                    update(event);
                    finish();
                    if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                        performClick();
                    }
                }
                break;
            case MotionEvent.ACTION_CANCEL:
                cancelGesture();
                break;
            default:
                break;
        }
        return true;
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override
    public boolean onHoverEvent(MotionEvent event) {
        BoardItem chosen = selectedItem();
        Connector.Port port = Connector.Port.AUTO;
        if (event.getActionMasked() != MotionEvent.ACTION_HOVER_EXIT && gesture == Gesture.NONE
                && tool == Tool.SELECT && chosen != null && chosen.canConnect()
                && !isMovementLocked(chosen) && !isMinimapHit(event.getX(), event.getY())) {
            PointF point = new PointF(worldX(event.getX()), worldY(event.getY()));
            for (Connector.Port side : SIDES) {
                if (near(point, portHandle(chosen, side), 10 / zoom)) {
                    port = side;
                    break;
                }
            }
        }
        if (port != Connector.Port.AUTO) {
            if (hoverPort != port) {
                hoverPort = port;
                BoardItem target = nextInDirection(chosen, port);
                hoverStep = target == null ? nextShape(chosen, port) : null;
                if (target == null) target = hoverStep;
                Connector style = quickStyle(port).withStyle(Connector.Route.ELBOW,
                        Connector.Head.NONE, Connector.Head.ARROW, true);
                hoverLink = BoardItem.connection(chosen.center(), target.center(), penWidth, chosen,
                        target, style).resolveArrow(chosen, target);
                invalidate();
            }
            return true;
        }
        clearPortPreview();
        return super.onHoverEvent(event);
    }

    private void clearPortPreview() {
        if (hoverLink != null) {
            hoverLink = null;
            hoverStep = null;
            hoverPort = Connector.Port.AUTO;
            invalidate();
        }
    }

    private boolean usesNativeInput(MotionEvent event, int index) {
        return !isMinimapHit(event.getX(index), event.getY(index)) && nativeStylus && event.getToolType(index) == MotionEvent.TOOL_TYPE_STYLUS
                && (event.getButtonState() & MotionEvent.BUTTON_STYLUS_PRIMARY) == 0;
    }

    private static boolean isFinger(MotionEvent event, int index) {
        return event.getToolType(index) == MotionEvent.TOOL_TYPE_FINGER;
    }

    private void start(MotionEvent event, int index) {
        clearPortPreview();
        pointer = event.getPointerId(index);
        lastX = event.getX(index);
        lastY = event.getY(index);
        startX = worldX(lastX);
        startY = worldY(lastY);
        boolean eraser = event.getToolType(index) == MotionEvent.TOOL_TYPE_ERASER
                || (event.getButtonState() & MotionEvent.BUTTON_STYLUS_PRIMARY) != 0;
        if (isMinimapHit(lastX, lastY)) {
            gesture = Gesture.MINIMAP;
            jumpOnMinimap(lastX, lastY);
        } else if (tool == Tool.HAND || (booxDevice && isFinger(event, index) && tool != Tool.SELECT)) {
            gesture = Gesture.PAN;
        } else if (eraser || tool == Tool.ERASER) {
            gesture = Gesture.ERASE;
            erase(startX, startY);
        } else if (tool == Tool.SELECT) {
            startSelection();
            BoardItem chosen = selectedItem();
            boolean blank = gesture == Gesture.PAN || gesture == Gesture.AREA && toggleIndex < 0;
            if (blank || selectionMode == SelectionMode.SINGLE && gesture == Gesture.MOVE
                    && chosen != null && chosen.isNode()) {
                pressPosition = new PointF(lastX, lastY);
                pendingLongPress = true;
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
            }
        } else if (tool == Tool.PEN) {
            gesture = Gesture.DRAW;
            points.add(new PointF(startX, startY));
            preview.moveTo(startX, startY);
        } else {
            gesture = Gesture.SHAPE;
            if (tool == Tool.ARROW || tool == Tool.LINE) {
                arrowStart = findNode(startX, startY, 16 / zoom);
                if (arrowStart != null) startPort = nearbyPort(arrowStart, new PointF(startX, startY));
            }
        }
        if (!pendingLongPress) lastShapeTap = null;
        onInteraction.run();
        invalidate();
    }

    private void openContextActions() {
        if (!pendingLongPress) return;
        BoardItem item = gesture == Gesture.MOVE ? selectedItem() : null;
        PointF position = new PointF(startX, startY);
        clearPreview(false);
        resetGesture();
        lastShapeTap = null;
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        showContextActions.accept(item, position);
    }

    private void stopLongPress() {
        if (!pendingLongPress) return;
        pendingLongPress = false;
        removeCallbacks(longPress);
    }

    private void tapShape(BoardItem item, PointF position) {
        long now = SystemClock.uptimeMillis();
        if (lastShapeTap == item && now - lastShapeTapTime <= ViewConfiguration.getDoubleTapTimeout()
                && near(position, lastShapeTapPosition, doubleTapSlop)) {
            lastShapeTap = null;
            editShape.accept(item);
        } else {
            lastShapeTap = item;
            lastShapeTapTime = now;
            lastShapeTapPosition = position;
        }
    }

    private void startSelection() {
        PointF point = new PointF(startX, startY);
        if (selectionMode != SelectionMode.SINGLE) {
            startMultipleSelection();
            return;
        }
        BoardItem chosen = selectedItem();
        if (chosen != null && !isMovementLocked(chosen)) {
            if (chosen.connector != null) {
                BoardItem geometry = resolved(chosen);
                boolean nearStart = near(point, geometry.connectorPath.point(0), 10 / zoom);
                if (nearStart || near(point, geometry.connectorPath.point(1), 10 / zoom)) {
                    startEndpoint = nearStart;
                    gesture = Gesture.ENDPOINT;
                    return;
                }
                if (near(point, bendHandle(geometry), 8 / zoom)) {
                    gesture = Gesture.BEND;
                    return;
                }
                draggedLabel = geometry.labelAt(startX, startY, 4 / zoom);
                if (draggedLabel >= 0) {
                    gesture = Gesture.LABEL;
                    return;
                }
            } else if (chosen.canConnect()) {
                for (Connector.Port port : SIDES) {
                    if (near(point, portHandle(chosen, port), 10 / zoom)) {
                        gesture = Gesture.CONNECT;
                        arrowStart = chosen;
                        startPort = port;
                        return;
                    }
                }
            }
        }
        int index = findItem(startX, startY, 12 / zoom);
        if (index >= 0 && isSelected(items.get(index))) {
            gesture = Gesture.MOVE_SELECTION;
            return;
        }
        selectSingleOrGroup(index);
        gesture = !selectedIds.isEmpty() ? Gesture.MOVE_SELECTION
                : selected >= 0 ? Gesture.MOVE : Gesture.PAN;
    }

    private void selectSingleOrGroup(int index) {
        clearSelection();
        if (index >= 0 && !items.get(index).group.isEmpty()) addToSelection(items.get(index));
        else selected = index;
    }

    private void startMultipleSelection() {
        toggleIndex = findItem(startX, startY, 12 / zoom);
        if (selectionMode == SelectionMode.TOGGLE) {
            gesture = toggleIndex >= 0 ? Gesture.TOGGLE : Gesture.PAN;
        } else if (toggleIndex >= 0 && isSelected(items.get(toggleIndex))) {
            gesture = Gesture.MOVE_SELECTION;
        } else {
            gesture = Gesture.AREA;
            selectionX = startX;
            selectionY = startY;
            selectionPoints.add(new PointF(startX, startY));
        }
    }

    private void addToSelection(BoardItem item) {
        selectedIds.add(item.id);
        if (item.group.isEmpty()) return;
        for (BoardItem other : items) {
            if (item.group.equals(other.group)) selectedIds.add(other.id);
        }
    }

    private void toggleSelection(BoardItem item) {
        if (!isSelected(item)) {
            addToSelection(item);
        } else if (item.group.isEmpty()) {
            selectedIds.remove(item.id);
        } else {
            for (BoardItem other : items) {
                if (item.group.equals(other.group)) selectedIds.remove(other.id);
            }
        }
    }

    private static boolean near(PointF a, PointF b, float radius) {
        float dx = a.x - b.x;
        float dy = a.y - b.y;
        return dx * dx + dy * dy <= radius * radius;
    }

    private Connector.Port nearbyPort(BoardItem item, PointF point) {
        for (Connector.Port port : SIDES) {
            if (near(item.anchor(port, null), point, 10 / zoom)
                    || near(portHandle(item, port), point, 9 / zoom)) return port;
        }
        return Connector.Port.AUTO;
    }

    private int findItem(float x, float y, float radius) {
        for (int i = items.size() - 1; i >= 0; i--) {
            BoardItem item = resolved(items.get(i));
            if (item.hit(x, y, radius) || tool == Tool.SELECT && item.containsNode(x, y, 0)) {
                return i;
            }
        }
        return -1;
    }

    private BoardItem findNode(float x, float y, float radius) {
        PointF point = new PointF(x, y);
        for (int i = items.size() - 1; i >= 0; i--) {
            BoardItem item = items.get(i);
            if (item.containsNode(x, y, radius)) return item;
            if (item.canConnect()) {
                for (Connector.Port port : SIDES) {
                    if (near(point, portHandle(item, port), 9 / zoom)) return item;
                }
            }
        }
        return null;
    }

    private void beginPinch(MotionEvent event, int first, int second) {
        clearPreview(true);
        secondPointer = event.getPointerId(second);
        gesture = Gesture.PINCH;
        lastX = (event.getX(first) + event.getX(second)) / 2;
        lastY = (event.getY(first) + event.getY(second)) / 2;
        lastSpan = span(event, first, second);
        onInteraction.run();
        invalidate();
    }

    private static float span(MotionEvent event, int first, int second) {
        return Math.max(1, (float) Math.hypot(event.getX(first) - event.getX(second),
                event.getY(first) - event.getY(second)));
    }

    private void update(MotionEvent event) {
        int index = event.findPointerIndex(pointer);
        if (index < 0) {
            return;
        }
        float x = event.getX(index);
        float y = event.getY(index);
        if (pendingLongPress && !near(pressPosition, new PointF(x, y), touchSlop)) {
            stopLongPress();
            lastShapeTap = null;
        }
        // A held finger or small stylus jitter must not start moving the board or the shape.
        if (pendingLongPress) return;
        float wx = worldX(x), wy = worldY(y);
        if (!selectionDragged && Math.hypot(x - lastX, y - lastY) > touchSlop) selectionDragged = true;
        switch (gesture) {
            case TOGGLE:
            case MOVE_SELECTION:
                if (selectionDragged && (gesture == Gesture.MOVE_SELECTION
                        || toggleIndex >= 0 && isSelected(items.get(toggleIndex)))) {
                    gesture = Gesture.MOVE_SELECTION;
                    previewSelectionMove(wx - startX, wy - startY);
                }
                break;
            case AREA:
                selectionX = wx;
                selectionY = wy;
                PointF last = selectionPoints.get(selectionPoints.size() - 1);
                PointF current = new PointF(wx, wy);
                if (selectionMode == SelectionMode.LASSO && !near(current, last, 2 / zoom)) {
                    selectionPoints.add(current);
                }
                break;
            case MINIMAP:
                jumpOnMinimap(x, y);
                break;
            case PAN:
                panAndZoom(x, y, zoom);
                break;
            case PINCH:
                int second = event.findPointerIndex(secondPointer);
                if (second >= 0) {
                    float span = span(event, index, second);
                    panAndZoom((x + event.getX(second)) / 2, (y + event.getY(second)) / 2,
                            clampZoom(zoom * span / lastSpan));
                    lastSpan = span;
                }
                break;
            case DRAW:
                for (int history = 0; history < event.getHistorySize(); history++) {
                    extend(worldX(event.getHistoricalX(index, history)),
                            worldY(event.getHistoricalY(index, history)));
                }
                extend(worldX(x), worldY(y));
                break;
            case SHAPE:
                updateShape(worldX(x) - startX, worldY(y) - startY);
                break;
            case CONNECT:
                previewConnection(worldX(x), worldY(y), true);
                break;
            case ENDPOINT:
            case BEND:
            case LABEL:
                updateConnectionGesture(worldX(x), worldY(y));
                break;
            case ERASE:
                for (int history = 0; history < event.getHistorySize(); history++) {
                    erase(worldX(event.getHistoricalX(index, history)),
                            worldY(event.getHistoricalY(index, history)));
                }
                erase(worldX(x), worldY(y));
                break;
            case MOVE:
                float dx = worldX(x) - startX;
                float dy = worldY(y) - startY;
                BoardItem item = items.get(selected);
                if (!isMovementLocked(item) && (moving != null || Math.hypot(dx, dy) * zoom >= 5)) {
                    if (item.from.isEmpty() || item.to.isEmpty()) {
                        moving = item.moved(dx, dy);
                    }
                }
                break;
            default:
                break;
        }
        invalidate();
    }

    private void previewSelectionMove(float dx, float dy) {
        Map<String, PointF> offsets = new HashMap<>();
        if (dx != 0 || dy != 0) {
            PointF offset = new PointF(dx, dy);
            for (BoardItem item : items) {
                if (isSelected(item) && !isMovementLocked(item)) offsets.put(item.id, offset);
            }
        }
        previewMovements(offsets);
    }

    private void previewMovements(Map<String, PointF> offsets) {
        selectionPreview.clear();
        if (offsets.isEmpty()) return;
        for (BoardItem item : items) {
            if (isMovementLocked(item)) continue;
            PointF offset = offsets.get(item.id);
            if (offset == null && item.isAttachedConnector()) {
                PointF from = offsets.get(item.from);
                if (from != null && from.equals(offsets.get(item.to))) offset = from;
            }
            if (offset != null) selectionPreview.put(item.id, item.moved(offset.x, offset.y));
        }
    }

    private void commitSelectionMovement() {
        if (selectionPreview.isEmpty()) return;
        record(new ArrayList<>(items));
        for (int i = 0; i < items.size(); i++) items.set(i, displayItem(items.get(i)));
        selectionPreview.clear();
        changed();
    }

    private void finishAreaSelection() {
        clearSelection();
        if (!selectionDragged) {
            if (toggleIndex >= 0) addToSelection(items.get(toggleIndex));
            return;
        }
        SelectionArea area;
        if (selectionMode == SelectionMode.LASSO) {
            if (selectionPoints.size() < 3) return;
            area = new SelectionArea(selectionPoints);
        } else {
            area = SelectionArea.rectangle(startX, startY, selectionX, selectionY);
        }
        for (BoardItem item : items) {
            BoardItem geometry = resolved(item);
            geometry.bounds(itemBounds);
            if (geometry.intersects(area, itemBounds)) addToSelection(item);
        }
    }

    private void jumpOnMinimap(float x, float y) {
        PointF point = overview.worldAt(x, y);
        if (centerX != point.x || centerY != point.y) {
            centerX = point.x;
            centerY = point.y;
            viewportChanged = true;
        }
    }

    private void panAndZoom(float nextX, float nextY, float nextZoom) {
        if (lastX == nextX && lastY == nextY && zoom == nextZoom) {
            return;
        }
        float anchorX = worldX(lastX);
        float anchorY = worldY(lastY);
        zoom = nextZoom;
        centerX = anchorX - (nextX - getWidth() / 2f) / scale();
        centerY = anchorY - (nextY - getHeight() / 2f) / scale();
        lastX = nextX;
        lastY = nextY;
        viewportChanged = true;
    }

    private void extend(float x, float y) {
        PointF last = points.get(points.size() - 1);
        if (last.x != x || last.y != y) {
            points.add(new PointF(x, y));
            preview.lineTo(x, y);
        }
    }

    private void updateConnectionGesture(float x, float y) {
        BoardItem chosen = selectedItem();
        if (moving == null && near(new PointF(x, y), new PointF(startX, startY), 4 / zoom)) return;
        PointF point = new PointF(x, y);
        BoardItem geometry = resolved(chosen);
        if (gesture == Gesture.ENDPOINT) {
            snapTarget = findNode(x, y, 16 / zoom);
            if (snapTarget != null && snapTarget.id.equals(startEndpoint ? chosen.to : chosen.from)) snapTarget = null;
            Connector.Port side = snapTarget == null ? Connector.Port.AUTO : nearbyPort(snapTarget, point);
            moving = chosen.withEndpoint(startEndpoint, point, snapTarget, side);
        } else if (gesture == Gesture.BEND) {
            PointF visibleHandle = bendHandle(geometry);
            PointF bend = geometry.connectorPath.bend();
            point.offset(bend.x - visibleHandle.x, bend.y - visibleHandle.y);
            moving = chosen.withConnector(chosen.connector.withBend(point), chosen.width);
        } else {
            Connector.Label label = chosen.connector.labels.get(draggedLabel);
            float position = geometry.connectorPath.fractionNear(x, y);
            moving = chosen.withConnector(chosen.connector.withLabel(draggedLabel, label.text, position), chosen.width);
        }
    }

    private void previewConnection(float x, float y, boolean arrow) {
        PointF start = new PointF(startX, startY);
        PointF end = new PointF(x, y);
        if (near(start, end, 4 / zoom)) {
            shape = null;
            snapTarget = null;
            return;
        }
        snapTarget = findNode(x, y, 16 / zoom);
        if (snapTarget != null && snapTarget == arrowStart) {
            shape = null;
            return;
        }
        Connector.Port endPort = snapTarget == null ? Connector.Port.AUTO : nearbyPort(snapTarget, end);
        Connector style = Connector.legacy(arrow, "").withPorts(startPort, endPort);
        if (gesture == Gesture.CONNECT) style = style.withStyle(Connector.Route.ELBOW,
                style.fromHead, style.toHead, style.dashed);
        shape = BoardItem.connection(start, end, penWidth, arrowStart, snapTarget, style);
    }

    private static float sideX(Connector.Port side) {
        return side == Connector.Port.RIGHT ? 1 : side == Connector.Port.LEFT ? -1 : 0;
    }

    private static float sideY(Connector.Port side) {
        return side == Connector.Port.BOTTOM ? 1 : side == Connector.Port.TOP ? -1 : 0;
    }

    private BoardItem nextInDirection(BoardItem source, Connector.Port side) {
        PointF start = source.center();
        float directionX = sideX(side);
        float directionY = sideY(side);
        BoardItem nearest = null;
        float best = 270 / zoom;
        for (BoardItem item : items) {
            if (item == source || !item.canConnect()) continue;
            PointF center = item.center();
            float dx = center.x - start.x;
            float dy = center.y - start.y;
            float forward = dx * directionX + dy * directionY;
            float sideways = Math.abs(dx * directionY - dy * directionX);
            float distance = forward + sideways * 2;
            if (forward > 0 && sideways < 45 / zoom && distance < best) {
                nearest = item;
                best = distance;
            }
        }
        return nearest;
    }

    private BoardItem nextShape(BoardItem source, Connector.Port side) {
        PointF start = source.center();
        RectF size = new RectF();
        source.bounds(size);
        BoardItem.Kind kind = source.isNode() ? source.kind : BoardItem.Kind.RECTANGLE;
        float nodeWidth = source.isNode() ? Math.max(60, Math.abs(source.endX)) : 100;
        float nodeHeight = source.isNode() ? Math.max(40, Math.abs(source.endY)) : 56;
        float x = start.x + sideX(side) * (size.width() / 2 + nodeWidth / 2 + 50);
        float y = start.y + sideY(side) * (size.height() / 2 + nodeHeight / 2 + 50);
        return BoardItem.shape(kind, x - nodeWidth / 2, y - nodeHeight / 2, nodeWidth, nodeHeight,
                source.isNode() ? source.width : 2);
    }

    private static Connector quickStyle(Connector.Port port) {
        return Connector.legacy(true, "").withPorts(port, Connector.Port.AUTO)
                .withStyle(Connector.Route.ELBOW, Connector.Head.NONE, Connector.Head.ARROW, false);
    }

    private void quickConnect() {
        BoardItem nearest = nextInDirection(arrowStart, startPort);
        record(new ArrayList<>(items));
        if (nearest == null) {
            nearest = nextShape(arrowStart, startPort).withIdentity();
            items.add(nearest);
        }
        items.add(identified(BoardItem.connection(arrowStart.center(), nearest.center(), penWidth,
                arrowStart, nearest, quickStyle(startPort))));
        selectSingleOrGroup(items.indexOf(nearest));
        changed();
    }

    private void updateShape(float dx, float dy) {
        if (Math.hypot(dx, dy) * zoom < 4) {
            shape = null;
            return;
        }
        switch (tool) {
            case ARROW:
            case LINE:
                previewConnection(startX + dx, startY + dy, tool == Tool.ARROW);
                break;
            case RECTANGLE: shape = BoardItem.shape(BoardItem.Kind.RECTANGLE, startX, startY, dx, dy, penWidth); break;
            case ELLIPSE: shape = BoardItem.shape(BoardItem.Kind.ELLIPSE, startX, startY, dx, dy, penWidth); break;
            case DIAMOND: shape = BoardItem.shape(BoardItem.Kind.DIAMOND, startX, startY, dx, dy, penWidth); break;
            default: break;
        }
    }

    private void erase(float x, float y) {
        int hit = findItem(x, y, 12 / zoom);
        if (hit >= 0) {
            if (beforeErase == null) {
                beforeErase = new ArrayList<>(items);
            }
            removeItem(items.get(hit));
            clearSelection();
        }
    }

    private void removeItem(BoardItem item) {
        items.remove(item);
        connections.clear();
        jumps.clear();
        if (item.canConnect()) {
            items.removeIf(other -> item.id.equals(other.from) || item.id.equals(other.to));
            nodes.remove(item.id);
        }
    }

    private void finish() {
        BoardItem tapped = gesture == Gesture.MOVE && moving == null && !selectionDragged ? selectedItem() : null;
        boolean shapeTap = pendingLongPress && tapped != null && tapped.isNode();
        PointF tapPosition = pressPosition;
        if (gesture == Gesture.TOGGLE && !selectionDragged && toggleIndex >= 0) {
            toggleSelection(items.get(toggleIndex));
        } else if (gesture == Gesture.AREA) {
            finishAreaSelection();
        } else if (!selectionPreview.isEmpty()) {
            commitSelectionMovement();
        } else if (gesture == Gesture.DRAW) {
            addItem(BoardItem.ink(points, penWidth));
        } else if ((gesture == Gesture.SHAPE || gesture == Gesture.CONNECT) && shape != null) {
            if (gesture == Gesture.CONNECT) selected = items.size();
            addItem(shape.isNode() ? shape.withIdentity() : shape);
        } else if (gesture == Gesture.CONNECT && snapTarget == null) {
            quickConnect();
        } else if (beforeErase != null) {
            record(beforeErase);
            removeEmptyGroups();
            changed();
        } else if (moving != null) {
            record(new ArrayList<>(items));
            items.set(selected, moving);
            changed();
        } else if (gesture == Gesture.BEND) {
            tapBend();
        } else if (viewportChanged) {
            changed();
        }
        clearPreview(false);
        resetGesture();
        if (shapeTap) tapShape(tapped, tapPosition);
        else {
            lastShapeTap = null;
            if (tapped != null && tapped.kind == BoardItem.Kind.MARKDOWN) openDocument.accept(tapped);
        }
    }

    private void tapBend() {
        BoardItem item = selectedItem();
        long now = SystemClock.uptimeMillis();
        if (item != null && item == lastBendTap && item.connector.hasBend
                && now - lastBendTapTime <= ViewConfiguration.getDoubleTapTimeout()) {
            updateConnection(item, item.connector.withBend(null), item.width);
            lastBendTap = null;
        } else {
            lastBendTap = item;
            lastBendTapTime = now;
        }
    }

    void cancelGesture() {
        lastShapeTap = null;
        if (gesture == Gesture.NONE) {
            return;
        }
        clearPreview(true);
        if (viewportChanged) {
            changed();
        }
        resetGesture();
    }

    private void clearPreview(boolean restoreErased) {
        if (restoreErased && beforeErase != null) {
            items.clear();
            items.addAll(beforeErase);
            rebuildNodes();
        }
        beforeErase = null;
        shape = null;
        arrowStart = null;
        snapTarget = null;
        startPort = Connector.Port.AUTO;
        draggedLabel = -1;
        moving = null;
        selectionPreview.clear();
        selectionPoints.clear();
        selectionDragged = false;
        toggleIndex = -1;
        points.clear();
        preview.reset();
    }

    private void resetGesture() {
        stopLongPress();
        if (gesture == Gesture.MINIMAP) overview.endDrag();
        pointer = secondPointer = -1;
        viewportChanged = false;
        gesture = Gesture.NONE;
        onInteraction.run();
        invalidate();
    }

    void replayStylus(List<MotionEvent> events) {
        for (MotionEvent event : events) {
            onTouchEvent(event);
        }
    }

    Rect commitBooxStroke(List<PointF> screenPoints, boolean erasing) {
        if (screenPoints.isEmpty() || !wantsNativePen()) {
            return null;
        }
        ArrayList<PointF> worldPoints = new ArrayList<>(screenPoints.size());
        for (PointF point : screenPoints) {
            worldPoints.add(new PointF(worldX(point.x), worldY(point.y)));
        }
        if (!erasing) {
            addItem(BoardItem.ink(worldPoints, penWidth));
            return null;
        }

        ArrayList<BoardItem> previous = new ArrayList<>(items);
        RectF dirty = new RectF();
        Set<BoardItem> erased = new HashSet<>();
        Set<String> erasedNodes = new HashSet<>();
        for (BoardItem item : items) {
            BoardItem geometry = resolved(item);
            for (PointF point : worldPoints) {
                if (geometry.hit(point.x, point.y, 12 / zoom)) {
                    erased.add(item);
                    if (item.canConnect()) erasedNodes.add(item.id);
                    break;
                }
            }
        }
        items.removeIf(item -> {
            if (!erased.contains(item) && !erasedNodes.contains(item.from)
                    && !erasedNodes.contains(item.to)) return false;
            resolved(item).bounds(itemBounds);
            dirty.union(itemBounds);
            return true;
        });
        if (dirty.isEmpty()) {
            return null;
        }
        removeEmptyGroups();
        clearSelection();
        record(previous);
        changed();
        float left = (dirty.left - centerX) * scale() + getWidth() / 2f;
        float top = (dirty.top - centerY) * scale() + getHeight() / 2f;
        RectF pixels = new RectF(left, top, left + dirty.width() * scale(), top + dirty.height() * scale());
        pixels.inset(-2, -2);
        Rect region = new Rect();
        pixels.roundOut(region);
        return region;
    }
}
