package de.inkboard;

import android.graphics.PointF;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class Connector {
    enum Route { STRAIGHT, ELBOW, CURVED }
    enum Port { AUTO, TOP, RIGHT, BOTTOM, LEFT }
    enum Head { NONE, ARROW, FILLED, CIRCLE, CROSS }

    static final class Label {
        final String text;
        final float position;
        final String[] lines;
        final int longestLine;

        Label(String text, float position) {
            this.text = text;
            this.position = Math.max(0, Math.min(1, position));
            lines = text.split("\\r\\n|\\r|\\n", -1);
            int length = 0;
            for (String line : lines) length = Math.max(length, line.length());
            longestLine = length;
        }
    }

    final Route route;
    final Port fromPort, toPort;
    final Head fromHead, toHead;
    final boolean dashed, jumps, hasBend;
    final float bendX, bendY;
    final List<Label> labels;

    static Connector legacy(boolean arrow, String text) {
        List<Label> labels = text.isEmpty() ? Collections.emptyList()
                : Collections.singletonList(new Label(text, 0.5f));
        return new Connector(Route.STRAIGHT, Port.AUTO, Port.AUTO, Head.NONE,
                arrow ? Head.ARROW : Head.NONE, false, false, false, 0, 0, labels);
    }

    private Connector(Route route, Port fromPort, Port toPort, Head fromHead, Head toHead,
                      boolean dashed, boolean jumps, boolean hasBend, float bendX, float bendY, List<Label> labels) {
        this.route = route;
        this.fromPort = fromPort;
        this.toPort = toPort;
        this.fromHead = fromHead;
        this.toHead = toHead;
        this.dashed = dashed;
        this.jumps = jumps;
        this.hasBend = hasBend;
        this.bendX = bendX;
        this.bendY = bendY;
        this.labels = Collections.unmodifiableList(new ArrayList<>(labels));
    }

    Connector withStyle(Route nextRoute, Head start, Head end, boolean dashed) {
        return new Connector(nextRoute, fromPort, toPort, start, end, dashed, jumps,
                nextRoute == route && hasBend, bendX, bendY, labels);
    }

    Connector withJumps(boolean value) {
        return new Connector(route, fromPort, toPort, fromHead, toHead, dashed, value,
                hasBend, bendX, bendY, labels);
    }

    Connector withPorts(Port start, Port end) {
        return new Connector(route, start, end, fromHead, toHead, dashed, jumps, hasBend, bendX, bendY, labels);
    }

    Connector withBend(PointF bend) {
        return new Connector(route, fromPort, toPort, fromHead, toHead, dashed, jumps, bend != null,
                bend == null ? 0 : bend.x, bend == null ? 0 : bend.y, labels);
    }

    Connector moved(float dx, float dy) {
        return hasBend ? withBend(new PointF(bendX + dx, bendY + dy)) : this;
    }

    Connector withLabels(List<Label> next) {
        return new Connector(route, fromPort, toPort, fromHead, toHead, dashed, jumps, hasBend, bendX, bendY, next);
    }

    Connector withLabel(int index, String text, float position) {
        List<Label> next = new ArrayList<>(labels);
        if (index == next.size()) {
            if (!text.isEmpty()) next.add(new Label(text, position));
        } else if (text.isEmpty()) {
            next.remove(index);
        } else {
            next.set(index, new Label(text, position));
        }
        return withLabels(next);
    }

    JSONObject toJson() throws JSONException {
        JSONArray values = new JSONArray();
        for (Label label : labels) {
            values.put(new JSONObject().put("text", label.text).put("position", label.position));
        }
        JSONObject json = new JSONObject().put("route", route.name())
                .put("fromPort", fromPort.name()).put("toPort", toPort.name())
                .put("fromHead", fromHead.name()).put("toHead", toHead.name())
                .put("dashed", dashed).put("jumps", jumps).put("labels", values);
        if (hasBend) json.put("bendX", bendX).put("bendY", bendY);
        return json;
    }

    static Connector fromJson(JSONObject json) throws JSONException {
        List<Label> labels = new ArrayList<>();
        JSONArray entries = json.optJSONArray("labels");
        if (entries != null) {
            for (int i = 0; i < entries.length(); i++) {
                JSONObject entry = entries.getJSONObject(i);
                labels.add(new Label(entry.getString("text"), (float) entry.getDouble("position")));
            }
        }
        return new Connector(Route.valueOf(json.getString("route")),
                Port.valueOf(json.getString("fromPort")), Port.valueOf(json.getString("toPort")),
                Head.valueOf(json.getString("fromHead")), Head.valueOf(json.getString("toHead")),
                json.optBoolean("dashed"), json.optBoolean("jumps"), json.has("bendX") && json.has("bendY"),
                (float) json.optDouble("bendX", 0), (float) json.optDouble("bendY", 0), labels);
    }
}
