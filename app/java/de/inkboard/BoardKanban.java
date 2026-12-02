package de.inkboard;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

final class BoardKanban extends BoardStructure {
    private static final float COLUMN_WIDTH = 186;
    private static final float SECTION_HEIGHT = 35;
    private static final float CARD_HEIGHT = 60;
    private static final float PAD = 8;
    static final int[] CARD_COLORS = {0xffffffff, 0xffe6e6e6, 0xffc7dcfa, 0xffbfe4d5, 0xfff8cbc6, 0xfff9e1a2};

    static final class Section {
        final String id;
        String name;
        boolean hidden;

        Section(String name) {
            id = UUID.randomUUID().toString();
            this.name = name;
        }

        Section(JSONObject data) {
            id = data.optString("id", UUID.randomUUID().toString());
            name = data.optString("name");
            hidden = data.optBoolean("hidden");
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject().put("id", id).put("name", name).put("hidden", hidden);
        }
    }

    static final class Card {
        String title = "", description = "", column = "", lane = "";
        int color;

        Card(Section column, Section lane) {
            this.column = column.id;
            this.lane = lane.id;
        }

        Card(JSONObject data) {
            title = data.optString("title");
            description = data.optString("description");
            column = data.optString("column");
            lane = data.optString("lane");
            color = Math.max(0, Math.min(data.optInt("color"), CARD_COLORS.length - 1));
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject().put("title", title).put("description", description)
                    .put("column", column).put("lane", lane).put("color", color);
        }
    }

    final List<Section> columns;
    final List<Section> lanes;
    final List<Card> cards = new ArrayList<>();
    String filter = "";

    BoardKanban(JSONObject data) {
        columns = sections(data.optJSONArray("columns"));
        lanes = sections(data.optJSONArray("lanes"));
        if (columns.isEmpty()) {
            Collections.addAll(columns, new Section("To do"), new Section("In progress"), new Section("Done"));
        }
        if (lanes.isEmpty()) lanes.add(new Section(""));
        if (visibleColumns().isEmpty()) columns.get(0).hidden = false;
        JSONArray array = data.optJSONArray("cards");
        if (array != null) {
            for (int i = 0; i < array.length(); i++) {
                JSONObject value = array.optJSONObject(i);
                if (value == null) continue;
                Card card = new Card(value);
                if (sectionIndex(columns, card.column) < 0) card.column = columns.get(0).id;
                if (sectionIndex(lanes, card.lane) < 0) card.lane = lanes.get(0).id;
                cards.add(card);
            }
        }
        filter = data.optString("filter");
    }

    @Override JSONObject toJson() throws JSONException {
        JSONArray array = new JSONArray();
        for (Card card : cards) array.put(card.toJson());
        return new JSONObject().put("columns", sections(columns)).put("lanes", sections(lanes))
                .put("cards", array).put("filter", filter);
    }

    private static List<Section> sections(JSONArray array) {
        List<Section> sections = new ArrayList<>();
        if (array != null) {
            for (int i = 0; i < array.length(); i++) {
                JSONObject section = array.optJSONObject(i);
                if (section != null) sections.add(new Section(section));
            }
        }
        return sections;
    }

    private static JSONArray sections(List<Section> sections) throws JSONException {
        JSONArray array = new JSONArray();
        for (Section section : sections) array.put(section.toJson());
        return array;
    }

    static int sectionIndex(List<Section> sections, String id) {
        for (int i = 0; i < sections.size(); i++) if (sections.get(i).id.equals(id)) return i;
        return -1;
    }

    List<Section> visibleColumns() {
        List<Section> visible = new ArrayList<>();
        for (Section column : columns) if (!column.hidden) visible.add(column);
        return visible;
    }

    List<Card> cardsIn(Section column, Section lane, boolean filtered) {
        String search = filtered ? filter.toLowerCase(Locale.ROOT) : "";
        List<Card> result = new ArrayList<>();
        for (Card card : cards) {
            if (card.column.equals(column.id) && card.lane.equals(lane.id) && matches(card, search)) result.add(card);
        }
        return result;
    }

    private static boolean matches(Card card, String search) {
        return search.isEmpty() || card.title.toLowerCase(Locale.ROOT).contains(search)
                || card.description.toLowerCase(Locale.ROOT).contains(search);
    }

    Map<String, Map<String, List<Card>>> filteredCards() {
        Map<String, Map<String, List<Card>>> result = new HashMap<>();
        String query = filter.toLowerCase(Locale.ROOT);
        for (Card card : cards) {
            if (!matches(card, query)) continue;
            result.computeIfAbsent(card.lane, ignored -> new HashMap<>())
                    .computeIfAbsent(card.column, ignored -> new ArrayList<>()).add(card);
        }
        return result;
    }

