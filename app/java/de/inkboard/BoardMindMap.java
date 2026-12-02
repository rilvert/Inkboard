package de.inkboard;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class BoardMindMap extends BoardStructure {
    static final int[] COLORS = {0xff202020, 0xff234893, 0xff176f61, 0xffad3428, 0xff956500, 0xff70409d};
    private static final float NODE_WIDTH = 174;
    private static final float NODE_HEIGHT = 42;
    private static final float PADDING = 8;
    private static final float GAP_X = 42;
    private static final float GAP_Y = 24;
    private static final float EXTRA = 20;
    private final Map<String, Node> byId = new LinkedHashMap<>();
    private Map<String, List<Node>> children = Collections.emptyMap();
    private List<Position> positions = Collections.emptyList();
    private float width, height;
    boolean vertical;
    final Node root;

    static final class Node {
        final String id;
        String parent, label;
        boolean collapsed;
        int color;
        int shape;

        Node(String id, String parent, String label) {
            this.id = id;
            this.parent = parent;
            this.label = label;
        }

        Node(JSONObject data) {
            id = data.optString("id");
            parent = data.optString("parent");
            label = data.optString("label");
            collapsed = data.optBoolean("collapsed");
            color = Math.max(0, Math.min(data.optInt("color"), COLORS.length - 1));
            shape = Math.max(0, Math.min(data.optInt("shape"), 2));
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject().put("id", id).put("parent", parent).put("label", label)
                    .put("collapsed", collapsed).put("color", color).put("shape", shape);
        }
    }

    private static final class Position {
        final Node node;
        final Position parent;
        final int depth;
        final RectF rect = new RectF();
        int slot, extent, hidden;

        Position(Node node, Position parent) {
            this.node = node;
            this.parent = parent;
            depth = parent == null ? 0 : parent.depth + 1;
        }
    }

    BoardMindMap(JSONObject data) {
        vertical = data.optBoolean("vertical");
        JSONArray array = data.optJSONArray("nodes");
        if (array != null) {
            for (int i = 0; i < array.length(); i++) {
                JSONObject value = array.optJSONObject(i);
                if (value == null) continue;
                Node node = new Node(value);
                if (!node.id.isEmpty()) byId.putIfAbsent(node.id, node);
            }
        }
        root = byId.isEmpty() ? new Node(UUID.randomUUID().toString(), "", "") : byId.values().iterator().next();
        byId.putIfAbsent(root.id, root);
        root.parent = "";
        fixParents();
        layout();
    }

    private void fixParents() {
        // Reattach any orphaned or cyclic component from a damaged board to the root.
        Set<String> valid = new HashSet<>();
        valid.add(root.id);
        for (Node node : byId.values()) {
            Set<String> visited = new HashSet<>();
            Node cursor = node;
            while (cursor != null && !valid.contains(cursor.id) && visited.add(cursor.id)) {
                Node parent = byId.get(cursor.parent);
                if (parent == null || visited.contains(parent.id)) cursor.parent = root.id;
                cursor = byId.get(cursor.parent);
            }
            valid.addAll(visited);
        }
    }

    @Override JSONObject toJson() throws JSONException {
        JSONArray array = new JSONArray();
        for (Node node : byId.values()) array.put(node.toJson());
        return new JSONObject().put("nodes", array).put("vertical", vertical);
    }

    void layout() {
        children = new HashMap<>();
        for (Node node : byId.values()) {
            children.computeIfAbsent(node.parent, key -> new ArrayList<>()).add(node);
        }
        positions = new ArrayList<>();
        Position rootPosition = new Position(root, null);
        Deque<Position> pending = new ArrayDeque<>();
        pending.push(rootPosition);
        int slot = 0;
        int maxDepth = 0;
        while (!pending.isEmpty()) {
            Position position = pending.pop();
            positions.add(position);
            maxDepth = Math.max(maxDepth, position.depth);
            List<Node> branches = children(position.node);
            if (branches.isEmpty() || position.node.collapsed) {
                position.slot = slot++;
                position.extent = 1;
                if (position.node.collapsed) position.hidden = descendants(position.node).size();
            } else {
                for (int i = branches.size() - 1; i >= 0; i--) {
                    pending.push(new Position(branches.get(i), position));
                }
            }
        }
        for (int i = positions.size() - 1; i >= 0; i--) {
            Position position = positions.get(i);
            float offset = position.slot + (position.extent - 1) / 2f;
            float x = PADDING + (vertical ? offset : position.depth) * (NODE_WIDTH + GAP_X);
            float y = PADDING + (vertical ? position.depth : offset) * (NODE_HEIGHT + GAP_Y);
            position.rect.set(x, y, x + NODE_WIDTH, y + NODE_HEIGHT);
            if (position.parent != null) {
                position.parent.slot = position.slot;
                position.parent.extent += position.extent;
            }
        }
        width = 2 * PADDING + NODE_WIDTH + (vertical ? slot - 1 : maxDepth) * (NODE_WIDTH + GAP_X)
                + (vertical ? 0 : EXTRA);
        height = 2 * PADDING + NODE_HEIGHT + (vertical ? maxDepth : slot - 1) * (NODE_HEIGHT + GAP_Y)
                + (vertical ? EXTRA : 0);
    }

    List<Node> children(Node parent) {
        return children.getOrDefault(parent.id, Collections.emptyList());
    }

    Set<String> descendants(Node node) {
        Set<String> descendants = new HashSet<>();
        Deque<Node> pending = new ArrayDeque<>(children(node));
        while (!pending.isEmpty()) {
            Node child = pending.removeFirst();
            descendants.add(child.id);
            pending.addAll(children(child));
        }
        return descendants;
    }

    List<Node> visibleNodes() {
        List<Node> nodes = new ArrayList<>();
        for (Position position : positions) nodes.add(position.node);
        return nodes;
    }

    List<Node> parentChoices(Node node) {
        Set<String> rejected = descendants(node);
        rejected.add(node.id);
        List<Node> choices = new ArrayList<>();
        for (Node candidate : byId.values()) {
            if (!rejected.contains(candidate.id)) choices.add(candidate);
        }
        return choices;
    }

    Node parent(Node node) {
        return byId.get(node.parent);
    }

    Node add(Node parent, String label) {
        Node node = new Node(UUID.randomUUID().toString(), parent.id, label);
        node.color = parent.color;
        byId.put(node.id, node);
        parent.collapsed = false;
        layout();
        return node;
    }

    void remove(Node node) {
        if (node == root) return;
        byId.keySet().removeAll(descendants(node));
        byId.remove(node.id);
        layout();
    }

    void move(Node node, int offset) {
        Node parent = parent(node);
        if (parent == null) return;
        List<Node> siblings = children(parent);
        int index = siblings.indexOf(node);
        int target = index + offset;
        if (target < 0 || target >= siblings.size()) return;
        Node neighbor = siblings.get(target);
        List<Node> order = new ArrayList<>(byId.values());
        Collections.swap(order, order.indexOf(node), order.indexOf(neighbor));
        byId.clear();
        for (Node ordered : order) byId.put(ordered.id, ordered);
        layout();
    }

    void reparent(Node node, Node parent) {
        if (node == root || node == parent || descendants(node).contains(parent.id)) return;
        node.parent = parent.id;
        parent.collapsed = false;
        layout();
    }

    @Override float width() { return width; }
    @Override float height() { return height; }

    @Override void draw(Canvas canvas, Paint paint, RectF bounds) {
        canvas.save();
        canvas.translate(bounds.left, bounds.top);
        Path path = new Path();
        for (Position position : positions) {
            if (position.parent != null) drawConnector(canvas, paint, path, position);
        }
        for (Position position : positions) drawNode(canvas, paint, position);
        canvas.restore();
        paint.setTypeface(Typeface.DEFAULT);
    }

    private void drawConnector(Canvas canvas, Paint paint, Path path, Position position) {
        RectF start = position.parent.rect;
        RectF end = position.rect;
        path.reset();
        if (vertical) {
            float middle = (start.bottom + end.top) / 2;
            path.moveTo(start.centerX(), start.bottom);
            path.cubicTo(start.centerX(), middle, end.centerX(), middle, end.centerX(), end.top);
        } else {
            float middle = (start.right + end.left) / 2;
            path.moveTo(start.right, start.centerY());
            path.cubicTo(middle, start.centerY(), middle, end.centerY(), end.left, end.centerY());
        }
        stroke(paint, COLORS[position.node.color]);
        paint.setStrokeWidth(1.75f);
        canvas.drawPath(path, paint);
    }

    private void drawNode(Canvas canvas, Paint paint, Position position) {
        Node node = position.node;
        RectF rect = position.rect;
        if (canvas.quickReject(rect.left - EXTRA, rect.top - EXTRA, rect.right + EXTRA, rect.bottom + EXTRA)) return;
        int color = COLORS[node.color];
        boolean central = node == root;
        boolean underline = node.shape == 2 && !central;
        float radius = node.shape == 1 ? 0 : 7;
        if (underline) {
            stroke(paint, color);
            canvas.drawLine(rect.left, rect.bottom, rect.right, rect.bottom, paint);
        } else {
            box(canvas, paint, rect, radius, central ? color : Color.WHITE, color);
        }
        String label = node.label.isEmpty() ? (central ? "◆" : "•") : node.label;
        line(canvas, paint, label, rect.left + 12, rect.centerY(), rect.width() - 24, 15,
                central ? Color.WHITE : color, central);
        if (position.hidden > 0) {
            line(canvas, paint, "+" + position.hidden, vertical ? rect.left + 8 : rect.right + 4,
                    vertical ? rect.bottom + 12 : rect.centerY(), vertical ? rect.width() - 16 : EXTRA, 11, color, true);
        }
    }

    @Override String searchText() {
        StringBuilder text = new StringBuilder();
        for (Node node : byId.values()) append(text, node.label);
        return text.toString();
    }
}
