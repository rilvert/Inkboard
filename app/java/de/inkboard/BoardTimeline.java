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

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

final class BoardTimeline extends BoardStructure {
    private static final float WIDTH = 730;
    private static final float LABEL_WIDTH = 186;
    private static final float HEADER_HEIGHT = 35;
    private static final float ROW_HEIGHT = 42;
    private static final float SIDE_PAD = 12;
    static final int[] STATUS_COLORS = {0xff565656, 0xff234893, 0xff176f61};

    static final class Entry {
        String title = "", description = "";
        LocalDate start, end;
        boolean milestone;
        int status;

        Entry(boolean milestone) {
            this.milestone = milestone;
            start = end = LocalDate.now();
        }

        Entry(JSONObject data) {
            title = data.optString("title");
            description = data.optString("description");
            milestone = data.optBoolean("milestone");
            status = Math.max(0, Math.min(STATUS_COLORS.length - 1, data.optInt("status")));
            start = parseDate(data.optString("start"), LocalDate.now());
            end = milestone ? start : parseDate(data.optString("end"), start);
            if (end.isBefore(start)) {
                LocalDate old = start;
                start = end;
                end = old;
            }
        }

        Entry(Entry original) {
            title = original.title;
            description = original.description;
            milestone = original.milestone;
            status = original.status;
            start = original.start;
            end = original.end;
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject().put("title", title).put("description", description)
                    .put("start", start.toString()).put("end", end.toString())
                    .put("milestone", milestone).put("status", status);
        }
    }

    final List<Entry> entries = new ArrayList<>();
    LocalDate rangeStart, rangeEnd;
    String filter = "";

    BoardTimeline(JSONObject data) {
        JSONArray array = data.optJSONArray("entries");
        if (array != null) {
            for (int i = 0; i < array.length(); i++) {
                JSONObject node = array.optJSONObject(i);
                if (node != null) entries.add(new Entry(node));
            }
        }
        rangeStart = parseDate(data.optString("rangeStart"), null);
        rangeEnd = parseDate(data.optString("rangeEnd"), null);
        if (rangeStart == null || rangeEnd == null || rangeStart.isAfter(rangeEnd)) {
            rangeStart = rangeEnd = null;
        }
        filter = data.optString("filter");
    }

    private static LocalDate parseDate(String value, LocalDate fallback) {
        try {
            return value.isEmpty() ? fallback : LocalDate.parse(value);
        } catch (DateTimeParseException invalid) {
            return fallback;
        }
    }

    @Override JSONObject toJson() throws JSONException {
        JSONArray array = new JSONArray();
        for (Entry entry : entries) array.put(entry.toJson());
        JSONObject result = new JSONObject().put("entries", array).put("filter", filter);
        if (rangeStart != null) result.put("rangeStart", rangeStart.toString()).put("rangeEnd", rangeEnd.toString());
        return result;
    }

