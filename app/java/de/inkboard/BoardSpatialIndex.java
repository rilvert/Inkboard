package de.inkboard;

import android.graphics.RectF;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Bounds in draw order, with a sparse grid for viewport and hit-test queries. */
final class BoardSpatialIndex {
    private static final float CELL_SIZE = 512;
    private static final int MAX_ITEM_CELLS = 24;
    private final Map<Long, List<Integer>> cells = new HashMap<>();
    private final List<Integer> spanning = new ArrayList<>();
    private final RectF extent = new RectF();
    private final List<RectF> bounds = new ArrayList<>();

    void rebuild(List<BoardItem> items, Function<BoardItem, BoardItem> geometry) {
        cells.clear();
        spanning.clear();
        extent.setEmpty();
        bounds.clear();
        for (BoardItem item : items) append(geometry.apply(item));
    }

    void append(BoardItem item) {
        int position = bounds.size();
        RectF box = new RectF();
        item.bounds(box);
        bounds.add(box);
        if (position == 0) extent.set(box);
        else {
            extent.union(box.left, box.top);
            extent.union(box.right, box.bottom);
        }
        int left = cell(box.left), right = cell(box.right), top = cell(box.top), bottom = cell(box.bottom);
        if (cellCount(left, right, top, bottom) > MAX_ITEM_CELLS) {
            spanning.add(position);
            return;
        }
        for (int y = top; y <= bottom; y++) {
            for (int x = left; x <= right; x++) {
                cells.computeIfAbsent(key(x, y), unused -> new ArrayList<>()).add(position);
            }
        }
    }

    RectF bounds(int index) { return bounds.get(index); }

    void extent(RectF result) { result.set(extent); }

    void query(RectF area, BitSet result) {
        result.clear();
        if (bounds.isEmpty() || !overlaps(extent, area)) return;
        int left = cell(area.left), right = cell(area.right), top = cell(area.top), bottom = cell(area.bottom);
        if (cellCount(left, right, top, bottom) > cells.size() + 16L) {
            for (int i = 0; i < bounds.size(); i++) if (overlaps(bounds.get(i), area)) result.set(i);
            return;
        }
        addOverlaps(spanning, area, result);
        for (int y = top; y <= bottom; y++) {
            for (int x = left; x <= right; x++) {
                List<Integer> bucket = cells.get(key(x, y));
                if (bucket != null) addOverlaps(bucket, area, result);
            }
        }
    }

    private void addOverlaps(List<Integer> indices, RectF area, BitSet result) {
        for (int index : indices) if (overlaps(bounds.get(index), area)) result.set(index);
    }

    private static boolean overlaps(RectF box, RectF area) {
        return box.left <= area.right && box.right >= area.left
                && box.top <= area.bottom && box.bottom >= area.top;
    }

    private static int cell(float value) { return (int) Math.floor(value / CELL_SIZE); }

    private static long key(int x, int y) { return ((long) x << 32) | (y & 0xffffffffL); }

    private static long cellCount(int left, int right, int top, int bottom) {
        long columns = (long) right - left + 1;
        long rows = (long) bottom - top + 1;
        return columns > Integer.MAX_VALUE || rows > Integer.MAX_VALUE ? Long.MAX_VALUE : columns * rows;
    }
}
