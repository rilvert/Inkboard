package de.inkboard;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

final class BoardView extends View {
    enum Tool { SELECT, HAND, PEN, RECTANGLE, ELLIPSE, LINE, ERASER }
    private enum Gesture { NONE, PAN, PINCH, DRAW, SHAPE, ERASE, MOVE }

    private static final float MIN_ZOOM = 0.15f;
    private static final float MAX_ZOOM = 8f;
    private static final int HISTORY_LIMIT = 40;

    private final float density;
    private final boolean booxDevice;
    private final Runnable onEdit;
    private final Runnable onInteraction;
    private final ArrayList<BoardItem> items;
    private final ArrayDeque<ArrayList<BoardItem>> undo = new ArrayDeque<>();
    private final ArrayDeque<ArrayList<BoardItem>> redo = new ArrayDeque<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF itemBounds = new RectF();
    private final RectF visible = new RectF();
    private final Path preview = new Path();
    private final ArrayList<PointF> points = new ArrayList<>();

    private Tool tool = Tool.PEN;
    private Gesture gesture = Gesture.NONE;
    private float centerX, centerY, zoom;
    private float startX, startY, lastX, lastY, lastSpan;
    private float penWidth = 3f;
    private int pointer = -1, secondPointer = -1, selected = -1;
    private boolean nativeStylus;
    private boolean viewportChanged;
    private BoardItem shape, moving;
    private ArrayList<BoardItem> beforeErase;

    BoardView(Context context, BoardStore.State state, boolean booxDevice,
              Runnable onEdit, Runnable onInteraction) {
        super(context);
        this.booxDevice = booxDevice;
        this.onEdit = onEdit;
        this.onInteraction = onInteraction;
        density = getResources().getDisplayMetrics().density;
        items = new ArrayList<>(state.items);
        centerX = state.centerX;
        centerY = state.centerY;
        zoom = clampZoom(state.zoom);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        setContentDescription(context.getString(R.string.canvas));
    }

    void setTool(Tool next) {
        cancelGesture();
        tool = next;
        if (tool != Tool.SELECT) {
            selected = -1;
        }
        invalidate();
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
        selected = -1;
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
                item.bounds(itemBounds);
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
        while (hasNoteAt(x, y)) {
            x += 24;
            y += 24;
        }
        addItem(BoardItem.note(x, y, text));
        selected = items.size() - 1;
        onInteraction.run();
    }

    private boolean hasNoteAt(float x, float y) {
        for (BoardItem item : items) {
            if (item.kind == BoardItem.Kind.NOTE && item.x == x && item.y == y) {
                return true;
            }
        }
        return false;
    }

    BoardItem selectedNote() {
        if (selected < 0 || items.get(selected).kind != BoardItem.Kind.NOTE) {
            return null;
        }
        return items.get(selected);
    }

    void editNote(BoardItem note, String text) {
        int index = items.indexOf(note);
        if (index >= 0 && !note.text.equals(text)) {
            record(new ArrayList<>(items));
            items.set(index, BoardItem.note(note.x, note.y, text));
            changed();
        }
    }

    private void addItem(BoardItem item) {
        record(new ArrayList<>(items));
        items.add(item);
        changed();
    }

    private void changed() {
        invalidate();
        onEdit.run();
    }