    List<Entry> visibleEntries() {
        if (filter.isEmpty()) return entries;
        String query = filter.toLowerCase(Locale.ROOT);
        List<Entry> matches = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry.title.toLowerCase(Locale.ROOT).contains(query)
                    || entry.description.toLowerCase(Locale.ROOT).contains(query)) matches.add(entry);
        }
        return matches;
    }

    LocalDate[] dateRange() {
        if (rangeStart != null) return new LocalDate[]{rangeStart, rangeEnd};
        if (entries.isEmpty()) {
            LocalDate today = LocalDate.now();
            return new LocalDate[]{today, today.plusDays(13)};
        }
        LocalDate start = entries.get(0).start;
        LocalDate end = entries.get(0).end;
        for (Entry entry : entries) {
            if (entry.start.isBefore(start)) start = entry.start;
            if (entry.end.isAfter(end)) end = entry.end;
        }
        return new LocalDate[]{start, end};
    }

    void sortByStart() {
        entries.sort(Comparator.comparing((Entry entry) -> entry.start).thenComparing(entry -> entry.end));
    }

    @Override float width() { return WIDTH; }
    @Override float height() { return HEADER_HEIGHT + Math.max(1, visibleEntries().size()) * ROW_HEIGHT; }

    @Override void draw(Canvas canvas, Paint paint, RectF bounds) {
        List<Entry> rows = visibleEntries();
        RectF part = new RectF(bounds.left, bounds.top, bounds.right, bounds.bottom);
        box(canvas, paint, part, 0, Color.WHITE, LINE);
        float bodyY = bounds.top + HEADER_HEIGHT;
        float plotLeft = bounds.left + LABEL_WIDTH;
        part.bottom = bodyY;
        box(canvas, paint, part, 0, PALE, LINE);
        LocalDate[] range = dateRange();
        long first = range[0].toEpochDay();
        long last = range[1].toEpochDay();
        float plotWidth = bounds.right - plotLeft - 2 * SIDE_PAD;
        float dayWidth = plotWidth / (last - first + 1);
        drawAxis(canvas, paint, bounds, first, last, plotLeft, dayWidth);
        float y = bodyY;
        for (Entry entry : rows) {
            stroke(paint, 0xffd0d0d0);
            canvas.drawLine(bounds.left, y + ROW_HEIGHT, bounds.right, y + ROW_HEIGHT, paint);
            line(canvas, paint, entry.title, bounds.left + SIDE_PAD, y + ROW_HEIGHT / 2,
                    LABEL_WIDTH - 2 * SIDE_PAD, 15, INK, true);
            drawBar(canvas, paint, part, entry, first, last, plotLeft + SIDE_PAD, y, dayWidth);
            y += ROW_HEIGHT;
        }
        stroke(paint, LINE);
        canvas.drawLine(plotLeft, bounds.top, plotLeft, bounds.bottom, paint);
        paint.setTypeface(Typeface.DEFAULT);
    }

    private void drawAxis(Canvas canvas, Paint paint, RectF bounds, long first, long last, float plotLeft, float dayWidth) {
        long span = last - first;
        int ticks = (int) Math.min(5, span + 1);
        for (int i = 0; i < ticks; i++) {
            long offset = ticks == 1 ? 0 : Math.round((double) (i * span) / (ticks - 1));
            String date = LocalDate.ofEpochDay(first + offset).toString();
            float x = plotLeft + SIDE_PAD + (offset + 0.5f) * dayWidth;
            stroke(paint, 0xffdedede);
            canvas.drawLine(x, bounds.top + HEADER_HEIGHT, x, bounds.bottom, paint);
            line(canvas, paint, date, Math.max(plotLeft + 2, Math.min(x - 29, bounds.right - 81)),
                    bounds.top + HEADER_HEIGHT / 2, 79, 12, INK, true);
        }
    }

    private void drawBar(Canvas canvas, Paint paint, RectF rect, Entry entry, long first, long last,
                         float plotX, float y, float dayWidth) {
        long start = entry.start.toEpochDay();
        long end = entry.end.toEpochDay();
        if (end < first || start > last) return;
        int color = STATUS_COLORS[entry.status];
        float center = y + ROW_HEIGHT / 2;
        float from = plotX + (Math.max(start, first) - first) * dayWidth;
        if (entry.milestone) {
            float x = from + dayWidth / 2;
            Path diamond = new Path();
            diamond.moveTo(x, center - 8);
            diamond.lineTo(x + 8, center);
            diamond.lineTo(x, center + 8);
            diamond.lineTo(x - 8, center);
            diamond.close();
            filled(paint, color);
            canvas.drawPath(diamond, paint);
        } else {
            float until = plotX + (Math.min(end, last) - first + 1) * dayWidth;
            rect.set(from, center - 10, Math.max(from + 2, until), center + 10);
            box(canvas, paint, rect, 4, color, Color.TRANSPARENT);
        }
    }

    @Override String searchText() {
        StringBuilder text = new StringBuilder();
        for (Entry entry : entries) {
            append(text, entry.title);
            append(text, entry.description);
            append(text, entry.start.toString());
            if (!entry.milestone) append(text, entry.end.toString());
        }
        return text.toString();
    }
}
