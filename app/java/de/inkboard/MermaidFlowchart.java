package de.inkboard;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

final class MermaidFlowchart {
    private MermaidFlowchart() {}

    static boolean isNode(BoardItem item) {
        return item.isNode() || item.kind == BoardItem.Kind.NOTE;
    }

    static String fromSelection(List<BoardItem> selection, List<BoardItem> board) {
        Map<String, String> names = new HashMap<>();
        StringBuilder source = new StringBuilder("flowchart TD\n");
        for (BoardItem item : selection) {
            if (!isNode(item)) continue;
            String id = "N" + (names.size() + 1);
            names.put(item.id, id);
            String label = item.text.isEmpty() ? id : escape(item.text);
            source.append("    ").append(id);
            switch (item.kind) {
                case DIAMOND: source.append("{\"").append(label).append("\"}"); break;
                case ROUNDED_RECTANGLE: source.append("(\"").append(label).append("\")"); break;
                case PARALLELOGRAM: source.append("[/\"").append(label).append("\"/]"); break;
                case HEXAGON: source.append("{{\"").append(label).append("\"}}"); break;
                case CYLINDER: source.append("[(\"").append(label).append("\")]"); break;
                case SUBROUTINE: source.append("[[\"").append(label).append("\"]]"); break;
                case STADIUM:
                case ELLIPSE: source.append("([\"").append(label).append("\"])"); break;
                default: source.append("[\"").append(label).append("\"]");
            }
            source.append('\n');
        }
        for (BoardItem item : board) {
            Connector style = item.connector;
            String from = names.get(item.from);
            String to = names.get(item.to);
            if (style == null || from == null || to == null) continue;
            boolean left = style.fromHead != Connector.Head.NONE;
            boolean right = style.toHead != Connector.Head.NONE;
            if (left && !right) {
                String previousFrom = from;
                from = to;
                to = previousFrom;
            }
            source.append("    ").append(from).append(' ');
            Connector.Head head = right ? style.toHead : style.fromHead;
            if (head == Connector.Head.CIRCLE || head == Connector.Head.CROSS) {
                char marker = head == Connector.Head.CIRCLE ? 'o' : 'x';
                if (left && right) source.append(marker);
                source.append(style.dashed ? "-.-" : "--").append(marker);
            } else {
                if (left && right) source.append('<');
                source.append(style.dashed ? (left || right ? "-.->" : "-.-") : (left || right ? "-->" : "---"));
            }
            if (!style.labels.isEmpty()) {
                StringJoiner labels = new StringJoiner("<br/>");
                style.labels.stream().sorted(java.util.Comparator.comparingDouble(label -> label.position))
                        .forEach(label -> labels.add(escape(label.text)));
                source.append("|\"").append(labels).append("\"|");
            }
            source.append(' ').append(to).append('\n');
        }
        return source.toString();
    }

    private static String escape(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n')
                .replace("#", "#35;").replace("&", "#38;").replace("\"", "#34;")
                .replace("<", "#60;").replace(">", "#62;")
                .replace("`", "#96;").replace("\n", "<br/>");
    }
}
