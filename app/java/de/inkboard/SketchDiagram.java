package de.inkboard;

import android.graphics.PointF;
import android.graphics.RectF;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class SketchDiagram {
    private static final float MAX_JOIN_GAP = 26;
    private static final int MAX_OUTLINE_STROKES = 6;

    static final class Plan {
        final List<Conversion> elements = new ArrayList<>();
        final List<Label> labels = new ArrayList<>();
    }

    static final class Label {
        final BoardItem target;
        final List<BoardItem> ink = new ArrayList<>();
        final RectF bounds = new RectF();
        final ConnectorPath path;

        Label(BoardItem target, ConnectorPath path) {
            this.target = target;
            this.path = path;
        }

        void add(Stroke stroke) {
            if (ink.isEmpty()) bounds.set(stroke.bounds);
            else {
                bounds.union(stroke.bounds.left, stroke.bounds.top);
                bounds.union(stroke.bounds.right, stroke.bounds.bottom);
            }
            ink.add(stroke.item);
        }

        BoardItem apply(String text) {
            if (path == null) return target.withText(text);
            float at = path.fractionNear(bounds.centerX(), bounds.centerY());
            return target.withConnector(target.connector.withLabel(target.connector.labels.size(), text, at),
                    target.width);
        }
    }

    static final class Conversion {
        final BoardItem item;
        final List<BoardItem> originals = new ArrayList<>();

        Conversion(BoardItem item, List<Stroke> strokes) {
            this.item = item.withIdentity().withGroup(strokes.get(0).item.group);
            for (Stroke stroke : strokes) originals.add(stroke.item);
        }
    }

    private static final class Stroke {
        final BoardItem item;
        final List<PointF> points;
        final RectF bounds;
        final float span, length;
        final List<PointF> simplified;

        Stroke(BoardItem item) {
            this.item = item;
            points = item.inkPoints();
            bounds = bounds(points);
            span = distance(first(points), last(points));
            float total = 0;
            for (int i = 1; i < points.size(); i++) total += distance(points.get(i - 1), points.get(i));
            length = total;
            simplified = span < 6 ? Collections.emptyList()
                    : simplified(points, Math.max(2, Math.min(6, span * 0.035f)));
        }
    }

    private static final class End {
        final Stroke stroke;
        final PointF point;
        final boolean reverse;
        End opposite, nearest;
        float gap = Float.POSITIVE_INFINITY;

        End(Stroke stroke, boolean reverse) {
            this.stroke = stroke;
            this.reverse = reverse;
            point = reverse ? last(stroke.points) : first(stroke.points);
        }
    }

    private static final class Outline {
        final List<Stroke> strokes;
        final RectF bounds;
        final BoardItem.Kind kind;

        Outline(List<Stroke> strokes, RectF bounds, BoardItem.Kind kind) {
            this.strokes = strokes;
            this.bounds = bounds;
            this.kind = kind;
        }
    }

    private static final class Shaft {
        final PointF start, end, bend;
        final float length;
        final boolean arrow;

        Shaft(List<PointF> points, boolean arrow) {
            start = first(points);
            end = last(points);
            bend = points.size() == 3 ? points.get(1) : null;
            length = bend == null ? distance(start, end) : distance(start, bend) + distance(bend, end);
            this.arrow = arrow;
        }
    }

    private SketchDiagram() {}

    static Plan recognize(List<BoardItem> ink, Collection<BoardItem> existingNodes,
                          Map<BoardItem, ConnectorPath> existingEdges) {
        List<Stroke> strokes = new ArrayList<>();
        for (BoardItem item : ink) strokes.add(new Stroke(item));

        Plan plan = new Plan();
        List<BoardItem> nodes = new ArrayList<>(existingNodes);
        Set<Stroke> used = new HashSet<>();
        List<Outline> outlines = outlines(strokes);
        outlines.sort(Comparator.comparingDouble((Outline outline) -> outline.bounds.width()
                * outline.bounds.height()).reversed());
        for (Outline outline : outlines) {
            if (outline.strokes.stream().anyMatch(used::contains)) continue;
            if (outline.strokes.stream().allMatch(stroke -> containingNode(stroke, nodes) != null)) continue;
            RectF box = outline.bounds;
            BoardItem shape = BoardItem.shape(outline.kind, box.left, box.top, box.width(), box.height(),
                    outline.strokes.get(0).item.width);
            Conversion conversion = new Conversion(shape, outline.strokes);
            plan.elements.add(conversion);
            nodes.add(conversion.item);
            used.addAll(outline.strokes);
        }

        List<Stroke> open = new ArrayList<>();
        Map<BoardItem, Label> nodeLabels = new LinkedHashMap<>();
        for (Stroke stroke : strokes) {
            if (used.contains(stroke)) continue;
            BoardItem node = containingNode(stroke, nodes);
            if (node == null) {
                if (!stroke.simplified.isEmpty()) open.add(stroke);
            } else if (node.isNode() && !node.locked && node.text.isEmpty()) {
                nodeLabels.computeIfAbsent(node, target -> new Label(target, null)).add(stroke);
            }
        }
        for (Label label : nodeLabels.values()) {
            if (Math.max(label.bounds.width(), label.bounds.height()) >= 7) plan.labels.add(label);
        }
        List<Label> edgeLabels = recognizeConnections(open, nodes, used, plan.elements);
        existingEdges.forEach((target, path) -> edgeLabels.add(new Label(target, path)));
        for (Stroke stroke : strokes) {
            if (!used.contains(stroke) && containingNode(stroke, nodes) == null) addEdgeLabel(stroke, edgeLabels);
        }
        for (Label label : edgeLabels) {
            if (!label.ink.isEmpty() && Math.max(label.bounds.width(), label.bounds.height()) >= 7) {
                plan.labels.add(label);
            }
        }
        return plan;
    }

    private static List<Outline> outlines(List<Stroke> strokes) {
        List<Outline> outlines = new ArrayList<>();
        List<End> ends = new ArrayList<>();
        for (Stroke stroke : strokes) {
            float size = Math.min(stroke.bounds.width(), stroke.bounds.height());
            if (stroke.span <= Math.min(38, Math.max(9, size * 0.40f))) {
                Outline outline = outline(Collections.singletonList(stroke), stroke.points);
                if (outline != null) {
                    outlines.add(outline);
                    continue;
                }
            }
            if (stroke.span < 12 || stroke.span < stroke.length * 0.25f) continue;
            End start = new End(stroke, false);
            End end = new End(stroke, true);
            start.opposite = end;
            end.opposite = start;
            ends.add(start);
            ends.add(end);
        }

        // Join mutual nearest endpoints so a stroke can belong to at most one outline.
        ends.sort(Comparator.comparingDouble(end -> end.point.x));
        for (int i = 0; i < ends.size(); i++) {
            End first = ends.get(i);
            for (int j = i + 1; j < ends.size(); j++) {
                End last = ends.get(j);
                if (last.point.x - first.point.x > MAX_JOIN_GAP) break;
                if (first.stroke == last.stroke || !first.stroke.item.group.equals(last.stroke.item.group)) continue;
                float gap = distance(first.point, last.point);
                float limit = Math.min(MAX_JOIN_GAP, Math.max(6, Math.min(first.stroke.span, last.stroke.span) * 0.32f));
                if (gap > limit) continue;
                if (gap < first.gap) {
                    first.gap = gap;
                    first.nearest = last;
                }
                if (gap < last.gap) {
                    last.gap = gap;
                    last.nearest = first;
                }
            }
        }

        Set<Stroke> visited = new HashSet<>();
        for (End end : ends) {
            List<Stroke> loop = new ArrayList<>();
            List<PointF> points = new ArrayList<>();
            End next = end;
            while (next != null && loop.size() < MAX_OUTLINE_STROKES && visited.add(next.stroke)) {
                loop.add(next.stroke);
                List<PointF> segment = next.stroke.points;
                for (int i = 0; i < segment.size(); i++) {
                    points.add(segment.get(next.reverse ? segment.size() - 1 - i : i));
                }
                End joined = next.opposite.nearest;
                next = joined != null && joined.nearest == next.opposite ? joined : null;
            }
            if (next == end && loop.size() > 1) {
                Outline outline = outline(loop, points);
                if (outline != null) outlines.add(outline);
            }
        }
        return outlines;
    }

    private static Outline outline(List<Stroke> strokes, List<PointF> points) {
        RectF box = bounds(points);
        if (Math.min(box.width(), box.height()) < 26) return null;

        // Compare the perimeter in normalized coordinates so wide and tall shapes use the same models.
        BoardItem.Kind[] kinds = {BoardItem.Kind.RECTANGLE, BoardItem.Kind.ROUNDED_RECTANGLE,
                BoardItem.Kind.DIAMOND, BoardItem.Kind.ELLIPSE};
        double[] errors = new double[kinds.length];
        double[] outliers = new double[kinds.length];
        double length = 0;
        double area = 0;
        PointF previous = last(points);
        for (PointF point : points) {
            double x = 2 * (previous.x - box.centerX()) / box.width();
            double y = 2 * (previous.y - box.centerY()) / box.height();
            double dx = 2 * (point.x - previous.x) / box.width();
            double dy = 2 * (point.y - previous.y) / box.height();
            previous = point;
            double segmentLength = Math.hypot(dx, dy);
            if (segmentLength == 0) continue;
            area += (x * dy - y * dx) / 2;
            length += segmentLength;
            int samples = (int) Math.ceil(segmentLength / 0.12);
            for (int i = 0; i < samples; i++) {
                double fraction = (i + 0.5) / samples;
                double px = Math.abs(x + fraction * dx), py = Math.abs(y + fraction * dy);
                double weight = segmentLength / samples;
                score(errors, outliers, 0, Math.abs(Math.max(px, py) - 1), weight);
                score(errors, outliers, 1, roundedError(px, py), weight);
                score(errors, outliers, 2, Math.abs(px + py - 1), weight);
                score(errors, outliers, 3, Math.abs(Math.hypot(px, py) - 1), weight);
            }
        }
        if (length < 4.6 || length > 11.3) return null;
        double[] areas = {4, 3.9, 2, Math.PI};
        int best = -1;
        for (int i = 0; i < kinds.length; i++) {
            if (errors[i] / length > 0.21 || outliers[i] / length > 0.12) continue;
            double coverage = Math.abs(area) / areas[i];
            if (coverage < 0.67 || coverage > 1.28) continue;
            if (best < 0 || errors[i] < errors[best]) best = i;
        }
        return best < 0 ? null : new Outline(strokes, box, kinds[best]);
    }

    private static double roundedError(double x, double y) {
        double dx = x - 0.66, dy = y - 0.66;
        return Math.abs(Math.hypot(Math.max(0, dx), Math.max(0, dy))
                + Math.min(0, Math.max(dx, dy)) - 0.34) + 0.004;
    }

    private static void score(double[] errors, double[] outliers, int index, double error, double weight) {
        errors[index] += error * weight;
        if (error > 0.40) outliers[index] += weight;
    }

    private static BoardItem containingNode(Stroke stroke, List<BoardItem> nodes) {
        BoardItem match = null;
        float leastArea = Float.POSITIVE_INFINITY;
        RectF bounds = new RectF();
        for (BoardItem node : nodes) {
            if (!node.containsNode(stroke.bounds.centerX(), stroke.bounds.centerY(), -3)) continue;
            node.bounds(bounds);
            float area = bounds.width() * bounds.height();
            if (area >= leastArea) continue;
            float outside = 0;
            for (int i = 1; i < stroke.points.size(); i++) {
                PointF a = stroke.points.get(i - 1), b = stroke.points.get(i);
                if (!node.containsNode((a.x + b.x) / 2, (a.y + b.y) / 2, 0)) outside += distance(a, b);
            }
            if (outside > stroke.length * 0.14f || stroke.bounds.width() >= bounds.width() * 0.96f
                    || stroke.bounds.height() >= bounds.height() * 0.96f) continue;
            match = node;
            leastArea = area;
        }
        return match;
    }

    private static List<Label> recognizeConnections(List<Stroke> strokes, List<BoardItem> nodes,
                                                     Set<Stroke> used, List<Conversion> result) {
        strokes.sort(Comparator.comparingDouble((Stroke stroke) -> stroke.span).reversed());
        List<Label> labels = new ArrayList<>();
        for (Stroke stroke : strokes) {
            if (stroke.span < 17) break;
            if (used.contains(stroke)) continue;
            Shaft shaft = shaft(stroke.simplified);
            if (shaft == null && stroke.simplified.size() > 3) {
                shaft = shaft(simplified(stroke.points, Math.max(4, Math.min(10, stroke.span * 0.065f))));
            }
            if (shaft == null) continue;

            List<Stroke> parts = new ArrayList<>();
            parts.add(stroke);
            PointF startTip = findHead(shaft, true, strokes, used, parts);
            PointF endTip = shaft.arrow ? shaft.end : findHead(shaft, false, strokes, used, parts);
            PointF start = startTip == null ? shaft.start : startTip;
            PointF end = endTip == null ? shaft.end : endTip;

            float reach = Math.max(12, Math.min(30, shaft.length * 0.25f));
            BoardItem from = nearestNode(start, nodes, reach);
            BoardItem to = nearestNode(end, nodes, reach);
            if (from != null && from == to) continue;
            if (startTip == null && endTip == null && (from == null || to == null)
                    && (shaft.bend != null || shaft.length < (from == null && to == null ? 48 : 26))) continue;

            Connector style = Connector.legacy(endTip != null, "");
            if (startTip != null) style = style.withStyle(Connector.Route.STRAIGHT, Connector.Head.ARROW,
                    style.toHead, false);
            if (shaft.bend != null) {
                // A straight native connector can store a free bend, including diagonal sketch segments.
                style = style.withBend(shaft.bend).withPorts(port(from, start), port(to, end));
            }
            Conversion conversion = new Conversion(BoardItem.connection(start, end, stroke.item.width,
                    from, to, style), parts);
            result.add(conversion);
            if (from != null || to != null || startTip != null || endTip != null) {
                ConnectorPath path = conversion.item.resolveArrow(from, to).connectorPath;
                if (path.length >= 35) labels.add(new Label(conversion.item, path));
            }
            used.addAll(parts);
        }
        return labels;
    }

    private static void addEdgeLabel(Stroke stroke, List<Label> labels) {
        if (stroke.bounds.width() > 135 || stroke.bounds.height() > 55) return;
        float x = stroke.bounds.centerX(), y = stroke.bounds.centerY();
        PointF center = new PointF(x, y);
        Label match = null;
        float nearest = Float.POSITIVE_INFINITY;
        for (Label label : labels) {
            float at = label.path.fractionNear(x, y);
            if (at < 0.16f || at > 0.84f) continue;
            float gap = distance(center, label.path.point(at));
            if (gap < nearest && gap <= Math.max(22, Math.min(50, label.path.length * 0.27f))) {
                nearest = gap;
                match = label;
            }
        }
        if (match != null) match.add(stroke);
    }

    private static Shaft shaft(List<PointF> points) {
        int size = points.size();
        if (size == 2 || size == 3 && isBend(points)) return new Shaft(points, false);
        if (size < 4 || size > 6) return null;
        // A continuous arrow follows its shaft, then doubles back through the tip to draw the second wing.
        Shaft forward = inlineArrow(points);
        if (forward != null) return forward;
        List<PointF> reversed = new ArrayList<>(points);
        Collections.reverse(reversed);
        return inlineArrow(reversed);
    }

    private static boolean isBend(List<PointF> points) {
        PointF start = first(points), pivot = points.get(1), end = last(points);
        float before = distance(start, pivot), after = distance(pivot, end);
        float dot = (pivot.x - start.x) * (end.x - pivot.x) + (pivot.y - start.y) * (end.y - pivot.y);
        return before >= 12 && after >= 12 && Math.abs(dot) < before * after * 0.55f;
    }

    private static Shaft inlineArrow(List<PointF> points) {
        if (points.size() == 4) {
            Shaft shaft = new Shaft(points.subList(0, 2), true);
            int firstWing = wing(shaft.start, shaft.end, points.get(2), shaft.length);
            int lastWing = wing(shaft.start, shaft.end, points.get(3), shaft.length);
            return firstWing * lastWing < 0 ? shaft : null;
        }
        int tipIndex = points.size() - 4;
        List<PointF> body = points.subList(0, tipIndex + 1);
        if (body.size() == 3 && !isBend(body)) return null;
        Shaft shaft = new Shaft(body, true);
        PointF approach = shaft.bend == null ? shaft.start : shaft.bend;
        if (distance(shaft.end, points.get(tipIndex + 2)) > headGap(shaft.length)) return null;
        int a = wing(approach, shaft.end, points.get(tipIndex + 1), shaft.length);
        int b = wing(approach, shaft.end, last(points), shaft.length);
        return a * b < 0 ? shaft : null;
    }

    private static PointF findHead(Shaft shaft, boolean atStart, List<Stroke> strokes, Set<Stroke> used,
                                   List<Stroke> parts) {
        PointF tip = atStart ? shaft.start : shaft.end;
        PointF approach = shaft.bend != null ? shaft.bend : atStart ? shaft.end : shaft.start;
        float gap = headGap(shaft.length);
        Stroke left = null, right = null;
        PointF leftTip = null, rightTip = null;
        float leftScore = Float.POSITIVE_INFINITY, rightScore = Float.POSITIVE_INFINITY;
        for (Stroke candidate : strokes) {
            List<PointF> points = candidate.simplified;
            if (candidate.span > 92 || used.contains(candidate)
                    || !parts.get(0).item.group.equals(candidate.item.group) || parts.contains(candidate)) continue;
            if (points.size() >= 3) {
                PointF headTip = vTip(candidate, approach, tip, shaft.length, gap);
                if (headTip != null) {
                    parts.add(candidate);
                    return headTip;
                }
                continue;
            }
            PointF a = first(points), b = last(points);
            if (distance(tip, b) < distance(tip, a)) {
                a = last(points);
                b = first(points);
            }
            float error = distance(tip, a);
            if (error > gap) continue;
            int side = wing(approach, a, b, shaft.length);
            if (side < 0 && error < leftScore) {
                left = candidate;
                leftTip = a;
                leftScore = error;
            } else if (side > 0 && error < rightScore) {
                right = candidate;
                rightTip = a;
                rightScore = error;
            }
        }
        if (left == null || right == null || distance(leftTip, rightTip) > gap) return null;
        parts.add(left);
        parts.add(right);
        return new PointF((leftTip.x + rightTip.x) / 2, (leftTip.y + rightTip.y) / 2);
    }

    private static PointF vTip(Stroke candidate, PointF approach, PointF tip, float length, float gap) {
        List<PointF> points = candidate.simplified;
        PointF first = first(points), last = last(points);
        PointF match = null;
        for (int i = 1; i < points.size() - 1; i++) {
            PointF turn = points.get(i);
            float error = distance(turn, tip);
            if (error > gap || wing(approach, turn, first, length) * wing(approach, turn, last, length) >= 0) continue;
            if (candidate.length > 1.40f * (distance(turn, first) + distance(turn, last))) continue;
            gap = error;
            match = turn;
        }
        return match;
    }

    private static int wing(PointF approach, PointF tip, PointF wing, float length) {
        float dx = tip.x - approach.x, dy = tip.y - approach.y;
        float scale = distance(approach, tip);
        if (scale < 1) return 0;
        float wx = tip.x - wing.x, wy = tip.y - wing.y;
        float backward = (wx * dx + wy * dy) / scale;
        float side = (wx * dy - wy * dx) / scale;
        float span = Math.abs(side);
        if (backward < 4 || span < 4 || span < backward * 0.28f || span > backward * 2.4f
                || distance(tip, wing) > Math.min(46, length * 0.55f)) return 0;
        return side < 0 ? -1 : 1;
    }

    private static float headGap(float length) {
        return Math.max(7, Math.min(19, length * 0.15f));
    }

    private static BoardItem nearestNode(PointF point, List<BoardItem> nodes, float reach) {
        BoardItem match = null;
        for (BoardItem node : nodes) {
            if (!node.containsNode(point.x, point.y, reach)) continue;
            float gap = distance(node.anchor(Connector.Port.AUTO, point), point);
            if (gap > reach) continue;
            match = node;
            reach = gap;
        }
        return match;
    }

    private static Connector.Port port(BoardItem node, PointF point) {
        if (node == null) return Connector.Port.AUTO;
        Connector.Port best = Connector.Port.AUTO;
        float gap = Float.POSITIVE_INFINITY;
        for (Connector.Port side : Connector.Port.values()) {
            if (side == Connector.Port.AUTO) continue;
            float next = distance(point, node.anchor(side, point));
            if (next < gap) {
                best = side;
                gap = next;
            }
        }
        return best;
    }

    private static List<PointF> simplified(List<PointF> points, float tolerance) {
        // Keep turns and reversals while removing small pen jitter.
        int end = points.size() - 1;
        boolean[] keep = new boolean[points.size()];
        keep[0] = keep[end] = true;
        ArrayDeque<int[]> ranges = new ArrayDeque<>();
        ranges.push(new int[]{0, end});
        while (!ranges.isEmpty()) {
            int[] range = ranges.pop();
            PointF start = points.get(range[0]), finish = points.get(range[1]);
            double furthest = tolerance * tolerance;
            int split = -1;
            for (int i = range[0] + 1; i < range[1]; i++) {
                double error = segmentDistanceSquared(points.get(i), start, finish);
                if (error > furthest) {
                    furthest = error;
                    split = i;
                }
            }
            if (split >= 0) {
                keep[split] = true;
                ranges.push(new int[]{range[0], split});
                ranges.push(new int[]{split, range[1]});
            }
        }
        List<PointF> simplified = new ArrayList<>();
        for (int i = 0; i <= end; i++) {
            if (keep[i]) simplified.add(points.get(i));
        }
        return simplified;
    }

    private static double segmentDistanceSquared(PointF point, PointF start, PointF end) {
        double dx = end.x - start.x, dy = end.y - start.y;
        double x = point.x - start.x, y = point.y - start.y;
        double length = dx * dx + dy * dy;
        double t = length == 0 ? 0 : Math.max(0, Math.min(1, (x * dx + y * dy) / length));
        double ox = x - t * dx, oy = y - t * dy;
        return ox * ox + oy * oy;
    }

    private static RectF bounds(List<PointF> points) {
        PointF start = first(points);
        RectF bounds = new RectF(start.x, start.y, start.x, start.y);
        for (PointF point : points) bounds.union(point.x, point.y);
        return bounds;
    }

    private static PointF first(List<PointF> points) { return points.get(0); }
    private static PointF last(List<PointF> points) { return points.get(points.size() - 1); }

    private static float distance(PointF a, PointF b) {
        return (float) Math.hypot(a.x - b.x, a.y - b.y);
    }
}
