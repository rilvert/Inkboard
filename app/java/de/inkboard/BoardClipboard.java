package de.inkboard;

import android.graphics.PointF;
import android.graphics.RectF;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

final class BoardClipboard {
    private final List<BoardItem> items = new ArrayList<>();
    private final RectF bounds = new RectF();

    BoardClipboard(List<BoardItem> board, Set<String> selected, Function<BoardItem, BoardItem> geometry) {
        RectF area = new RectF();
        for (BoardItem item : board) {
            boolean from = selected.contains(item.from);
            boolean to = selected.contains(item.to);
            if (!selected.contains(item.id) && !(from && to)) continue;
            BoardItem visible = geometry.apply(item);
            items.add(item.clipboardItem(visible, from ? item.from : "", to ? item.to : ""));
            visible.bounds(area);
            bounds.union(area);
        }
    }

    PointF center() {
        return new PointF(bounds.centerX(), bounds.centerY());
    }

    float width() { return bounds.width(); }
    float height() { return bounds.height(); }

    List<BoardItem> pasteAt(PointF position) {
        return pasteAt(position, false);
    }

    List<BoardItem> pasteAt(PointF position, boolean preserveLocks) {
        float dx = position.x - bounds.centerX();
        float dy = position.y - bounds.centerY();
        Map<String, String> ids = new HashMap<>();
        Map<String, String> groups = new HashMap<>();
        Map<String, Integer> groupSizes = new HashMap<>();
        for (BoardItem item : items) {
            ids.put(item.id, UUID.randomUUID().toString());
            if (!item.group.isEmpty()) groupSizes.merge(item.group, 1, Integer::sum);
        }

        List<BoardItem> pasted = new ArrayList<>(items.size());
        for (BoardItem item : items) {
            String group = groupSizes.getOrDefault(item.group, 0) < 2 ? "" : groups.computeIfAbsent(
                    item.group, ignored -> UUID.randomUUID().toString());
            pasted.add(item.pasted(ids.get(item.id), group, ids.getOrDefault(item.from, ""),
                    ids.getOrDefault(item.to, ""), dx, dy).withLock(preserveLocks && item.locked));
        }
        return pasted;
    }
}
