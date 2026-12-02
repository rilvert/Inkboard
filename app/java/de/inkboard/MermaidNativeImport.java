package de.inkboard;

import android.graphics.PointF;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class MermaidNativeImport {
    private static final float LAYOUT_SCALE = 1.25f;

    private MermaidNativeImport() {}

    static BoardClipboard flowchart(JSONObject graph) throws JSONException {
        if (graph == null) return null;
        JSONArray nodes = graph.getJSONArray("nodes");
        JSONArray links = graph.getJSONArray("links");
        if (nodes.length() == 0 || nodes.length() + links.length() > 3000) return null;

        List<BoardItem> items = new ArrayList<>();
        Map<String, BoardItem> byName = new HashMap<>();
        Map<String, BoardItem> byId = new HashMap<>();
        Set<String> selected = new HashSet<>();
        for (int i = 0; i < nodes.length(); i++) {
            JSONObject node = nodes.getJSONObject(i);
            String id = node.getString("id");
            String label = node.getString("label");
            BoardItem.Kind kind = BoardItem.Kind.valueOf(node.getString("kind"));
            float width = coordinate(node, "width");
            float height = coordinate(node, "height");
            if (id.isEmpty() || width <= 0 || height <= 0 || label.length() > 20000 || byName.containsKey(id)) return null;
            BoardItem item = BoardItem.shape(kind, coordinate(node, "x"), coordinate(node, "y"), width, height, 2);
            if (!item.isNode()) return null;
            item = item.withIdentity().withText(label);
            items.add(item);
            byName.put(id, item);
            byId.put(item.id, item);
            selected.add(item.id);
        }
        for (int i = 0; i < links.length(); i++) {
            JSONObject link = links.getJSONObject(i);
            BoardItem from = byName.get(link.getString("from"));
            BoardItem to = byName.get(link.getString("to"));
            float width = (float) link.getDouble("width");
            String label = link.getString("label");
            if (from == null || to == null || label.length() > 20000 || !(width >= 1 && width <= 8)) return null;
            PointF start = from.center();
            PointF end = to.center();
            PointF bend = new PointF(coordinate(link, "bendX"), coordinate(link, "bendY"));
            boolean curved = from == to || offAxis(start, end, bend);
            Connector style = Connector.legacy(false, label).withStyle(
                    curved ? Connector.Route.CURVED : Connector.Route.STRAIGHT,
                    Connector.Head.valueOf(link.getString("fromHead")),
                    Connector.Head.valueOf(link.getString("toHead")), link.getBoolean("dashed"));
            if (curved) style = style.withBend(bend);
            items.add(BoardItem.connection(start, end, width, from, to, style).withIdentity());
        }
        return new BoardClipboard(items, selected, item -> item.connector == null ? item
                : item.resolveArrow(byId.get(item.from), byId.get(item.to)));
    }

    private static float coordinate(JSONObject data, String key) throws JSONException {
        double value = data.getDouble(key);
        if (!Double.isFinite(value) || Math.abs(value) > 1_000_000) throw new JSONException("Invalid diagram geometry");
        return (float) value * LAYOUT_SCALE;
    }

    private static boolean offAxis(PointF start, PointF end, PointF bend) {
        float dx = end.x - start.x;
        float dy = end.y - start.y;
        double length = Math.hypot(dx, dy);
        return length > 0 && Math.abs(dx * (bend.y - start.y) - dy * (bend.x - start.x)) > 2 * length;
    }
}