    void move(Card card, int offset) {
        int column = sectionIndex(columns, card.column);
        int lane = sectionIndex(lanes, card.lane);
        List<Card> cell = cardsIn(columns.get(column), lanes.get(lane), false);
        int target = cell.indexOf(card) + offset;
        if (target >= 0 && target < cell.size()) {
            Collections.swap(cards, cards.indexOf(card), cards.indexOf(cell.get(target)));
        }
    }

    void replaceSection(List<Section> sections, Section removed, Section replacement) {
        for (Card card : cards) {
            if (sections == columns && card.column.equals(removed.id)) card.column = replacement.id;
            if (sections == lanes && card.lane.equals(removed.id)) card.lane = replacement.id;
        }
        sections.remove(removed);
        if (sections == columns && visibleColumns().isEmpty()) replacement.hidden = false;
    }

    private float laneHeight(List<Section> visible, Map<String, List<Card>> laneCards) {
        int count = 0;
        for (Section col : visible) count = Math.max(count,
                laneCards.getOrDefault(col.id, Collections.emptyList()).size());
        float label = showLanes() ? SECTION_HEIGHT : 0;
        return label + PAD + Math.max(1, count) * (CARD_HEIGHT + PAD);
    }

    private boolean showLanes() {
        return lanes.size() > 1 || !lanes.get(0).name.isEmpty();
    }

    @Override float width() { return visibleColumns().size() * COLUMN_WIDTH; }

    @Override float height() {
        List<Section> visible = visibleColumns();
        Map<String, Map<String, List<Card>>> indexed = filteredCards();
        float result = SECTION_HEIGHT;
        for (Section lane : lanes) result += laneHeight(visible, indexed.getOrDefault(lane.id, Collections.emptyMap()));
        return result;
    }

    @Override void draw(Canvas canvas, Paint paint, RectF bounds) {
        List<Section> visible = visibleColumns();
        Map<String, Map<String, List<Card>>> indexed = filteredCards();
        RectF rect = new RectF();
        for (int col = 0; col < visible.size(); col++) {
            float x = bounds.left + col * COLUMN_WIDTH;
            rect.set(x, bounds.top, x + COLUMN_WIDTH, bounds.top + SECTION_HEIGHT);
            box(canvas, paint, rect, 0, PALE, LINE);
            String name = visible.get(col).name;
            line(canvas, paint, name.isEmpty() ? BoardTable.columnLabel(col) : name,
                    x + 12, rect.centerY(), COLUMN_WIDTH - 24, 15, INK, true);
        }
        float y = bounds.top + SECTION_HEIGHT;
        for (int laneIndex = 0; laneIndex < lanes.size(); laneIndex++) {
            Section lane = lanes.get(laneIndex);
            Map<String, List<Card>> laneCards = indexed.getOrDefault(lane.id, Collections.emptyMap());
            float bottom = y + laneHeight(visible, laneCards);
            if (showLanes()) {
                rect.set(bounds.left, y, bounds.right, y + SECTION_HEIGHT);
                box(canvas, paint, rect, 0, Color.WHITE, LINE);
                line(canvas, paint, lane.name.isEmpty() ? Integer.toString(laneIndex + 1) : lane.name,
                        bounds.left + 12, rect.centerY(), bounds.width() - 24, 13, INK, true);
                y += SECTION_HEIGHT;
            }
            for (int col = 0; col < visible.size(); col++) {
                float x = bounds.left + col * COLUMN_WIDTH;
                rect.set(x, y, x + COLUMN_WIDTH, bottom);
                box(canvas, paint, rect, 0, 0xfff7f7f7, LINE);
                List<Card> cell = laneCards.getOrDefault(visible.get(col).id, Collections.emptyList());
                for (int i = 0; i < cell.size(); i++) {
                    drawCard(canvas, paint, rect, cell.get(i), x, y + PAD + i * (CARD_HEIGHT + PAD));
                }
            }
            y = bottom;
        }
        paint.setTypeface(Typeface.DEFAULT);
    }

    private void drawCard(Canvas canvas, Paint paint, RectF rect, Card card, float x, float y) {
        rect.set(x + PAD, y, x + COLUMN_WIDTH - PAD, y + CARD_HEIGHT);
        if (canvas.quickReject(rect)) return;
        box(canvas, paint, rect, 5, CARD_COLORS[card.color], LINE);
        boolean hasDescription = !card.description.isEmpty();
        float width = rect.width() - 20;
        line(canvas, paint, card.title, rect.left + 10, y + (hasDescription ? 19 : CARD_HEIGHT / 2),
                width, 15, INK, true);
        if (hasDescription) {
            line(canvas, paint, card.description, rect.left + 10, y + 42, width, 12, 0xff454545, false);
        }
    }

    @Override String searchText() {
        StringBuilder text = new StringBuilder();
        for (Section section : columns) append(text, section.name);
        for (Section section : lanes) append(text, section.name);
        for (Card card : cards) {
            append(text, card.title);
            append(text, card.description);
        }
        return text.toString();
    }
}
