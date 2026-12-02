package de.inkboard;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

final class BoardTable extends BoardStructure {
    static final float COLUMN_WIDTH = 156;
    static final float ROW_HEIGHT = 38;
    final List<String> columns = new ArrayList<>();
    final List<ArrayList<String>> rows = new ArrayList<>();
    String filter = "";

    BoardTable(JSONObject data) {
        JSONArray fields = data.optJSONArray("columns");
        JSONArray records = data.optJSONArray("rows");
        if (fields != null && fields.length() > 0) {
            columns.addAll(strings(fields));
            if (records != null) {
                for (int i = 0; i < records.length(); i++) {
                    JSONArray record = records.optJSONArray(i);
                    if (record != null) addRow(rows.size(), strings(record));
                }
            }
            filter = data.optString("filter");
        } else {
            Collections.addAll(columns, "", "", "");
            addRow(0, Collections.emptyList());
            addRow(1, Collections.emptyList());
        }
    }

    @Override JSONObject toJson() throws JSONException {
        JSONArray records = new JSONArray();
        for (List<String> row : rows) records.put(new JSONArray(row));
        return new JSONObject().put("columns", new JSONArray(columns)).put("rows", records).put("filter", filter);
    }

    private static ArrayList<String> strings(JSONArray values) {
        ArrayList<String> strings = new ArrayList<>();
        for (int i = 0; i < values.length(); i++) strings.add(values.optString(i));
        return strings;
    }

    void addRow(int index, List<String> values) {
        ArrayList<String> row = new ArrayList<>(columns.size());
        for (int i = 0; i < columns.size(); i++) row.add(i < values.size() ? values.get(i) : "");
        rows.add(index, row);
    }

    void addColumn(int index, String name) {
        columns.add(index, name);
        for (List<String> row : rows) row.add(index, "");
    }

    void removeColumn(int index) {
        columns.remove(index);
        for (List<String> row : rows) row.remove(index);
    }

    void moveColumn(int first, int second) {
        Collections.swap(columns, first, second);
        for (List<String> row : rows) Collections.swap(row, first, second);
    }

    void sort(int column, Locale locale, boolean ascending) {
        Collator compare = Collator.getInstance(locale);
        rows.sort((a, b) -> ascending ? compare.compare(a.get(column), b.get(column))
                : compare.compare(b.get(column), a.get(column)));
    }

    List<ArrayList<String>> visibleRows() {
        String query = filter.toLowerCase(Locale.ROOT);
        if (query.isEmpty()) return rows;
        List<ArrayList<String>> matches = new ArrayList<>();
        for (ArrayList<String> row : rows) {
            for (String value : row) {
                if (value.toLowerCase(Locale.ROOT).contains(query)) {
                    matches.add(row);
                    break;
                }
            }
        }
        return matches;
    }

    @Override float width() { return columns.size() * COLUMN_WIDTH; }
    @Override float height() { return (1 + visibleRows().size()) * ROW_HEIGHT; }

    @Override void draw(Canvas canvas, Paint paint, RectF bounds) {
        Rect clip = canvas.getClipBounds();
        List<ArrayList<String>> visible = visibleRows();
        int lastRow = Math.min(visible.size(), (int) Math.floor((clip.bottom - bounds.top) / ROW_HEIGHT));
        int lastColumn = Math.min(columns.size() - 1, (int) Math.floor((clip.right - bounds.left) / COLUMN_WIDTH));
        int firstRow = Math.max(0, (int) Math.floor((clip.top - bounds.top) / ROW_HEIGHT));
        int firstColumn = Math.max(0, (int) Math.floor((clip.left - bounds.left) / COLUMN_WIDTH));
        RectF cell = new RectF();
        for (int row = firstRow; row <= lastRow; row++) {
            boolean header = row == 0;
            List<String> values = header ? columns : visible.get(row - 1);
            for (int column = firstColumn; column <= lastColumn; column++) {
                float x = bounds.left + column * COLUMN_WIDTH;
                float y = bounds.top + row * ROW_HEIGHT;
                cell.set(x, y, x + COLUMN_WIDTH, y + ROW_HEIGHT);
                box(canvas, paint, cell, 0, header ? PALE : Color.WHITE, LINE);
                String value = header && values.get(column).isEmpty() ? columnLabel(column) : values.get(column);
                line(canvas, paint, value, x + 10, cell.centerY(), COLUMN_WIDTH - 20, 15, INK, header);
            }
        }
        paint.setTypeface(Typeface.DEFAULT);
    }