    private float scale() { return density * zoom; }
    private float worldX(float x) { return centerX + (x - getWidth() / 2f) / scale(); }
    private float worldY(float y) { return centerY + (y - getHeight() / 2f) / scale(); }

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
        for (int index = 0; index < items.size(); index++) {
            BoardItem item = index == selected && moving != null ? moving : items.get(index);
            item.bounds(itemBounds);
            if (RectF.intersects(itemBounds, visible)) {
                item.draw(canvas, paint);
                if (index == selected) {
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(1.5f / zoom);
                    paint.setColor(0xff606060);
                    itemBounds.inset(-5 / zoom, -5 / zoom);
                    canvas.drawRect(itemBounds, paint);
                }
            }
        }
        if (shape != null) {
            shape.draw(canvas, paint);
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
                if (gesture != Gesture.NONE && secondPointer < 0 && isFinger(event, index)) {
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

    private boolean usesNativeInput(MotionEvent event, int index) {
        return nativeStylus && event.getToolType(index) == MotionEvent.TOOL_TYPE_STYLUS
                && (event.getButtonState() & MotionEvent.BUTTON_STYLUS_PRIMARY) == 0;
    }

    private static boolean isFinger(MotionEvent event, int index) {
        return event.getToolType(index) == MotionEvent.TOOL_TYPE_FINGER;
    }

    private void start(MotionEvent event, int index) {
        pointer = event.getPointerId(index);
        lastX = event.getX(index);
        lastY = event.getY(index);
        startX = worldX(lastX);
        startY = worldY(lastY);
        boolean eraser = event.getToolType(index) == MotionEvent.TOOL_TYPE_ERASER
                || (event.getButtonState() & MotionEvent.BUTTON_STYLUS_PRIMARY) != 0;
        if (tool == Tool.HAND || (booxDevice && isFinger(event, index) && tool != Tool.SELECT)) {
            gesture = Gesture.PAN;
        } else if (eraser || tool == Tool.ERASER) {
            gesture = Gesture.ERASE;
            erase(startX, startY);
        } else if (tool == Tool.SELECT) {
            selected = findItem(startX, startY, 12 / zoom);
            gesture = selected >= 0 ? Gesture.MOVE : Gesture.PAN;
        } else if (tool == Tool.PEN) {
            gesture = Gesture.DRAW;
            points.add(new PointF(startX, startY));
            preview.moveTo(startX, startY);
        } else {
            gesture = Gesture.SHAPE;
        }
        onInteraction.run();
        invalidate();
    }

    private int findItem(float x, float y, float radius) {
        for (int i = items.size() - 1; i >= 0; i--) {
            if (items.get(i).hit(x, y, radius)) {
                return i;
            }
        }
        return -1;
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
        switch (gesture) {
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
                moving = dx == 0 && dy == 0 ? null : items.get(selected).moved(dx, dy);
                break;
            default:
                break;
        }
        invalidate();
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

    private void updateShape(float dx, float dy) {
        if (Math.hypot(dx, dy) * zoom < 4) {
            shape = null;
            return;
        }
        BoardItem.Kind kind = tool == Tool.RECTANGLE ? BoardItem.Kind.RECTANGLE
                : tool == Tool.ELLIPSE ? BoardItem.Kind.ELLIPSE : BoardItem.Kind.LINE;
        shape = BoardItem.shape(kind, startX, startY, dx, dy, penWidth);
    }

    private void erase(float x, float y) {
        int hit = findItem(x, y, 12 / zoom);
        if (hit >= 0) {
            if (beforeErase == null) {
                beforeErase = new ArrayList<>(items);
            }
            items.remove(hit);
            selected = -1;
        }
    }

    private void finish() {
        if (gesture == Gesture.DRAW) {
            addItem(BoardItem.ink(points, penWidth));
        } else if (gesture == Gesture.SHAPE && shape != null) {
            addItem(shape);
        } else if (beforeErase != null) {
            record(beforeErase);
            changed();
        } else if (moving != null) {
            record(new ArrayList<>(items));
            items.set(selected, moving);
            changed();
        } else if (viewportChanged) {
            changed();
        }
        clearPreview(false);
        resetGesture();
    }

    void cancelGesture() {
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
        }
        beforeErase = null;
        shape = null;
        moving = null;
        points.clear();
        preview.reset();
    }

    private void resetGesture() {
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
        Iterator<BoardItem> iterator = items.iterator();
        while (iterator.hasNext()) {
            BoardItem item = iterator.next();
            for (PointF point : worldPoints) {
                if (item.hit(point.x, point.y, 12 / zoom)) {
                    item.bounds(itemBounds);
                    dirty.union(itemBounds);
                    iterator.remove();
                    break;
                }
            }
        }
        if (dirty.isEmpty()) {
            return null;
        }
        selected = -1;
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
