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
import android.graphics.RenderNode;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.InputDevice;
import android.view.View;
import android.view.ViewConfiguration;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.ListIterator;
import java.util.UUID;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.List;

final class BoardView extends View {
    enum Tool { SELECT, HAND, PEN, RECTANGLE, ELLIPSE, LINE, ERASER, DIAMOND, ARROW, DIAGRAM_SHAPE,
        FRAME, HIGHLIGHTER }
    enum SelectionMode { SINGLE, TOGGLE, RECTANGLE, LASSO }
    enum GridMode { DOTS, LINES, NONE }
    private enum Gesture { NONE, PAN, PINCH, DRAW, SHAPE, ERASE, MOVE, MINIMAP, CONNECT, ENDPOINT, BEND, LABEL,
        TOGGLE, AREA, MOVE_SELECTION, RESIZE, ROTATE, PLACE }

    private static final float MIN_ZOOM = 0.025f;
    private static final float MAX_ZOOM = 8f;
    private static final float GRID_STEP = 24;
    private static final float MIN_FRAME_SIZE = 48;
    private static final int HISTORY_LIMIT = 40;
    private static final int INDIVIDUAL_SELECTION_OUTLINES = 100;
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
    private final Map<String, BoardItem> itemsById = new HashMap<>();
    private final Map<String, Integer> itemPositions = new HashMap<>();
    private final Map<String, List<BoardItem>> groups = new HashMap<>();
    private final BoardSpatialIndex spatialIndex = new BoardSpatialIndex();
    private final BitSet drawCandidates = new BitSet();
    private final BitSet cacheCandidates = new BitSet();
    private final RenderNode boardDrawing = new RenderNode("Inkboard overview");
    private final RectF drawingBounds = new RectF();
    private float drawingScale;
    private final BitSet translatedCandidates = new BitSet();
    private final BitSet queryCandidates = new BitSet();
    private final BitSet jumpCandidates = new BitSet();
    private final RectF queryBounds = new RectF();
    private final RectF jumpBounds = new RectF();
    private boolean indexDirty = true;
    private final Map<String, BoardItem> nodes = new HashMap<>();
    private final Set<String> lockedGroups = new HashSet<>();
    private final Map<BoardItem, BoardItem> connections = new IdentityHashMap<>();
    private final Map<BoardItem, List<ConnectorPath.Jump>> jumps = new IdentityHashMap<>();
    private final Map<BoardItem, List<BoardItem>> frameMembers = new IdentityHashMap<>();
    private final ArrayList<BoardItem> items;
    private final ArrayList<BoardItem> visibleItems = new ArrayList<>();
    private final ArrayList<BoardStore.Layer> layers;
    private final Map<String, BoardStore.Layer> layersById = new HashMap<>();
    private final ArrayDeque<EditState> undo = new ArrayDeque<>();
    private final ArrayDeque<EditState> redo = new ArrayDeque<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF itemBounds = new RectF();
    private final RectF visible = new RectF();
    private final Path preview = new Path();
    private final Path selectionOutline = new Path();
    private final RectF groupBounds = new RectF();
    private final RectF committedSelectionBounds = new RectF();
    private boolean selectionBoundsDirty = true;
    private final RectF snapBounds = new RectF();
    private final RectF snapCandidate = new RectF();
    private final BoardSnap alignment = new BoardSnap();
    private final Set<String> selectedIds = new LinkedHashSet<>();
    private final Map<String, BoardItem> selectionPreview = new HashMap<>();
    private SelectionDrag selectionDrag;
    private final ArrayList<PointF> selectionPoints = new ArrayList<>();
    private final ArrayList<PointF> points = new ArrayList<>();

    private Tool tool = Tool.PEN;
    private BoardItem.Kind diagramShape = BoardItem.Kind.ROUNDED_RECTANGLE;
    private SelectionMode selectionMode = SelectionMode.SINGLE;
    private boolean selectionDragged;
    private int toggleIndex = -1;
    private float selectionX, selectionY;
    private Gesture gesture = Gesture.NONE;
    private float centerX, centerY, zoom;
    private float startX, startY, lastX, lastY, lastSpan;
    private float penWidth = 3f;
    private int penColor = Color.BLACK;
    private int pointer = -1, secondPointer = -1, selected = -1;
    private boolean nativeStylus;
    private boolean nativeStrokeActive;
    private boolean stylusSeen;
    private boolean minimapVisible;
    private boolean snappingEnabled = true;
    private boolean gridSnapping;
    private GridMode gridMode = GridMode.DOTS;
    private int boardBackground;
    private String activeLayer = "";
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
    private Consumer<PointF> placement;
    private int resizeHandle;

    private static final class SelectionDrag {
        final Set<String> moved = new HashSet<>();
        final Set<String> translated = new HashSet<>();
        final BitSet rerouted = new BitSet();
        final Set<String> snapExclusions;
        final RectF snapBounds = new RectF();
        final RectF fixedBounds = new RectF();
        final RectF translatedBounds = new RectF();
        float dx, dy;

        SelectionDrag(Set<String> snapExclusions) {
            this.snapExclusions = snapExclusions;
        }

        boolean active() { return dx != 0 || dy != 0; }

        BoardItem display(BoardItem item) {
            return item != null && active() && moved.contains(item.id) ? item.moved(dx, dy) : item;
        }
    }

    private final class EditState {
        final ArrayList<BoardItem> items;
        final ArrayList<BoardStore.Layer> layers = new ArrayList<>(BoardView.this.layers);
        final int background = boardBackground;

        EditState(ArrayList<BoardItem> items) {
            this.items = items;
        }
    }