    static String columnLabel(int index) {
        StringBuilder label = new StringBuilder();
        for (int value = index + 1; value > 0; value = (value - 1) / 26) {
            label.append((char) ('A' + (value - 1) % 26));
        }
        return label.reverse().toString();
    }

    @Override String searchText() {
        StringBuilder text = new StringBuilder();
        for (String label : columns) append(text, label);
        for (List<String> row : rows) for (String value : row) append(text, value);
        return text.toString();
    }

    String csv() {
        StringBuilder output = new StringBuilder();
        writeRecord(output, columns);
        for (List<String> row : rows) writeRecord(output, row);
        return output.toString();
    }

    private static void writeRecord(StringBuilder output, List<String> record) {
        for (int i = 0; i < record.size(); i++) {
            if (i > 0) output.append(',');
            String value = record.get(i);
            boolean quote = value.isEmpty() || value.chars().anyMatch(
                    c -> c == ',' || c == ';' || c == '"' || c == '\n' || c == '\r' || c == '\t');
            if (quote) output.append('"').append(value.replace("\"", "\"\"")).append('"');
            else output.append(value);
        }
        output.append('\n');
    }

    void replaceCsv(String source) {
        if (source.startsWith("\ufeff")) source = source.substring(1);
        List<List<String>> records = parseRecords(source);
        int maxColumns = 1;
        for (List<String> record : records) maxColumns = Math.max(maxColumns, record.size());
        columns.clear();
        rows.clear();
        if (!records.isEmpty()) columns.addAll(records.get(0));
        while (columns.size() < maxColumns) columns.add("");
        for (int i = 1; i < records.size(); i++) addRow(rows.size(), records.get(i));
        filter = "";
    }

    private static List<List<String>> parseRecords(String source) {
        char separator = delimiter(source);
        List<List<String>> records = new ArrayList<>();
        List<String> record = new ArrayList<>();
        StringBuilder value = new StringBuilder();
        boolean quoted = false;
        boolean afterQuote = false;
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            if (quoted) {
                if (c != '"') value.append(c);
                else if (i + 1 < source.length() && source.charAt(i + 1) == '"') {
                    value.append(c);
                    i++;
                } else {
                    quoted = false;
                    afterQuote = true;
                }
            } else if (c == separator) {
                record.add(value.toString());
                value.setLength(0);
                afterQuote = false;
            } else if (c == '\n' || c == '\r') {
                record.add(value.toString());
                records.add(record);
                record = new ArrayList<>();
                value.setLength(0);
                afterQuote = false;
                if (c == '\r' && i + 1 < source.length() && source.charAt(i + 1) == '\n') i++;
            } else if (c == '"' && value.length() == 0 && !afterQuote) {
                quoted = true;
            } else {
                if (afterQuote) throw new IllegalArgumentException();
                value.append(c);
            }
        }
        if (quoted) throw new IllegalArgumentException();
        if (afterQuote || value.length() > 0 || !record.isEmpty()) {
            record.add(value.toString());
            records.add(record);
        }
        return records;
    }

    private static char delimiter(String source) {
        boolean quoted = false;
        int tabs = 0, commas = 0, semicolons = 0;
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '"') quoted = !quoted;
            if (quoted) continue;
            if (c == '\n' || c == '\r') break;
            if (c == '\t') tabs++;
            if (c == ',') commas++;
            if (c == ';') semicolons++;
        }
        if (tabs > 0) return '\t';
        return semicolons > commas ? ';' : ',';
    }
}
