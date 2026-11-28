package de.inkboard;

import android.graphics.PointF;
import android.graphics.RectF;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

final class SelectionLayout {
    enum Action {
        LEFT(true), CENTER_X(true), RIGHT(true), TOP(false), CENTER_Y(false), BOTTOM(false),
        DISTRIBUTE_X(true), DISTRIBUTE_Y(false);

        final boolean horizontal;

        Action(boolean horizontal) { this.horizontal = horizontal; }

        boolean distributes() { return this == DISTRIBUTE_X || this == DISTRIBUTE_Y; }
    }

    private static final class Unit {
        final List<BoardItem> items = new ArrayList<>();
        final RectF bounds = new RectF();
        boolean fixed;
    }

    private final List<Unit> units = new ArrayList<>();

    SelectionLayout(List<BoardItem> selected, Function<BoardItem, BoardItem> geometry,
                    Predicate<BoardItem> locked) {
        Map<String, Unit> grouped = new LinkedHashMap<>();
        RectF itemBounds = new RectF();
        for (BoardItem item : selected) {
            if (item.group.isEmpty() && item.isAttachedConnector()) continue;
            Unit unit = item.group.isEmpty() ? new Unit() : grouped.computeIfAbsent(item.group, id -> new Unit());
            if (unit.items.isEmpty()) units.add(unit);
            unit.items.add(item);
            unit.fixed |= locked.test(item);
            if (!item.isAttachedConnector()) {
                geometry.apply(item).bounds(itemBounds);
                unit.bounds.union(itemBounds);
            }
        }
        // Groups made solely of attached connectors do not provide an alignment reference.
        units.removeIf(unit -> unit.bounds.isEmpty());
    }

    boolean canApply(Action action) {
        return units.size() >= (action.distributes() ? 3 : 2) && units.stream().anyMatch(unit -> !unit.fixed);
    }

    Map<String, PointF> offsets(Action action) {
        Map<String, PointF> offsets = new HashMap<>();
        if (!canApply(action)) return offsets;
        if (action.distributes()) {
            distribute(action.horizontal, offsets);
        } else {
            RectF reference = new RectF();
            for (Unit unit : units) reference.union(unit.bounds);
            Unit fixed = null;
            for (Unit unit : units) {
                if (!unit.fixed) continue;
                if (fixed != null) {
                    fixed = null;
                    break;
                }
                fixed = unit;
            }
            if (fixed != null) reference.set(fixed.bounds);
            float target = alignment(reference, action);
            for (Unit unit : units) {
                if (!unit.fixed) place(unit, target - alignment(unit.bounds, action), action.horizontal, offsets);
            }
        }
        return offsets;
    }

    private static float alignment(RectF bounds, Action action) {
        switch (action) {
            case LEFT: return bounds.left;
            case CENTER_X: return bounds.centerX();
            case RIGHT: return bounds.right;
            case TOP: return bounds.top;
            case CENTER_Y: return bounds.centerY();
            case BOTTOM: return bounds.bottom;
            default: throw new IllegalArgumentException("Expected an alignment action");
        }
    }

    private void distribute(boolean horizontal, Map<String, PointF> offsets) {
        List<Unit> sorted = new ArrayList<>(units);
        sorted.sort(Comparator.comparingDouble(unit ->
                horizontal ? unit.bounds.centerX() : unit.bounds.centerY()));
        int first = 0;
        for (int last = 1; last < sorted.size(); last++) {
            if (!sorted.get(last).fixed && last < sorted.size() - 1) continue;
            float start = end(sorted.get(first), horizontal);
            float usable = start(sorted.get(last), horizontal) - start;
            for (int i = first + 1; i < last; i++) usable -= size(sorted.get(i), horizontal);
            float gap = usable / (last - first);
            for (int i = first + 1; i < last; i++) {
                Unit unit = sorted.get(i);
                start += gap;
                place(unit, start - start(unit, horizontal), horizontal, offsets);
                start += size(unit, horizontal);
            }
            first = last;
        }
    }

    private static float start(Unit unit, boolean horizontal) {
        return horizontal ? unit.bounds.left : unit.bounds.top;
    }

    private static float end(Unit unit, boolean horizontal) {
        return horizontal ? unit.bounds.right : unit.bounds.bottom;
    }

    private static float size(Unit unit, boolean horizontal) {
        return end(unit, horizontal) - start(unit, horizontal);
    }

    private static void place(Unit unit, float delta, boolean horizontal, Map<String, PointF> offsets) {
        if (Math.abs(delta) < 0.001f) return;
        PointF offset = horizontal ? new PointF(delta, 0) : new PointF(0, delta);
        for (BoardItem item : unit.items) offsets.put(item.id, offset);
    }
}