    BoardView(Context context, BoardStore.State state, boolean booxDevice,
              Runnable onEdit, Runnable onInteraction, Consumer<BoardItem> openDocument,
              Function<BoardItem, Bitmap> thumbnail, Consumer<BoardItem> editShape,
              BiConsumer<BoardItem, PointF> showContextActions) {
        super(context);
        this.booxDevice = booxDevice;
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice device = InputDevice.getDevice(id);
            if (device != null && device.supportsSource(InputDevice.SOURCE_STYLUS)) {
                stylusSeen = true;
                break;
            }
        }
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
        overview = new BoardOverview(density, this::settled);
        items = new ArrayList<>(state.items.size());
        for (BoardItem item : state.items) items.add(identified(item));
        layers = new ArrayList<>(state.layers);
        boardBackground = state.backgroundColor;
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
        placement = null;
        lastShapeTap = null;
        clearPortPreview();
        tool = next;
        selectionMode = SelectionMode.SINGLE;
        if (tool == Tool.SELECT) promoteSingleSelection();
        else clearSelection();
        invalidate();
    }

    void setDiagramShape(BoardItem.Kind kind) {
        diagramShape = kind;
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
        boardDrawing.discardDisplayList();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopLongPress();
        lastShapeTap = null;
        boardDrawing.discardDisplayList();
        super.onDetachedFromWindow();
    }

    void setPenStyle(float width, int color) {
        penWidth = width;
        penColor = color;
    }

    boolean snappingEnabled() { return snappingEnabled; }

    void setSnappingEnabled(boolean enabled) {
        snappingEnabled = enabled;
        alignment.clear();
        invalidate();
    }

    int getPenColor() { return penColor; }
    float getPenWidthPx() { return penWidth * scale(); }
    boolean wantsNativePen() { return tool == Tool.PEN && gesture == Gesture.NONE; }
    void setNativeStylus(boolean enabled) {
        nativeStylus = enabled;
        if (!enabled) nativeStrokeActive = false;
    }
    void setNativeStrokeActive(boolean active) { nativeStrokeActive = active; }
    boolean canUndo() { return !undo.isEmpty(); }
    boolean canRedo() { return !redo.isEmpty(); }
    int zoomPercent() { return Math.round(zoom * 100); }

    BoardStore.State snapshot() {
        return new BoardStore.State(items, centerX, centerY, zoom, layers, boardBackground);
    }

    void undo() { restore(undo, redo); }
    void redo() { restore(redo, undo); }

    private void restore(ArrayDeque<EditState> from, ArrayDeque<EditState> to) {
        cancelGesture();
        if (from.isEmpty()) {
            return;
        }
        to.push(new EditState(new ArrayList<>(items)));
        EditState previous = from.pop();
        items.clear();
        items.addAll(previous.items);
        layers.clear();
        layers.addAll(previous.layers);
        boardBackground = previous.background;
        clearSelection();
        changed();
    }

    private void record(ArrayList<BoardItem> previous) {
        undo.push(new EditState(previous));
        if (undo.size() > HISTORY_LIMIT) {
            undo.removeLast();
        }
        redo.clear();
    }

    void zoomBy(float factor) {
        zoom = clampZoom(zoom * factor);
        viewportUpdated();
    }

    void fit() {
        if (visibleItems.isEmpty()) {
            centerX = centerY = 0;
            zoom = 1;
        } else {
            RectF all = new RectF();
            spatial().extent(all);
            focusBounds(all);
        }
        viewportUpdated();
    }

    private void focusBounds(RectF bounds) {
        centerX = bounds.centerX();
        centerY = bounds.centerY();
        float availableWidth = Math.max(getWidth() / density - 64, 1);
        float availableHeight = Math.max(getHeight() / density - 64, 1);
        zoom = clampZoom(Math.min(2f, Math.min(availableWidth / bounds.width(),
                availableHeight / bounds.height())));
    }

    PointF viewportCenter() { return new PointF(centerX, centerY); }

    GridMode gridMode() { return gridMode; }

    void setGridMode(GridMode mode) {
        gridMode = mode;
        invalidate();
    }

    boolean gridSnapping() { return gridSnapping; }

    void setGridSnapping(boolean enabled) { gridSnapping = enabled; }

    int boardBackground() { return boardBackground; }

    void setBoardBackground(int color) {
        if (boardBackground == color) return;
        cancelGesture();
        record(new ArrayList<>(items));
        boardBackground = color;
        viewportUpdated();
    }

    List<BoardItem> searchableItems() { return new ArrayList<>(visibleItems); }

    void focusItem(BoardItem item) {
        cancelGesture();
        BoardItem current = itemById(item.id);
        if (current == null || !isLayerVisible(current.layer)) return;
        settled(current).bounds(itemBounds);
        focusBounds(itemBounds);
        clearSelection();
        if (!isLayerLocked(current.layer)) selectSingleOrGroup(itemPositions.getOrDefault(current.id, -1));
        viewportUpdated();
    }

    List<BoardStore.Layer> layers() { return new ArrayList<>(layers); }

    String activeLayer() { return activeLayer; }

    void setActiveLayer(String id) {
        if (!canAddToLayer(id) || activeLayer.equals(id)) return;
        cancelGesture();
        activeLayer = id;
        onInteraction.run();
    }

    BoardStore.Layer addLayer(String name) {
        cancelGesture();
        BoardStore.Layer layer = new BoardStore.Layer(UUID.randomUUID().toString(), name, true, false);
        record(new ArrayList<>(items));
        layers.add(layer);
        activeLayer = layer.id;
        changed();
        return layer;
    }

    void renameLayer(String id, String name) {
        BoardStore.Layer layer = layersById.get(id);
        if (layer != null && !name.equals(layer.name)) {
            replaceLayer(layer, new BoardStore.Layer(id, name, layer.visible, layer.locked));
        }
    }

    void setLayerVisible(String id, boolean visible) {
        BoardStore.Layer layer = layersById.get(id);
        if (layer != null && visible != layer.visible) {
            replaceLayer(layer, new BoardStore.Layer(id, layer.name, visible, layer.locked));
        }
    }

    void setLayerLocked(String id, boolean locked) {
        BoardStore.Layer layer = layersById.get(id);
        if (layer != null && locked != layer.locked) {
            replaceLayer(layer, new BoardStore.Layer(id, layer.name, layer.visible, locked));
        }
    }

    private void replaceLayer(BoardStore.Layer old, BoardStore.Layer replacement) {
        cancelGesture();
        record(new ArrayList<>(items));
        layers.set(layers.indexOf(old), replacement);
        changed();
    }

    void moveLayer(String id, int direction) {
        int index = layers.indexOf(layersById.get(id));
        int destination = index + direction;
        if (index < 0 || direction == 0 || destination < 0 || destination >= layers.size()) return;
        cancelGesture();
        record(new ArrayList<>(items));
        layers.add(destination, layers.remove(index));
        changed();
    }

    void removeLayer(String id) {
        BoardStore.Layer layer = layersById.get(id);
        if (layer == null) return;
        cancelGesture();
        record(new ArrayList<>(items));
        layers.remove(layer);
        for (int i = 0; i < items.size(); i++) {
            BoardItem item = items.get(i);
            if (id.equals(item.layer)) items.set(i, item.withLayer(""));
        }
        changed();
    }

    void duplicateLayer(String id, String name) {
        BoardStore.Layer original = layersById.get(id);
        if (original == null) return;
        cancelGesture();
        Set<String> members = new HashSet<>();
        List<BoardItem> originals = new ArrayList<>();
        for (BoardItem item : items) {
            if (!id.equals(item.layer)) continue;
            members.add(item.id);
            originals.add(item);
        }
        BoardClipboard copy = new BoardClipboard(originals, members, this::resolved);
        BoardStore.Layer layer = new BoardStore.Layer(UUID.randomUUID().toString(), name, true, false);
        record(new ArrayList<>(items));
        layers.add(layers.indexOf(original) + 1, layer);
        for (BoardItem item : copy.pasteAt(copy.center(), true)) items.add(item.withLayer(layer.id));
        activeLayer = layer.id;
        changed();
    }

    void moveSelectionToLayer(String id) {
        if (!canAddToLayer(id) || !hasSelection()) return;
        cancelGesture();
        Set<String> selection = idsWithFrameContents(currentSelection());
        ArrayList<BoardItem> previous = null;
        for (int i = 0; i < items.size(); i++) {
            BoardItem item = items.get(i);
            if (!selection.contains(item.id) || isLayerLocked(item.layer) || id.equals(item.layer)) continue;
            if (previous == null) previous = new ArrayList<>(items);
            items.set(i, item.withLayer(id));
        }
        if (previous == null) return;
        record(previous);
        changed();
    }

    private boolean canAddToLayer(String id) {
        BoardStore.Layer layer = layersById.get(id);
        return id.isEmpty() || layer != null && layer.visible && !layer.locked;
    }

    private boolean isLayerLocked(String id) {
        BoardStore.Layer layer = layersById.get(id);
        return layer != null && layer.locked;
    }

    private boolean isLayerVisible(String id) {
        BoardStore.Layer layer = layersById.get(id);
        return layer == null || layer.visible;
    }

    void addNote(String text, BoardTextStyle format) {
        float x = centerX - BoardItem.NOTE_WIDTH / 2f;
        float y = centerY - 50;
        // Keep successive notes individually reachable.
        while (hasCardAt(BoardItem.Kind.NOTE, x, y)) {
            x += 24;
            y += 24;
        }
        insertItem(BoardItem.note(x, y, text, format));
    }

    void addText(String text, BoardTextStyle format) {
        addText(text, format, null);
    }

    void addText(String text, BoardTextStyle format, PointF position) {
        PointF origin = position == null ? viewportCenter() : position;
        placeItem(BoardItem.text(origin.x, origin.y, text, format), position);
    }

    void addSticky(String text, BoardTextStyle format, int color, boolean rectangular, PointF position) {
        PointF origin = position == null ? viewportCenter() : position;
        placeItem(BoardItem.sticky(origin.x, origin.y, text, format, color, rectangular), position);
    }

    void addStructure(BoardItem.Kind kind, PointF position) {
        PointF origin = position == null ? viewportCenter() : position;
        BoardItem structure = BoardItem.structure(kind, origin.x, origin.y);
        if (kind == BoardItem.Kind.KANBAN) structure = structure.withText(BoardStructure.defaultKanban(getContext()));
        placeItem(structure, position);
    }

    void addAttachment(BoardItem item, PointF position) {
        placeItem(item, position);
    }

    void armPlacement(Consumer<PointF> action) {
        cancelGesture();
        placement = action;
    }

    private void placeItem(BoardItem item, PointF position) {
        PointF center = position == null ? viewportCenter() : position;
        PointF origin = item.center();
        item = item.moved(center.x - origin.x, center.y - origin.y);
        if (position == null) {
            while (hasCardAt(item.kind, item.x, item.y)) item = item.moved(24, 24);
        }
        insertItem(item);
    }

    private void insertItem(BoardItem item) {
        clearSelection();
        addItem(item);
        selected = items.size() - 1;
        onInteraction.run();
    }

    void appendItems(List<BoardItem> additions) {
        if (additions.isEmpty()) return;
        cancelGesture();
        record(new ArrayList<>(items));
        clearSelection();
        for (BoardItem item : additions) {
            BoardItem added = identified(item.withLayer(activeLayer));
            items.add(added);
            if (additions.size() > 1) selectedIds.add(added.id);
        }
        if (additions.size() == 1) selected = items.size() - 1;
        changed();
    }

    boolean canFrameSelection() {
        return hasSelection();
    }

    void frameSelection(String title) {
        if (!canFrameSelection()) return;
        cancelGesture();
        RectF bounds = selectionBounds(currentSelection());
        bounds.inset(-26, -26);
        BoardItem first = selectionItems().get(0);
        String layer = selectionItems().stream().allMatch(item -> first.layer.equals(item.layer))
                ? first.layer : activeLayer;
        clearSelection();
        addFrame(bounds.left, bounds.top, bounds.width(), bounds.height(), title, layer);
        onInteraction.run();
    }

    private void addFrame(float x, float y, float width, float height, String title, String layer) {
        record(new ArrayList<>(items));
        items.add(identified(BoardItem.frame(x, y, width, height, title).withLayer(layer)));
        selected = items.size() - 1;
        changed();
    }

    List<BoardItem> frames() {
        List<BoardItem> result = new ArrayList<>();
        for (BoardItem frame : items) {
            if (frame.kind == BoardItem.Kind.FRAME && isLayerVisible(frame.layer)) result.add(frame);
        }
        return result;
    }

    void moveFrame(BoardItem frame, int direction) {
        List<BoardItem> ordered = frames();
        BoardItem current = itemById(frame.id);
        int index = ordered.indexOf(current);
        int destination = index + direction;
        if (index < 0 || direction == 0 || destination < 0 || destination >= ordered.size()
                || isLayerLocked(current.layer)) return;
        cancelGesture();
        BoardItem chosen = selectedItem();
        record(new ArrayList<>(items));
        Collections.swap(items, items.indexOf(current), items.indexOf(ordered.get(destination)));
        selected = items.indexOf(chosen);
        changed();
    }

    void focusFrame(BoardItem frame) { focusItem(frame); }

    void renameFrame(BoardItem frame, String name) {
        editLabel(frame, name, frame.textStyle);
    }

    private List<BoardItem> frameContents(BoardItem frame) {
        List<BoardItem> cached = frameMembers.get(frame);
        if (cached != null) return cached;
        List<BoardItem> children = new ArrayList<>();
        RectF frameBounds = new RectF();
        RectF childBounds = new RectF();
        frame.alignmentBounds(frameBounds);
        for (BoardItem item : items) {
            if (item == frame || !frame.layer.equals(item.layer)) continue;
            BoardItem geometry = item.isAttachedConnector()
                    ? item.resolveArrow(nodes.get(item.from), nodes.get(item.to)) : item;
            geometry.alignmentBounds(childBounds);
            if (frameBounds.contains(childBounds)
                    && (item.kind != BoardItem.Kind.FRAME || !frameBounds.equals(childBounds))) children.add(item);
        }
        frameMembers.put(frame, children);
        return children;
    }

    private Set<String> idsWithFrameContents(Set<String> ids) {
        Set<String> result = new HashSet<>(ids);
        for (BoardItem frame : items) {
            if (frame.kind != BoardItem.Kind.FRAME || !ids.contains(frame.id)) continue;
            for (BoardItem child : frameContents(frame)) result.add(child.id);
        }
        return result;
    }

    private boolean hasCardAt(BoardItem.Kind kind, float x, float y) {
        for (BoardItem item : items) {
            if (item.kind == kind && item.layer.equals(activeLayer) && item.x == x && item.y == y) {
                return true;
            }
        }
        return false;
    }

    BoardItem selectedItem() {
        return selected < 0 || selected >= items.size() ? null : items.get(selected);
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

    void selectAll() {
        cancelGesture();
        clearSelection();
        for (BoardItem item : visibleItems) {
            if (!isLayerLocked(item.layer)) selectedIds.add(item.id);
        }
        if (selectionMode == SelectionMode.SINGLE) promoteSingleSelection();
        onInteraction.run();
        invalidate();
    }

    List<BoardItem> selectedItems() { return selectionItems(); }

    void filterSelection(BoardItem.Kind kind) {
        List<BoardItem> selection = selectionItems();
        if (selection.isEmpty()) return;
        cancelGesture();
        clearSelection();
        for (BoardItem item : selection) {
            if (item.kind == kind) selectedIds.add(item.id);
        }
        if (selectionMode == SelectionMode.SINGLE) promoteSingleSelection();
        onInteraction.run();
        invalidate();
    }

    void clearCurrentSelection() {
        cancelGesture();
        clearSelection();
        onInteraction.run();
        invalidate();
    }

    private boolean isSelected(BoardItem item) { return selectedIds.contains(item.id); }

    private Set<String> currentSelection() {
        if (selected >= 0) return Collections.singleton(selectedItem().id);
        return selectedIds;
    }

    private List<BoardItem> selectionItems() {
        if (selected >= 0) return Collections.singletonList(selectedItem());
        if (selectedIds.isEmpty()) return Collections.emptyList();
        List<BoardItem> selection = new ArrayList<>(selectedIds.size());
        for (BoardItem item : items) {
            if (selectedIds.contains(item.id)) selection.add(item);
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

    boolean canFillSelection() {
        return selectionItems().stream().anyMatch(BoardItem::canFill);
    }

    Integer selectionFill() {
        Integer color = null;
        for (BoardItem item : selectionItems()) {
            if (!item.canFill()) continue;
            if (color != null && color != item.fillColor) return null;
            color = item.fillColor;
        }
        return color;
    }

    void setSelectionFill(int color) {
        cancelGesture();
        Set<String> ids = currentSelection();
        ArrayList<BoardItem> previous = null;
        for (int i = 0; i < items.size(); i++) {
            BoardItem item = items.get(i);
            if (!ids.contains(item.id)) continue;
            BoardItem replacement = item.withFill(color);
            if (replacement == item) continue;
            if (previous == null) previous = new ArrayList<>(items);
            items.set(i, replacement);
        }
        if (previous == null) return;
        record(previous);
        changed();
    }

    boolean canReorderSelection(boolean front) {
        Set<String> ids = currentSelection();
        Set<String> otherLayers = new HashSet<>();
        for (int i = 0; i < items.size(); i++) {
            BoardItem item = items.get(front ? items.size() - 1 - i : i);
            String bucket = item.layer + (item.kind == BoardItem.Kind.FRAME ? ":frame" : ":item");
            if (!ids.contains(item.id)) otherLayers.add(bucket);
            else if (otherLayers.contains(bucket)) return true;
        }
        return false;
    }

    void reorderSelection(boolean front) {
        cancelGesture();
        if (!canReorderSelection(front)) return;
        BoardItem single = selectedItem();
        Set<String> ids = currentSelection();
        List<BoardItem> selection = selectionItems();
        record(new ArrayList<>(items));
        items.removeIf(item -> ids.contains(item.id));
        items.addAll(front ? items.size() : 0, selection);
        selected = items.indexOf(single);
        changed();
    }

    private boolean isMovementLocked(BoardItem item) {
        return item.locked || lockedGroups.contains(item.group) || isLayerLocked(item.layer);
    }

    SelectionLayout selectionLayout() {
        return new SelectionLayout(selectionItems(), this::resolved, this::isMovementLocked);
    }

    boolean canArrangeSelection() {
        return selectedIds.size() >= 2 && selectionLayout().canApply(SelectionLayout.Action.LEFT);
    }

    void arrangeSelection(SelectionLayout.Action action) {
        cancelGesture();
        previewMovements(withFrameOffsets(selectionLayout().offsets(action)));
        commitSelectionMovement();
    }

    private void clearSelection() {
        selectionBoundsDirty = true;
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
        items.removeIf(item -> !isLayerLocked(item.layer)
                && (removed.contains(item.id) || removed.contains(item.from) || removed.contains(item.to)));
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
        addDocument(title, source, position, false);
    }

    void addDocument(String title, String source, PointF position, boolean focus) {
        float x = (position == null ? centerX : position.x) - BoardItem.DOCUMENT_WIDTH / 2f;
        float y = (position == null ? centerY : position.y) - BoardItem.DOCUMENT_HEIGHT / 2f;
        while (hasCardAt(BoardItem.Kind.MARKDOWN, x, y)) {
            x += 28;
            y += 28;
        }
        clearSelection();
        if (focus) {
            centerX = x + BoardItem.DOCUMENT_WIDTH / 2f;
            centerY = y + BoardItem.DOCUMENT_HEIGHT / 2f;
        }
        addItem(BoardItem.markdown(x, y, title, source));
        selected = items.size() - 1;
        onInteraction.run();
    }

    void addDiagramCards(BoardItem document, List<BoardItem> diagrams) {
        if (diagrams.isEmpty()) return;
        cancelGesture();
        float gap = 32;
        float left = document.x + BoardItem.DOCUMENT_WIDTH + gap;
        RectF bounds = new RectF();
        for (BoardItem item : items) {
            resolved(item).bounds(bounds);
            left = Math.max(left, bounds.right + gap);
        }
        float columnWidth = BoardItem.DOCUMENT_WIDTH + gap;
        float rowHeight = BoardItem.DOCUMENT_HEIGHT + gap;
        int columns = Math.max(1, Math.min(3, (int) ((getWidth() / scale() + gap) / columnWidth)));
        record(new ArrayList<>(items));
        clearSelection();
        selected = items.size();
        for (int index = 0; index < diagrams.size(); index++) {
            items.add(diagrams.get(index).moved(left + index % columns * columnWidth,
                    document.y + index / columns * rowHeight).withLayer(activeLayer));
        }
        PointF first = items.get(selected).center();
        centerX = first.x;
        centerY = first.y;
        changed();
    }

    static final class DiagramPlacement {
        private final List<BoardItem> existing;
        private final BoardItem document;
        private final String layer;
        private final RectF firstBounds = new RectF();
        private final List<BoardItem> additions = new ArrayList<>();

        DiagramPlacement(List<BoardItem> existing, BoardItem document, String layer) {
            this.existing = existing;
            this.document = document;
            this.layer = layer;
        }

        void prepare(List<BoardClipboard> diagrams) {
            float left = document.x + BoardItem.DOCUMENT_WIDTH + 32;
            Map<String, BoardItem> nodes = new HashMap<>();
            RectF bounds = new RectF();
            for (BoardItem item : existing) if (item.canConnect()) nodes.put(item.id, item);
            for (BoardItem item : existing) {
                if (Thread.currentThread().isInterrupted()) return;
                BoardItem geometry = item.isAttachedConnector()
                        ? item.resolveArrow(nodes.get(item.from), nodes.get(item.to)) : item;
                geometry.bounds(bounds);
                left = Math.max(left, bounds.right + 32);
            }
            float top = document.y;
            for (BoardClipboard diagram : diagrams) {
                if (Thread.currentThread().isInterrupted()) return;
                if (additions.isEmpty()) firstBounds.set(left, top, left + diagram.width(), top + diagram.height());
                PointF center = new PointF(left + diagram.width() / 2, top + diagram.height() / 2);
                for (BoardItem item : diagram.pasteAt(center, true)) additions.add(item.withLayer(layer));
                top += diagram.height() + 32;
            }
        }
    }

    DiagramPlacement diagramPlacement(BoardItem document) {
        return new DiagramPlacement(new ArrayList<>(items), document, activeLayer);
    }

    void addNativeDiagrams(DiagramPlacement placement) {
        if (placement.additions.isEmpty()) return;
        cancelGesture();
        record(new ArrayList<>(items));
        clearSelection();
        float previousZoom = zoom;
        focusBounds(placement.firstBounds);
        zoom = Math.min(zoom, previousZoom);
        items.addAll(placement.additions);
        for (BoardItem item : placement.additions) selectedIds.add(item.id);
        promoteSingleSelection();
        indexAppended(placement.additions);
    }

    BoardItem document(String id) {
        for (BoardItem item : items) {
            if (item.kind == BoardItem.Kind.MARKDOWN && item.id.equals(id)) return item;
        }
        return null;
    }

    void editDocument(String id, String name, String source) {
        BoardItem item = document(id);
        if (item == null || item.title.equals(name) && item.text.equals(source)) return;
        replaceItem(item, item.withDocument(name, source));
    }

    boolean canConvertSelection() {
        return selectionItems().stream().anyMatch(MermaidFlowchart::isNode);
    }

    boolean canConvertSketch() {
        return selectionItems().stream().anyMatch(this::isConvertibleInk);
    }

    private boolean isConvertibleInk(BoardItem item) {
        return item.kind == BoardItem.Kind.INK && !isMovementLocked(item);
    }

    SketchDiagram.Plan planSketch() {
        cancelGesture();
        List<BoardItem> ink = new ArrayList<>();
        List<BoardItem> targets = new ArrayList<>();
        Map<BoardItem, ConnectorPath> edges = new LinkedHashMap<>();
        Set<String> selection = currentSelection();
        for (BoardItem item : items) {
            if (item.canConnect()) targets.add(item);
            if (item.isAttachedConnector() && item.connector.labels.isEmpty() && !isMovementLocked(item)) {
                ConnectorPath path = resolved(item).connectorPath;
                if (path.length >= 35) edges.put(item, path);
            }
            if (selection.contains(item.id) && isConvertibleInk(item)) ink.add(item);
        }
        return SketchDiagram.recognize(ink, targets, edges);
    }

    boolean applySketch(SketchDiagram.Plan plan, List<String> text) {
        Map<BoardItem, BoardItem> replacements = new IdentityHashMap<>();
        for (int i = 0; i < text.size(); i++) {
            String value = text.get(i).trim();
            if (value.isEmpty()) continue;
            SketchDiagram.Label label = plan.labels.get(i);
            for (BoardItem original : label.ink) replacements.put(original, null);
            replacements.put(label.target, label.apply(value));
        }
        for (SketchDiagram.Conversion conversion : plan.elements) {
            BoardItem item = replacements.getOrDefault(conversion.item, conversion.item);
            replacements.remove(conversion.item);
            for (BoardItem original : conversion.originals) replacements.put(original, null);
            replacements.put(conversion.originals.get(0), item);
        }
        if (replacements.isEmpty() || !new HashSet<>(items).containsAll(replacements.keySet())
                || replacements.keySet().stream().anyMatch(original ->
                !isLayerVisible(original.layer) || isLayerLocked(original.layer))) return false;
        record(new ArrayList<>(items));
        clearSelection();
        ListIterator<BoardItem> iterator = items.listIterator();
        while (iterator.hasNext()) {
            BoardItem original = iterator.next();
            if (!replacements.containsKey(original)) continue;
            BoardItem replacement = replacements.get(original);
            if (replacement == null) iterator.remove();
            else {
                iterator.set(replacement.withLayer(original.layer));
                selectedIds.add(replacement.id);
            }
        }
        removeEmptyGroups();
        if (selectionMode == SelectionMode.SINGLE) promoteSingleSelection();
        changed();
        return true;
    }

    Set<String> mermaidReplacementTargets() {
        Set<String> ids = new HashSet<>(currentSelection());
        return canReplaceWithMermaid(ids) ? Collections.unmodifiableSet(ids) : Collections.emptySet();
    }

    private boolean canReplaceWithMermaid(Set<String> ids) {
        boolean hasNode = false;
        int found = 0;
        for (BoardItem item : items) {
            if (!ids.contains(item.id)) continue;
            if (!isLayerVisible(item.layer) || isLayerLocked(item.layer)) return false;
            found++;
            if (MermaidFlowchart.isNode(item)) {
                hasNode = true;
            } else if (item.connector == null || (!ids.contains(item.from) && !ids.contains(item.to))) {
                return false;
            }
        }
        return hasNode && found == ids.size();
    }

    boolean replaceWithMermaid(Set<String> removed, String title, String source) {
        cancelGesture();
        if (!canReplaceWithMermaid(removed)) return false;
        RectF bounds = selectionBounds(removed);
        BoardItem diagram = BoardItem.markdown(bounds.centerX() - BoardItem.DOCUMENT_WIDTH / 2f,
                bounds.centerY() - BoardItem.DOCUMENT_HEIGHT / 2f, title, source);
        PointF center = diagram.center();
        record(new ArrayList<>(items));
        items.removeIf(item -> !isLayerLocked(item.layer) && ((removed.contains(item.from) && removed.contains(item.to))
                || (removed.contains(item.id) && item.connector == null)));
        for (int i = 0; i < items.size(); i++) {
            BoardItem item = items.get(i);
            if (isLayerLocked(item.layer)) continue;
            if (removed.contains(item.from)) {
                items.set(i, item.withEndpoint(true, center, diagram, Connector.Port.AUTO));
            } else if (removed.contains(item.to)) {
                items.set(i, item.withEndpoint(false, center, diagram, Connector.Port.AUTO));
            }
        }
        removeEmptyGroups();
        clearSelection();
        selectionMode = SelectionMode.SINGLE;
        selected = items.size();
        items.add(diagram.withLayer(activeLayer));
        changed();
        return true;
    }

    String selectionFlowchart() {
        return MermaidFlowchart.fromSelection(selectionItems(), items);
    }

    String selectionMermaidDocument() throws org.json.JSONException {
        return InkboardMermaid.encode(selectionItems(), items);
    }

    PointF selectionDocumentPosition() {
        RectF bounds = selectionBounds(currentSelection());
        return new PointF(bounds.right + 32 + BoardItem.DOCUMENT_WIDTH / 2f, bounds.centerY());
    }

    private RectF selectionBounds(Set<String> ids) {
        RectF bounds = new RectF();
        RectF member = new RectF();
        for (BoardItem item : items) {
            if (ids.contains(item.id)) {
                resolved(item).bounds(member);
                bounds.union(member);
            }
        }
        return bounds;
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
        return new BoardClipboard(visibleItems, idsWithFrameContents(currentSelection()), this::resolved);
    }

    void duplicateSelection() {
        if (!hasSelection()) return;
        BoardClipboard copy = selectionCopy();
        PointF position = copy.center();
        position.offset(24 / zoom, 24 / zoom);
        insertCopy(copy, position, true);
    }

    void pasteShape(PointF position) {
        if (clipboard != null) insertCopy(clipboard, position, false);
    }

    private void insertCopy(BoardClipboard copy, PointF position, boolean keepLayers) {
        cancelGesture();
        List<BoardItem> pasted = copy.pasteAt(position);
        if (pasted.isEmpty()) return;
        record(new ArrayList<>(items));
        clearSelection();
        if (pasted.size() == 1 && selectionMode == SelectionMode.SINGLE) selected = items.size();
        else for (BoardItem item : pasted) selectedIds.add(item.id);
        for (BoardItem item : pasted) items.add(item.withLayer(keepLayers ? item.layer : activeLayer));
        changed();
    }

    void changeShape(BoardItem item, BoardItem.Kind replacement) {
        if (item.isNode() && item.kind != replacement) updateItem(item, item.withShape(replacement));
    }

    void editLabel(BoardItem item, String text, BoardTextStyle format) {
        BoardItem current = itemById(item.id);
        if (current != null && (!current.text.equals(text) || !current.textStyle.equals(format))) {
            replaceItem(current, current.withText(text, format));
        }
    }

    void updateItem(BoardItem existing, BoardItem replacement) {
        if (existing.id.equals(replacement.id)) replaceItem(existing, replacement);
    }

    private void replaceItem(BoardItem current, BoardItem replacement) {
        if (current == replacement) return;
        cancelGesture();
        int index = items.indexOf(current);
        if (index < 0 || isLayerLocked(current.layer) || !isLayerVisible(current.layer)) return;
        if (isMovementLocked(current) && (current.rotation != replacement.rotation || current.x != replacement.x
                || current.y != replacement.y || current.endX != replacement.endX
                || current.endY != replacement.endY)) return;
        record(new ArrayList<>(items));
        items.set(index, replacement.withLayer(current.layer));
        changed();
    }

    private BoardItem itemById(String id) {
        return itemsById.get(id);
    }

    private void rebuildNodes() {
        layersById.clear();
        Map<String, Integer> layerOrder = new HashMap<>();
        for (int i = 0; i < layers.size(); i++) {
            BoardStore.Layer layer = layers.get(i);
            layersById.put(layer.id, layer);
            layerOrder.put(layer.id, i + 1);
        }
        if (!canAddToLayer(activeLayer)) activeLayer = "";
        nodes.clear();
        lockedGroups.clear();
        connections.clear();
        jumps.clear();
        frameMembers.clear();
        itemsById.clear();
        itemPositions.clear();
        groups.clear();
        indexDirty = true;
        selectionBoundsDirty = true;
        overview.invalidateContent();
        boardDrawing.discardDisplayList();
        visibleItems.clear();
        for (int position = 0; position < items.size(); position++) {
            BoardItem item = items.get(position);
            itemsById.put(item.id, item);
            itemPositions.put(item.id, position);
            if (!item.group.isEmpty()) groups.computeIfAbsent(item.group, unused -> new ArrayList<>()).add(item);
            if (item.canConnect()) nodes.put(item.id, item);
            if (item.locked && !item.group.isEmpty()) lockedGroups.add(item.group);
            if (isLayerVisible(item.layer)) visibleItems.add(item);
        }
        visibleItems.sort(Comparator.comparingInt((BoardItem item) -> layerOrder.getOrDefault(item.layer, 0))
                .thenComparing(item -> item.kind != BoardItem.Kind.FRAME)
                .thenComparingDouble(item -> item.kind == BoardItem.Kind.FRAME ? -Math.abs(item.endX * item.endY) : 0));
        if (selected >= 0) {
            BoardItem item = selectedItem();
            if (item == null || !isLayerVisible(item.layer) || isLayerLocked(item.layer)) clearSelection();
        } else {
            selectedIds.removeIf(id -> {
                BoardItem item = itemById(id);
                return item == null || !isLayerVisible(item.layer) || isLayerLocked(item.layer);
            });
        }
    }

    private BoardItem node(String id) {
        BoardItem groupMove = selectionPreview.get(id);
        if (groupMove != null) return groupMove;
        if (moving != null && moving.canConnect() && moving.id.equals(id)) return moving;
        BoardItem original = nodes.get(id);
        return selectionDrag == null ? original : selectionDrag.display(original);
    }

    private BoardItem displayItem(BoardItem item) {
        if (moving != null && moving.id.equals(item.id)) return moving;
        if (selectionDrag != null && selectionDrag.active()) return selectionDrag.display(item);
        return selectionPreview.getOrDefault(item.id, item);
    }

    private BoardItem rendered(BoardItem item) { return resolved(displayItem(item)); }

    BoardItem resolved(BoardItem item) {
        if (item.connector == null || item.from.isEmpty() && item.to.isEmpty()) return item;
        BoardItem first = node(item.from);
        BoardItem last = node(item.to);
        if (item == shape || item == moving || selectionPreview.containsKey(item.id)
                || first != nodes.get(item.from) || last != nodes.get(item.to)) {
            return item.resolveArrow(first, last);
        }
        return settled(item);
    }

    private BoardItem settled(BoardItem item) {
        if (!item.isAttachedConnector()) return item;
        BoardItem cached = connections.get(item);
        if (cached == null) {
            cached = item.resolveArrow(nodes.get(item.from), nodes.get(item.to));
            connections.put(item, cached);
        }
        return cached;
    }

    void updateConnection(BoardItem old, Connector style, float thickness) {
        replaceItem(old, old.withConnector(style, thickness));
    }

    boolean canInsertStep(BoardItem item) {
        if (item == null || item.connector == null || isMovementLocked(item)
                || item.from.isEmpty() || item.to.isEmpty()) return false;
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
        items.set(index, identified(first.withLayer(item.layer)));
        items.add(index + 1, identified(last.withLayer(item.layer)));
        items.add(step.withLayer(item.layer));
        clearSelection();
        selected = items.size() - 1;
        changed();
    }

    private void addItem(BoardItem item) {
        record(new ArrayList<>(items));
        BoardItem addition = identified(item.withLayer(activeLayer));
        items.add(addition);
        indexAppended(Collections.singletonList(addition));
    }

    private void indexAppended(List<BoardItem> additions) {
        String topLayer = visibleItems.isEmpty() ? additions.get(0).layer
                : visibleItems.get(visibleItems.size() - 1).layer;
        for (BoardItem item : additions) {
            if (item.kind == BoardItem.Kind.FRAME || !item.layer.equals(topLayer) || !isLayerVisible(item.layer)) {
                changed();
                return;
            }
        }
        int position = items.size() - additions.size();
        boolean newConnector = false;
        for (BoardItem item : additions) {
            itemPositions.put(item.id, position++);
            itemsById.put(item.id, item);
            if (item.canConnect()) nodes.put(item.id, item);
            if (!item.group.isEmpty()) {
                groups.computeIfAbsent(item.group, unused -> new ArrayList<>()).add(item);
                if (item.locked) lockedGroups.add(item.group);
            }
            newConnector |= item.connector != null;
        }
        if (newConnector) jumps.clear();
        frameMembers.clear();
        visibleItems.addAll(additions);
        if (!indexDirty) for (BoardItem item : additions) spatialIndex.append(settled(item));
        boardDrawing.discardDisplayList();
        viewportUpdated();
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

    private void viewportUpdated() {
        clearPortPreview();
        invalidate();
        onEdit.run();
    }

    private BoardSpatialIndex spatial() {
        if (indexDirty) {
            spatialIndex.rebuild(visibleItems, this::settled);
            indexDirty = false;
        }
        return spatialIndex;
    }

    private BitSet nearby(float x, float y, float radius) {
        queryBounds.set(x - radius, y - radius, x + radius, y + radius);
        spatial().query(queryBounds, queryCandidates);
        return queryCandidates;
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
        canvas.drawColor(boardBackground);
        visible.set(worldX(0), worldY(0), worldX(getWidth()), worldY(getHeight()));
        canvas.save();
        canvas.translate(getWidth() / 2f, getHeight() / 2f);
        canvas.scale(scale(), scale());
        canvas.translate(-centerX, -centerY);
        drawGrid(canvas);
        int documentPreviews = 0;
        groupBounds.setEmpty();
        BoardItem selectedItem = selectedItem();
        boolean previewing = moving != null || !selectionPreview.isEmpty();
        SelectionDrag drag = selectionDrag != null && selectionDrag.active() ? selectionDrag : null;
        if (previewing) {
            drawCandidates.clear();
            drawCandidates.set(0, visibleItems.size());
        } else {
            spatial().query(visible, drawCandidates);
            if (drag == null) {
                if (selectionBoundsDirty) updateCommittedSelectionBounds();
                groupBounds.set(committedSelectionBounds);
            } else {
                queryBounds.set(visible);
                queryBounds.offset(-drag.dx, -drag.dy);
                spatialIndex.query(queryBounds, translatedCandidates);
                drawCandidates.or(translatedCandidates);
                drawCandidates.or(drag.rerouted);
                groupBounds.set(drag.translatedBounds);
                if (!groupBounds.isEmpty()) groupBounds.offset(drag.dx, drag.dy);
                groupBounds.union(drag.fixedBounds);
            }
        }
        boolean individualOutlines = selectedIds.size() <= INDIVIDUAL_SELECTION_OUTLINES;
        boolean cached = !previewing && drag == null && drawCachedOverview(canvas);
        for (int index = drawCandidates.nextSetBit(0); index >= 0; index = drawCandidates.nextSetBit(index + 1)) {
            BoardItem original = visibleItems.get(index);
            boolean outline = original == selectedItem && (original.connector == null || isMovementLocked(original))
                    || individualOutlines && isSelected(original);
            if (cached && !outline) continue;
            boolean translate = drag != null && drag.translated.contains(original.id) && !usesJumps(original);
            boolean reroute = drag != null && (drag.rerouted.get(index) || !translate && drag.moved.contains(original.id));
            BoardItem item = previewing || reroute ? rendered(original) : settled(original);
            if (previewing || reroute) {
                item.bounds(itemBounds);
                if (isSelected(item)) groupBounds.union(itemBounds);
            } else {
                itemBounds.set(spatialIndex.bounds(index));
                if (translate) itemBounds.offset(drag.dx, drag.dy);
            }
            if (RectF.intersects(itemBounds, visible)) {
                Bitmap image = null;
                if (showsThumbnail(item) && zoom >= 0.4f && documentPreviews < 12) {
                    image = thumbnail.apply(item);
                    documentPreviews++;
                }
                if (!cached && (item.kind != BoardItem.Kind.TEXT || item.textStyle.size * scale() >= 3
                        || original == selectedItem)) {
                    if (translate) {
                        canvas.save();
                        canvas.translate(drag.dx, drag.dy);
                        item.draw(canvas, paint, image, Collections.emptyList());
                        canvas.restore();
                    } else {
                        item.draw(canvas, paint, image, connectionJumps(index, item));
                    }
                }
                if (outline) {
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
            paint.setColor(drawingColor());
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(drawingWidth());
            if (points.size() == 1) {
                canvas.drawPoint(startX, startY, paint);
            } else {
                canvas.drawPath(preview, paint);
            }
        }
        alignment.draw(canvas, paint, zoom);
        canvas.restore();
        if (minimapVisible) overview.draw(canvas, visible, visibleItems, spatial());
    }

    private boolean drawCachedOverview(Canvas canvas) {
        if (!canvas.isHardwareAccelerated() || zoom >= 0.4f || drawCandidates.cardinality() < 300) return false;
        float screenScale = scale();
        if (!boardDrawing.hasDisplayList() || !drawingBounds.contains(visible)
                || screenScale < drawingScale * 0.8f || screenScale > drawingScale * 1.25f) {
            if ((long) getWidth() * getHeight() > 5_000_000L || getWidth() <= 0 || getHeight() <= 0) return false;
            float padding = (long) getWidth() * getHeight() <= 2_800_000L ? 0.16f : 0;
            queryBounds.set(visible);
            queryBounds.inset(-visible.width() * padding, -visible.height() * padding);
            int width = (int) Math.ceil(queryBounds.width() * screenScale);
            int height = (int) Math.ceil(queryBounds.height() * screenScale);
            if (width < 1 || height < 1 || width > 4096 || height > 4096) return false;
            drawingBounds.set(queryBounds);
            drawingScale = screenScale;
            spatialIndex.query(drawingBounds, cacheCandidates);
            boardDrawing.setPosition(0, 0, width, height);
            boardDrawing.setUseCompositingLayer(true, null);
            Canvas recording = boardDrawing.beginRecording();
            try {
                recording.scale(drawingScale, drawingScale);
                recording.translate(-drawingBounds.left, -drawingBounds.top);
                for (int index = cacheCandidates.nextSetBit(0); index >= 0;
                        index = cacheCandidates.nextSetBit(index + 1)) {
                    BoardItem item = settled(visibleItems.get(index));
                    if (item.kind != BoardItem.Kind.TEXT || item.textStyle.size * drawingScale >= 3) {
                        item.draw(recording, paint, null, connectionJumps(index, item));
                    }
                }
            } finally {
                boardDrawing.endRecording();
            }
        }
        canvas.save();
        canvas.translate(drawingBounds.left, drawingBounds.top);
        canvas.scale(1 / drawingScale, 1 / drawingScale);
        canvas.drawRenderNode(boardDrawing);
        canvas.restore();
        return true;
    }

    private void updateCommittedSelectionBounds() {
        committedSelectionBounds.setEmpty();
        for (String id : selectedIds) {
            BoardItem selected = itemsById.get(id);
            if (selected == null) continue;
            settled(selected).bounds(itemBounds);
            committedSelectionBounds.union(itemBounds);
        }
        selectionBoundsDirty = false;
    }

    void drawExport(Canvas canvas, RectF bounds) {
        canvas.save();
        canvas.clipRect(bounds);
        canvas.drawColor(boardBackground);
        RectF exportBounds = new RectF();
        for (int index = 0; index < visibleItems.size(); index++) {
            BoardItem item = resolved(visibleItems.get(index));
            item.bounds(exportBounds);
            if (RectF.intersects(exportBounds, bounds)) {
                Bitmap image = showsThumbnail(item) ? thumbnail.apply(item) : null;
                item.draw(canvas, paint, image, connectionJumps(index, item));
            }
        }
        canvas.restore();
    }

    BoardExport.Scene exportScene() {
        cancelGesture();
        List<BoardExport.Element> elements = new ArrayList<>(visibleItems.size());
        for (int index = 0; index < visibleItems.size(); index++) {
            BoardItem item = resolved(visibleItems.get(index));
            item.prepareForDrawing();
            elements.add(new BoardExport.Element(item, connectionJumps(index, item)));
        }
        return new BoardExport.Scene(boardBackground, elements, frames());
    }

    private static boolean showsThumbnail(BoardItem item) {
        return item.kind == BoardItem.Kind.MARKDOWN || item.kind == BoardItem.Kind.IMAGE
                || item.kind == BoardItem.Kind.PDF;
    }

    private List<ConnectorPath.Jump> connectionJumps(int index, BoardItem rendered) {
        if (!usesJumps(rendered)) return Collections.emptyList();
        boolean previewing = moving != null || !selectionPreview.isEmpty()
                || selectionDrag != null && selectionDrag.active();
        if (!previewing && jumps.containsKey(rendered)) return jumps.get(rendered);
        List<ConnectorPath.Jump> crossings = new ArrayList<>();
        float radius = Math.max(6, rendered.width + 3);
        if (previewing) {
            jumpCandidates.clear();
            jumpCandidates.set(0, visibleItems.size());
        } else {
            rendered.connectorPath.bounds(jumpBounds);
            jumpBounds.inset(-radius, -radius);
            spatial().query(jumpBounds, jumpCandidates);
        }
        for (int other = jumpCandidates.nextSetBit(0); other >= 0; other = jumpCandidates.nextSetBit(other + 1)) {
            BoardItem item = rendered(visibleItems.get(other));
            if (index == other || item.connector == null || item.connector.route == Connector.Route.CURVED
                    || other > index && usesJumps(item)) continue;
            rendered.connectorPath.collectJumps(item.connectorPath, radius, crossings);
        }
        crossings.sort(Comparator.comparingInt((ConnectorPath.Jump jump) -> jump.segment)
                .thenComparingDouble(jump -> jump.offset));
        if (!previewing) jumps.put(rendered, crossings);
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
        if (item.canResize()) {
            item.unrotatedBounds(itemBounds);
            for (int handle = 0; handle < resizeHandleCount(item); handle++) {
                drawHandle(canvas, item.rotatedPoint(resizePoint(itemBounds, handle)), true);
            }
        }
        if (item.canRotate()) {
            PointF handle = rotationHandle(item);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.25f / zoom);
            paint.setColor(Color.BLACK);
            canvas.drawCircle(handle.x, handle.y, 5 / zoom, paint);
            canvas.drawLine(handle.x, handle.y - 5 / zoom, handle.x + 5 / zoom, handle.y - 6 / zoom, paint);
        }
    }

    private static int resizeHandleCount(BoardItem item) {
        return item.kind == BoardItem.Kind.FRAME ? 8 : 4;
    }

    private static PointF resizePoint(RectF bounds, int handle) {
        switch (handle) {
            case 4: return new PointF(bounds.centerX(), bounds.top);
            case 5: return new PointF(bounds.right, bounds.centerY());
            case 6: return new PointF(bounds.centerX(), bounds.bottom);
            case 7: return new PointF(bounds.left, bounds.centerY());
            default:
                return new PointF(handle % 2 == 0 ? bounds.left : bounds.right,
                        handle < 2 ? bounds.top : bounds.bottom);
        }
    }

    private PointF rotationHandle(BoardItem item) {
        item.unrotatedBounds(itemBounds);
        return item.rotatedPoint(new PointF(itemBounds.centerX(), itemBounds.top - 32 / zoom));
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
        return item.anchorWithOffset(port, 11 / zoom);
    }

    private PointF bendHandle(BoardItem resolved) {
        PointF point = resolved.connectorPath.bend();
        int label = resolved.labelAt(point.x, point.y, 5 / zoom);
        if (label >= 0) point.y -= resolved.connector.labels.get(label).lines.length * 9 + 8 / zoom;
        return point;
    }

    private void drawGrid(Canvas canvas) {
        if (gridMode == GridMode.NONE) return;
        float step = GRID_STEP;
        while (step * zoom < 16) {
            step *= 2;
        }
        paint.setColor(Color.luminance(boardBackground) < 0.4f ? 0x66ffffff : 0x43000000);
        paint.setStyle(Paint.Style.FILL);
        float radius = 0.85f / zoom;
        float firstX = (float) Math.floor(visible.left / step) * step;
        float firstY = (float) Math.floor(visible.top / step) * step;
        if (gridMode == GridMode.LINES) {
            paint.setStrokeWidth(0.65f / zoom);
            for (float x = firstX; x <= visible.right; x += step) {
                canvas.drawLine(x, visible.top, x, visible.bottom, paint);
            }
            for (float y = firstY; y <= visible.bottom; y += step) {
                canvas.drawLine(visible.left, y, visible.right, y, paint);
            }
            return;
        }
        for (float y = firstY; y <= visible.bottom; y += step) {
            for (float x = firstX; x <= visible.right; x += step) {
                canvas.drawCircle(x, y, radius, paint);
            }
        }
    }

    private float gridCoordinate(float coordinate) {
        return gridSnapping ? Math.round(coordinate / GRID_STEP) * GRID_STEP : coordinate;
    }

    private int drawingColor() {
        if (tool != Tool.HIGHLIGHTER) return penColor;
        int color = penColor == Color.BLACK ? 0xffffce48 : penColor;
        return (color & 0x00ffffff) | 0x71000000;
    }

    private float drawingWidth() {
        return tool == Tool.HIGHLIGHTER ? Math.max(12f, penWidth * 4f) : penWidth;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int index = event.getActionIndex();
        rememberStylus(event, index);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (!ignoresPalm(event, index) && !usesNativeInput(event, index)) {
                    start(event, index);
                }
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (ignoresPalm(event, index)) {
                    if (gesture == Gesture.NONE && !nativeStrokeActive && event.getPointerCount() == 2
                            && isFinger(event, 1 - index)) {
                        beginPinch(event, 1 - index, index);
                    }
                    break;
                }
                if (gesture == Gesture.NONE && !isFinger(event, index)) {
                    if (!usesNativeInput(event, index)) start(event, index);
                    break;
                }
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
                    if (remaining >= 0 && !requiresTwoFingersForPen()) {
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
        rememberStylus(event, 0);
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

    private void rememberStylus(MotionEvent event, int index) {
        int type = event.getToolType(index);
        if (type == MotionEvent.TOOL_TYPE_STYLUS || type == MotionEvent.TOOL_TYPE_ERASER) stylusSeen = true;
    }

    private boolean ignoresPalm(MotionEvent event, int index) {
        return requiresTwoFingersForPen() && isFinger(event, index);
    }

    private boolean requiresTwoFingersForPen() {
        return (tool == Tool.PEN || tool == Tool.HIGHLIGHTER) && (booxDevice || stylusSeen);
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
        } else if (placement != null && !eraser) {
            gesture = Gesture.PLACE;
        } else if (tool == Tool.HAND || (booxDevice && isFinger(event, index)
                && tool != Tool.SELECT && tool != Tool.FRAME)) {
            gesture = Gesture.PAN;
        } else if (eraser || tool == Tool.ERASER) {
            gesture = Gesture.ERASE;
            erase(startX, startY);
        } else if (tool == Tool.SELECT) {
            startSelection();
            BoardItem chosen = selectedItem();
            boolean blank = gesture == Gesture.PAN || gesture == Gesture.AREA && toggleIndex < 0;
            if (blank || selectionMode == SelectionMode.SINGLE && gesture == Gesture.MOVE
                    && chosen != null && opensEditorOnDoubleTap(chosen)) {
                pressPosition = new PointF(lastX, lastY);
                pendingLongPress = true;
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
            }
        } else if (tool == Tool.PEN || tool == Tool.HIGHLIGHTER) {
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

    private static boolean opensEditorOnDoubleTap(BoardItem item) {
        return item.connector == null && (item.canLabel() || item.isAttachment() || item.kind == BoardItem.Kind.CARD
                || BoardStructure.supports(item.kind));
    }

    private void startSelection() {
        PointF point = new PointF(startX, startY);
        if (selectionMode != SelectionMode.SINGLE) {
            startMultipleSelection();
            return;
        }
        BoardItem chosen = selectedItem();
        if (chosen != null && !isMovementLocked(chosen)) {
            if (chosen.canResize()) {
                chosen.unrotatedBounds(itemBounds);
                for (int handle = 0; handle < resizeHandleCount(chosen); handle++) {
                    if (near(point, chosen.rotatedPoint(resizePoint(itemBounds, handle)), 9 / zoom)) {
                        resizeHandle = handle;
                        gesture = Gesture.RESIZE;
                        return;
                    }
                }
            }
            if (chosen.canRotate() && near(point, rotationHandle(chosen), 9 / zoom)) {
                gesture = Gesture.ROTATE;
                return;
            }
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
        selectionBoundsDirty = true;
        if (!selectedIds.add(item.id) || item.group.isEmpty()) return;
        for (BoardItem other : groups.getOrDefault(item.group, Collections.emptyList())) {
            if (isLayerVisible(other.layer) && !isLayerLocked(other.layer)) selectedIds.add(other.id);
        }
    }

    private void toggleSelection(BoardItem item) {
        selectionBoundsDirty = true;
        if (!isSelected(item)) {
            addToSelection(item);
        } else if (item.group.isEmpty()) {
            selectedIds.remove(item.id);
        } else {
            for (BoardItem other : groups.getOrDefault(item.group, Collections.emptyList())) {
                selectedIds.remove(other.id);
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
        BitSet candidates = nearby(x, y, radius);
        for (int i = candidates.length() - 1; i >= 0; i = candidates.previousSetBit(i - 1)) {
            BoardItem original = visibleItems.get(i);
            if (isLayerLocked(original.layer) || (gesture == Gesture.ERASE && isMovementLocked(original))) continue;
            BoardItem item = resolved(original);
            if (item.hit(x, y, radius) || tool == Tool.SELECT && item.hitsShapeLabel(x, y)) {
                return itemPositions.getOrDefault(original.id, -1);
            }
        }
        return -1;
    }

    private BoardItem findNode(float x, float y, float radius) {
        PointF point = new PointF(x, y);
        BoardItem inside = null;
        float insideArea = Float.POSITIVE_INFINITY;
        BitSet candidates = nearby(x, y, Math.max(radius, 21 / zoom));
        for (int i = candidates.length() - 1; i >= 0; i = candidates.previousSetBit(i - 1)) {
            BoardItem item = visibleItems.get(i);
            if (!item.canConnect()) continue;
            if (item.hit(x, y, radius) || item.hitsShapeLabel(x, y)) return item;
            for (Connector.Port port : SIDES) {
                if (near(point, portHandle(item, port), 9 / zoom)) return item;
            }
            if (item.containsNode(x, y, radius)) {
                item.alignmentBounds(snapCandidate);
                float area = snapCandidate.width() * snapCandidate.height();
                if (area < insideArea) {
                    inside = item;
                    insideArea = area;
                }
            }
        }
        return inside;
    }

    private void beginPinch(MotionEvent event, int first, int second) {
        clearPreview(true);
        pointer = event.getPointerId(first);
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
            case RESIZE:
                if (selectionDragged) updateResize(wx - startX, wy - startY);
                break;
            case ROTATE:
                if (selectionDragged) updateRotation(wx, wy);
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
                if (!isMovementLocked(item) && (moving != null || !selectionPreview.isEmpty()
                        || Math.hypot(dx, dy) * zoom >= 5)) {
                    if (item.from.isEmpty() || item.to.isEmpty()) {
                        if (gridSnapping) {
                            item.alignmentBounds(snapBounds);
                            dx = gridCoordinate(snapBounds.left + dx) - snapBounds.left;
                            dy = gridCoordinate(snapBounds.top + dy) - snapBounds.top;
                        } else if (snappingEnabled) {
                            resolved(item).alignmentBounds(snapBounds);
                            snapBounds.offset(dx, dy);
                            alignment.begin(snapBounds);
                            considerSnapTargets(idsWithFrameContents(Collections.singleton(item.id)));
                            dx += alignment.dx();
                            dy += alignment.dy();
                        }
                        if (item.kind == BoardItem.Kind.FRAME) {
                            previewMovements(withFrameOffsets(Collections.singletonMap(item.id, new PointF(dx, dy))));
                        } else {
                            moving = item.moved(dx, dy);
                        }
                    }
                }
                break;
            default:
                break;
        }
        invalidate();
    }

    private void updateResize(float dx, float dy) {
        BoardItem selected = selectedItem();
        selected.unrotatedBounds(itemBounds);
        PointF dragged = selected.rotatedPoint(resizePoint(itemBounds, resizeHandle));
        dragged.set(gridCoordinate(dragged.x + dx), gridCoordinate(dragged.y + dy));
        if (resizeHandle < 4) {
            moving = selected.resizedFromCorner(resizeHandle, dragged.x, dragged.y);
            return;
        }
        float left = resizeHandle == 7 ? Math.min(itemBounds.right - MIN_FRAME_SIZE, dragged.x) : itemBounds.left;
        float right = resizeHandle == 5 ? Math.max(itemBounds.left + MIN_FRAME_SIZE, dragged.x) : itemBounds.right;
        float top = resizeHandle == 4 ? Math.min(itemBounds.bottom - MIN_FRAME_SIZE, dragged.y) : itemBounds.top;
        float bottom = resizeHandle == 6 ? Math.max(itemBounds.top + MIN_FRAME_SIZE, dragged.y) : itemBounds.bottom;
        moving = selected.resized(left, top, right - left, bottom - top);
    }

    private void updateRotation(float x, float y) {
        BoardItem selected = selectedItem();
        PointF center = selected.center();
        float delta = (float) Math.toDegrees(Math.atan2(y - center.y, x - center.x)
                - Math.atan2(startY - center.y, startX - center.x));
        moving = selected.rotated(selected.rotation + delta);
    }

    private void previewSelectionMove(float dx, float dy) {
        alignment.clear();
        if (selectionDrag == null) selectionDrag = beginSelectionDrag();
        SelectionDrag drag = selectionDrag;
        if ((dx != 0 || dy != 0) && !drag.snapBounds.isEmpty()) {
            if (gridSnapping) {
                dx = gridCoordinate(drag.snapBounds.left + dx) - drag.snapBounds.left;
                dy = gridCoordinate(drag.snapBounds.top + dy) - drag.snapBounds.top;
            } else if (snappingEnabled) {
                snapBounds.set(drag.snapBounds);
                snapBounds.offset(dx, dy);
                alignment.begin(snapBounds);
                considerSnapTargets(drag.snapExclusions);
                dx += alignment.dx();
                dy += alignment.dy();
            }
        }
        drag.dx = dx;
        drag.dy = dy;
    }

    private SelectionDrag beginSelectionDrag() {
        Map<String, PointF> offsets = new HashMap<>();
        PointF offset = new PointF();
        SelectionDrag drag = new SelectionDrag(idsWithFrameContents(selectedIds));
        for (String id : selectedIds) {
            BoardItem item = itemsById.get(id);
            if (item == null || isMovementLocked(item)) continue;
            offsets.put(id, offset);
            if (!item.isAttachedConnector()) {
                item.alignmentBounds(snapCandidate);
                drag.snapBounds.union(snapCandidate);
            }
        }
        for (String id : withFrameOffsets(offsets).keySet()) {
            BoardItem item = itemsById.get(id);
            if (item != null && !isMovementLocked(item)) drag.moved.add(id);
        }
        for (BoardItem item : items) {
            if (item.isAttachedConnector() && drag.moved.contains(item.from) && drag.moved.contains(item.to)
                    && !isMovementLocked(item)) drag.moved.add(item.id);
        }
        for (int index = 0; index < visibleItems.size(); index++) {
            BoardItem item = visibleItems.get(index);
            boolean fromMoves = drag.moved.contains(item.from);
            boolean toMoves = drag.moved.contains(item.to);
            boolean itemMoves = drag.moved.contains(item.id);
            boolean rigid = itemMoves && (item.from.isEmpty() || fromMoves) && (item.to.isEmpty() || toMoves);
            if (rigid) drag.translated.add(item.id);
            if (item.isAttachedConnector() && !rigid && (itemMoves || fromMoves || toMoves)) drag.rerouted.set(index);
            if (isSelected(item)) {
                settled(item).bounds(itemBounds);
                (rigid ? drag.translatedBounds : drag.fixedBounds).union(itemBounds);
            }
        }
        return drag;
    }

    private Map<String, PointF> withFrameOffsets(Map<String, PointF> offsets) {
        Map<String, PointF> expanded = null;
        for (BoardItem frame : items) {
            if (frame.kind != BoardItem.Kind.FRAME || !offsets.containsKey(frame.id)) continue;
            if (expanded == null) expanded = new HashMap<>(offsets);
            PointF offset = offsets.get(frame.id);
            for (BoardItem child : frameContents(frame)) expanded.putIfAbsent(child.id, offset);
        }
        return expanded == null ? offsets : expanded;
    }

    private void considerSnapTargets(Set<String> excluded) {
        float tolerance = 8 / zoom;
        queryBounds.set(worldX(0), worldY(0), worldX(getWidth()), worldY(getHeight()));
        spatial().query(queryBounds, queryCandidates);
        for (int i = queryCandidates.nextSetBit(0); i >= 0; i = queryCandidates.nextSetBit(i + 1)) {
            BoardItem item = visibleItems.get(i);
            if ((!item.canConnect() && item.kind != BoardItem.Kind.FRAME) || excluded.contains(item.id)) continue;
            item.alignmentBounds(snapCandidate);
            if (RectF.intersects(snapCandidate, queryBounds)) alignment.consider(snapCandidate, tolerance);
        }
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
            if (offset != null && (offset.x != 0 || offset.y != 0)) {
                selectionPreview.put(item.id, item.moved(offset.x, offset.y));
            }
        }
    }

    private void commitSelectionMovement() {
        if (selectionPreview.isEmpty() && (selectionDrag == null || !selectionDrag.active())) return;
        record(new ArrayList<>(items));
        for (int i = 0; i < items.size(); i++) items.set(i, displayItem(items.get(i)));
        selectionPreview.clear();
        selectionDrag = null;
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
        area.bounds(queryBounds);
        spatial().query(queryBounds, queryCandidates);
        for (int i = queryCandidates.nextSetBit(0); i >= 0; i = queryCandidates.nextSetBit(i + 1)) {
            BoardItem item = visibleItems.get(i);
            if (!isLayerLocked(item.layer) && !isSelected(item)
                    && settled(item).intersects(area, spatialIndex.bounds(i))) addToSelection(item);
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
            if (snappingEnabled && snapTarget == null && chosen.connector.route == Connector.Route.STRAIGHT) {
                BoardItem fixed = node(startEndpoint ? chosen.to : chosen.from);
                Connector.Port port = startEndpoint ? chosen.connector.toPort : chosen.connector.fromPort;
                PointF opposite = fixed == null ? geometry.connectorPath.point(startEndpoint ? 1 : 0)
                        : lineAnchor(fixed, port, point);
                BoardSnap.alignLine(opposite, point);
            }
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
        BoardItem source = arrowStart;
        snapTarget = findNode(x, y, 16 / zoom);
        if (snapTarget != null && snapTarget == source) {
            if (gesture == Gesture.CONNECT || startPort != Connector.Port.AUTO
                    || source.hit(start.x, start.y, 16 / zoom) || source.hit(x, y, 16 / zoom)
                    || source.hitsShapeLabel(start.x, start.y) || source.hitsShapeLabel(x, y)) {
                shape = null;
                return;
            }
            // A line drawn inside an outline can stay free of the surrounding shape.
            source = null;
            snapTarget = null;
        }
        Connector.Port endPort = snapTarget == null ? Connector.Port.AUTO : nearbyPort(snapTarget, end);
        Connector style = Connector.legacy(arrow, "").withPorts(startPort, endPort);
        if (gesture == Gesture.CONNECT) style = style.withStyle(Connector.Route.ELBOW,
                style.fromHead, style.toHead, style.dashed);
        else if (gridSnapping) {
            if (source == null) start.set(gridCoordinate(start.x), gridCoordinate(start.y));
            if (snapTarget == null) end.set(gridCoordinate(end.x), gridCoordinate(end.y));
            if (source == null && snapTarget == null && start.equals(end)) {
                shape = null;
                return;
            }
        } else if (snappingEnabled && snapTarget == null) {
            BoardSnap.alignLine(source == null ? start : lineAnchor(source, startPort, end), end);
        }
        shape = BoardItem.connection(start, end, penWidth, source, snapTarget, style);
    }

    private static PointF lineAnchor(BoardItem item, Connector.Port port, PointF end) {
        return port == Connector.Port.AUTO ? item.center() : item.anchor(port, end);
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
        for (BoardItem item : visibleItems) {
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
        source.alignmentBounds(size);
        BoardItem.Kind kind = source.isNode() ? source.kind : BoardItem.Kind.RECTANGLE;
        boolean repeatKind = source.isNode() || source.kind == BoardItem.Kind.STICKY
                || source.kind == BoardItem.Kind.CARD;
        float nodeWidth = repeatKind ? Math.max(60, size.width()) : 100;
        float nodeHeight = repeatKind ? Math.max(40, size.height()) : 56;
        float x = start.x + sideX(side) * (size.width() / 2 + nodeWidth / 2 + 50);
        float y = start.y + sideY(side) * (size.height() / 2 + nodeHeight / 2 + 50);
        float left = x - nodeWidth / 2;
        float top = y - nodeHeight / 2;
        if (source.kind == BoardItem.Kind.STICKY) {
            return BoardItem.sticky(left, top, "", source.textStyle, source.fillColor, false)
                    .resized(left, top, nodeWidth, nodeHeight);
        }
        if (source.kind == BoardItem.Kind.CARD) {
            return BoardItem.card(left, top, "", "", source.textStyle, source.fillColor)
                    .resized(left, top, nodeWidth, nodeHeight);
        }
        BoardItem successor = BoardItem.shape(kind, left, top, nodeWidth, nodeHeight, source.isNode() ? source.width : 2);
        return source.isNode() ? successor.withFill(source.fillColor)
                .withStroke(source.strokeColor, source.width).withText("", source.textStyle) : successor;
    }

    private static Connector quickStyle(Connector.Port port) {
        return Connector.legacy(true, "").withPorts(port, Connector.Port.AUTO)
                .withStyle(Connector.Route.ELBOW, Connector.Head.NONE, Connector.Head.ARROW, false);
    }

    private void quickConnect() {
        BoardItem nearest = nextInDirection(arrowStart, startPort);
        record(new ArrayList<>(items));
        if (nearest == null) {
            nearest = nextShape(arrowStart, startPort).withIdentity().withLayer(arrowStart.layer);
            items.add(nearest);
        }
        items.add(identified(BoardItem.connection(arrowStart.center(), nearest.center(), penWidth,
                arrowStart, nearest, quickStyle(startPort)).withLayer(arrowStart.layer)));
        selectSingleOrGroup(items.indexOf(nearest));
        changed();
    }

    private void updateShape(float dx, float dy) {
        alignment.clear();
        if (Math.hypot(dx, dy) * zoom < 4) {
            shape = tool == Tool.FRAME ? BoardItem.frame(gridCoordinate(startX), gridCoordinate(startY),
                    320, 220, getContext().getString(R.string.board_frame)) : null;
            snapTarget = null;
            return;
        }
        if (tool == Tool.ARROW || tool == Tool.LINE) {
            previewConnection(startX + dx, startY + dy, tool == Tool.ARROW);
            return;
        }
        float x = startX;
        float y = startY;
        if (gridSnapping) {
            x = gridCoordinate(x);
            y = gridCoordinate(y);
            dx = gridCoordinate(startX + dx) - x;
            dy = gridCoordinate(startY + dy) - y;
        } else if (snappingEnabled) {
            alignment.begin(startX, startY, startX + dx, startY + dy);
            considerSnapTargets(Collections.emptySet());
            dx += alignment.dx();
            dy += alignment.dy();
        }
        switch (tool) {
            case RECTANGLE: shape = BoardItem.shape(BoardItem.Kind.RECTANGLE, x, y, dx, dy, penWidth); break;
            case ELLIPSE: shape = BoardItem.shape(BoardItem.Kind.ELLIPSE, x, y, dx, dy, penWidth); break;
            case DIAMOND: shape = BoardItem.shape(BoardItem.Kind.DIAMOND, x, y, dx, dy, penWidth); break;
            case DIAGRAM_SHAPE: shape = BoardItem.shape(diagramShape, x, y, dx, dy, penWidth); break;
            case FRAME:
                shape = BoardItem.frame(x + Math.min(dx, 0), y + Math.min(dy, 0),
                        Math.max(MIN_FRAME_SIZE, Math.abs(dx)), Math.max(MIN_FRAME_SIZE, Math.abs(dy)),
                        getContext().getString(R.string.board_frame));
                break;
            default: break;
        }
    }

    private void erase(float x, float y) {
        int hit = findItem(x, y, 12 / zoom);
        if (hit >= 0) {
            if (beforeErase == null) {
                beforeErase = new ArrayList<>(items);
            }
            clearSelection();
            removeItem(items.get(hit));
        }
    }

    private void removeItem(BoardItem item) {
        items.remove(item);
        if (item.canConnect()) {
            items.removeIf(other -> !isLayerLocked(other.layer)
                    && (item.id.equals(other.from) || item.id.equals(other.to)));
        }
        rebuildNodes();
    }

    private void finish() {
        BoardItem tapped = gesture == Gesture.MOVE && moving == null && !selectionDragged ? selectedItem() : null;
        boolean shapeTap = pendingLongPress && tapped != null && opensEditorOnDoubleTap(tapped);
        PointF tapPosition = pressPosition;
        Consumer<PointF> place = gesture == Gesture.PLACE && !selectionDragged ? placement : null;
        PointF placeAt = place == null ? null : new PointF(gridCoordinate(startX), gridCoordinate(startY));
        if (place != null) placement = null;
        if (gesture == Gesture.TOGGLE && !selectionDragged && toggleIndex >= 0) {
            toggleSelection(items.get(toggleIndex));
        } else if (gesture == Gesture.AREA) {
            finishAreaSelection();
        } else if (!selectionPreview.isEmpty() || selectionDrag != null && selectionDrag.active()) {
            commitSelectionMovement();
        } else if (gesture == Gesture.DRAW) {
            addItem(BoardItem.ink(points, drawingWidth(), drawingColor()));
        } else if ((gesture == Gesture.SHAPE || gesture == Gesture.CONNECT) && shape != null) {
            if (gesture == Gesture.CONNECT || tool == Tool.FRAME) selected = items.size();
            addItem(shape.isNode() ? shape.withIdentity() : shape);
        } else if (gesture == Gesture.CONNECT && snapTarget == null) {
            quickConnect();
        } else if (beforeErase != null) {
            record(beforeErase);
            removeEmptyGroups();
            changed();
        } else if (moving != null) {
            BoardItem before = selectedItem();
            if (before != moving && (gesture != Gesture.MOVE || before.x != moving.x || before.y != moving.y)) {
                record(new ArrayList<>(items));
                items.set(selected, moving);
                changed();
            }
        } else if (gesture == Gesture.BEND) {
            tapBend();
        } else if (viewportChanged) {
            viewportUpdated();
        }
        clearPreview(false);
        resetGesture();
        if (place != null) place.accept(placeAt);
        else if (shapeTap) tapShape(tapped, tapPosition);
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
        if (viewportChanged) viewportUpdated();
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
        alignment.clear();
        startPort = Connector.Port.AUTO;
        draggedLabel = -1;
        moving = null;
        selectionPreview.clear();
        selectionDrag = null;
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
            addItem(BoardItem.ink(worldPoints, penWidth, penColor));
            return null;
        }

        ArrayList<BoardItem> previous = new ArrayList<>(items);
        RectF dirty = new RectF();
        Set<BoardItem> erased = new HashSet<>();
        Set<String> erasedNodes = new HashSet<>();
        queryBounds.set(worldPoints.get(0).x, worldPoints.get(0).y, worldPoints.get(0).x, worldPoints.get(0).y);
        for (PointF point : worldPoints) queryBounds.union(point.x, point.y);
        float radius = 12 / zoom;
        queryBounds.inset(-radius, -radius);
        spatial().query(queryBounds, queryCandidates);
        for (int i = queryCandidates.nextSetBit(0); i >= 0; i = queryCandidates.nextSetBit(i + 1)) {
            BoardItem item = visibleItems.get(i);
            if (isMovementLocked(item)) continue;
            BoardItem geometry = settled(item);
            for (PointF point : worldPoints) {
                if (geometry.hit(point.x, point.y, radius)) {
                    erased.add(item);
                    if (item.canConnect()) erasedNodes.add(item.id);
                    break;
                }
            }
        }
        items.removeIf(item -> {
            if (isLayerLocked(item.layer) || !erased.contains(item) && !erasedNodes.contains(item.from)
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
