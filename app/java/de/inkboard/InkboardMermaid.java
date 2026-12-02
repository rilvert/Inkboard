package de.inkboard;

import org.json.JSONArray;
import org.json.JSONException;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class InkboardMermaid {
    private static final String PREFIX = "%% inkboard-board-v1 ";
    private static final Pattern SNAPSHOT = Pattern.compile("(?m)^" + PREFIX
            + "([A-Za-z0-9_-]+)[ \\t]*(?:\\r?\\n|$)");

    private InkboardMermaid() {}

    static String encode(List<BoardItem> selection, List<BoardItem> board) throws JSONException {
        Set<String> nodes = new HashSet<>();
        for (BoardItem item : selection) {
            if (MermaidFlowchart.isNode(item)) nodes.add(item.id);
        }
        JSONArray snapshot = new JSONArray();
        for (BoardItem item : board) {
            if (nodes.contains(item.id) || item.connector != null
                    && nodes.contains(item.from) && nodes.contains(item.to)) {
                snapshot.put(item.toJson());
            }
        }
        String encoded = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(snapshot.toString().getBytes(StandardCharsets.UTF_8));
        return MermaidFlowchart.fromSelection(selection, board) + PREFIX + encoded + "\n";
    }

    static String editableSource(String source) {
        return SNAPSHOT.matcher(source).replaceAll("");
    }

    static Matcher snapshotLines(CharSequence source) {
        return SNAPSHOT.matcher(source);
    }

    static BoardClipboard decode(String source) {
        Matcher marker = SNAPSHOT.matcher(source);
        if (!marker.find()) return null;
        String encoded = marker.group(1);
        if (marker.find()) return null;
        try {
            JSONArray snapshot = new JSONArray(new String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8));
            List<BoardItem> items = new ArrayList<>();
            Map<String, BoardItem> nodes = new HashMap<>();
            Set<String> ids = new HashSet<>();
            for (int i = 0; i < snapshot.length(); i++) {
                BoardItem item = BoardItem.fromJson(snapshot.getJSONObject(i));
                if (!ids.add(item.id) || !finiteGeometry(item)) return null;
                if (MermaidFlowchart.isNode(item)) {
                    if (!item.from.isEmpty() || !item.to.isEmpty()) return null;
                    nodes.put(item.id, item);
                } else if (item.connector == null) {
                    return null;
                }
                items.add(item);
            }
            if (nodes.isEmpty()) return null;
            for (BoardItem item : items) {
                if (item.connector != null && (!nodes.containsKey(item.from) || !nodes.containsKey(item.to))) return null;
            }
            // The snapshot describes the generated graph. An edited graph must be imported from its current source.
            String graph = editableSource(source).replace("\r\n", "\n").replace('\r', '\n').trim();
            if (!graph.equals(MermaidFlowchart.fromSelection(items, items).trim())) return null;
            return new BoardClipboard(items, ids, item -> item.connector == null ? item
                    : item.resolveArrow(nodes.get(item.from), nodes.get(item.to)));
        } catch (IllegalArgumentException | JSONException invalid) {
            return null;
        }
    }

    private static boolean finiteGeometry(BoardItem item) {
        return Float.isFinite(item.x) && Float.isFinite(item.y) && Float.isFinite(item.endX)
                && Float.isFinite(item.endY) && Float.isFinite(item.x + item.endX)
                && Float.isFinite(item.y + item.endY) && Float.isFinite(item.width) && item.width > 0
                && (item.connector == null || Float.isFinite(item.connector.bendX)
                && Float.isFinite(item.connector.bendY));
    }
}
