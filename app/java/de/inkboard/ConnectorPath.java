package de.inkboard;

import android.graphics.PointF;
import android.graphics.RectF;

import java.util.List;

final class ConnectorPath {
    static final class Jump {
        final int segment;
        final float offset, radius;

        Jump(int segment, float offset, float radius) {
            this.segment = segment;
            this.offset = offset;
            this.radius = radius;
        }
    }
    private final float[] coordinates;
    private final float[] distances;
    final float length;

    static ConnectorPath create(float x, float y, float endX, float endY, Connector style) {
        if (style.route == Connector.Route.ELBOW) {
            boolean horizontal = style.fromPort == Connector.Port.LEFT || style.fromPort == Connector.Port.RIGHT
                    || style.fromPort == Connector.Port.AUTO && (style.toPort == Connector.Port.LEFT
                    || style.toPort == Connector.Port.RIGHT || style.toPort == Connector.Port.AUTO
                    && Math.abs(endX - x) >= Math.abs(endY - y));
            float middleX = style.hasBend ? style.bendX : (x + endX) / 2;
            float middleY = style.hasBend ? style.bendY : (y + endY) / 2;
            boolean endHorizontal = style.toPort == Connector.Port.AUTO ? horizontal
                    : style.toPort == Connector.Port.LEFT || style.toPort == Connector.Port.RIGHT;
            if (horizontal != endHorizontal) {
                if (!style.hasBend) return new ConnectorPath(horizontal
                        ? new float[]{x, y, endX, y, endX, endY} : new float[]{x, y, x, endY, endX, endY});
                return new ConnectorPath(horizontal
                        ? new float[]{x, y, middleX, y, middleX, middleY, endX, middleY, endX, endY}
                        : new float[]{x, y, x, middleY, middleX, middleY, middleX, endY, endX, endY});
            }
            return new ConnectorPath(horizontal
                    ? new float[]{x, y, middleX, y, middleX, endY, endX, endY}
                    : new float[]{x, y, x, middleY, endX, middleY, endX, endY});
        }
        if (style.route == Connector.Route.CURVED) {
            float dx = endX - x;
            float dy = endY - y;
            PointF first = tangent(style.fromPort, dx, dy, false);
            PointF last = tangent(style.toPort, dx, dy, true);
            float firstX = x + first.x;
            float firstY = y + first.y;
            float lastX = endX + last.x;
            float lastY = endY + last.y;
            if (style.hasBend) {
                float correctionX = (style.bendX - (x + 3 * firstX + 3 * lastX + endX) / 8) * 4 / 3;
                float correctionY = (style.bendY - (y + 3 * firstY + 3 * lastY + endY) / 8) * 4 / 3;
                firstX += correctionX;
                lastX += correctionX;
                firstY += correctionY;
                lastY += correctionY;
            }
            int steps = 24;
            float[] samples = new float[(steps + 1) * 2];
            for (int i = 0; i <= steps; i++) {
                float t = i / (float) steps;
                float u = 1 - t;
                samples[i * 2] = u*u*u*x + 3*u*u*t*firstX + 3*u*t*t*lastX + t*t*t*endX;
                samples[i * 2 + 1] = u*u*u*y + 3*u*u*t*firstY + 3*u*t*t*lastY + t*t*t*endY;
            }
            return new ConnectorPath(samples);
        }
        return new ConnectorPath(style.hasBend
                ? new float[]{x, y, style.bendX, style.bendY, endX, endY}
                : new float[]{x, y, endX, endY});
    }

    private static PointF tangent(Connector.Port port, float dx, float dy, boolean end) {
        float reach = Math.max(12, (float) Math.hypot(dx, dy) / 3);
        switch (port) {
            case LEFT: return new PointF(-reach, 0);
            case RIGHT: return new PointF(reach, 0);
            case TOP: return new PointF(0, -reach);
            case BOTTOM: return new PointF(0, reach);
            default:
                float sign = end ? -1 : 1;
                if (Math.abs(dx) >= Math.abs(dy)) return new PointF(dx * sign * 0.55f, 0);
                return new PointF(0, dy * sign * 0.55f);
        }
    }

    private ConnectorPath(float[] coordinates) {
        this.coordinates = coordinates;
        distances = new float[size()];
        for (int i = 1; i < size(); i++) {
            distances[i] = distances[i - 1] + (float) Math.hypot(x(i) - x(i - 1), y(i) - y(i - 1));
        }
        length = distances[distances.length - 1];
    }

    int size() { return coordinates.length / 2; }
    float x(int index) { return coordinates[index * 2]; }
    float y(int index) { return coordinates[index * 2 + 1]; }

    PointF point(float fraction) {
        float target = Math.max(0, Math.min(1, fraction)) * length;
        for (int i = 1; i < size(); i++) {
            if (target <= distances[i] && distances[i] > distances[i - 1]) {
                float u = (target - distances[i - 1]) / (distances[i] - distances[i - 1]);
                return new PointF(x(i - 1) + u * (x(i) - x(i - 1)), y(i - 1) + u * (y(i) - y(i - 1)));
            }
        }
        return new PointF(x(size() - 1), y(size() - 1));
    }

    PointF bend() {
        if (size() == 4) return new PointF((x(1) + x(2)) / 2, (y(1) + y(2)) / 2);
        if (size() == 3 || size() == 5) return new PointF(x(size() / 2), y(size() / 2));
        if (size() > 5) return new PointF(x(size() / 2), y(size() / 2));
        return point(0.5f);
    }

    float fractionNear(float x, float y) {
        float best = Float.POSITIVE_INFINITY;
        float fraction = 0;
        for (int i = 1; i < size(); i++) {
            float dx = x(i) - x(i - 1);
            float dy = y(i) - y(i - 1);
            float sizeSquared = dx * dx + dy * dy;
            if (sizeSquared == 0) continue;
            float u = ((x - x(i - 1)) * dx + (y - y(i - 1)) * dy) / sizeSquared;
            u = Math.max(0, Math.min(1, u));
            float diffX = x - x(i - 1) - u * dx;
            float diffY = y - y(i - 1) - u * dy;
            float distance = diffX * diffX + diffY * diffY;
            if (distance < best) {
                best = distance;
                fraction = (distances[i - 1] + u * (distances[i] - distances[i - 1])) / length;
            }
        }
        return fraction;
    }

    void collectJumps(ConnectorPath other, float radius, List<Jump> jumps) {
        for (int i = 1; i < size(); i++) {
            float dx = x(i) - x(i - 1);
            float dy = y(i) - y(i - 1);
            float length = distances[i] - distances[i - 1];
            if (length <= 2 * radius) continue;
            for (int j = 1; j < other.size(); j++) {
                float ox = other.x(j) - other.x(j - 1);
                float oy = other.y(j) - other.y(j - 1);
                float determinant = dx * oy - dy * ox;
                if (Math.abs(determinant) < 0.001f) continue;
                float sx = other.x(j - 1) - x(i - 1);
                float sy = other.y(j - 1) - y(i - 1);
                float t = (sx * oy - sy * ox) / determinant;
                float u = (sx * dy - sy * dx) / determinant;
                float offset = t * length;
                if (u > 0 && u < 1 && offset > radius && offset < length - radius) {
                    jumps.add(new Jump(i, offset, radius));
                }
            }
        }
    }

    void bounds(RectF bounds) {
        bounds.set(x(0), y(0), x(0), y(0));
        for (int i = 1; i < size(); i++) {
            bounds.union(x(i), y(i));
        }
    }
}
