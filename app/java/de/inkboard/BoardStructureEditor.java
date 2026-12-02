package de.inkboard;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Predicate;

final class BoardStructureEditor {
    private static final int[] MIND_COLORS = {R.string.structure_black, R.string.structure_blue,
            R.string.structure_teal, R.string.structure_red, R.string.structure_ochre, R.string.structure_purple};
    private static final int[] KANBAN_COLORS = {R.string.structure_white, R.string.structure_gray,
            R.string.structure_blue, R.string.structure_teal, R.string.structure_red, R.string.structure_ochre};
    private static final int[] NODE_SHAPES = {R.string.structure_rounded, R.string.structure_rectangle,
            R.string.structure_underline};
    private static final int[] TIMELINE_STATUSES = {R.string.structure_to_do, R.string.structure_in_progress,
            R.string.structure_done};
    private static final int CELL_WIDTH = 145;
    private static final int ROW_NUMBER_WIDTH = 48;
    private static final int CELL_HEIGHT = 46;
    private final Context context;
    private final BoardStructure draft;
    private final LinearLayout panel;
    private final int bodyHeight;
    private final Locale locale;
    private final float density;
    private ScrollView scroll;
    private HorizontalScrollView tableScroll;
    private ListView tableRows;

    static void show(Context context, BoardItem item, Consumer<String> onSave) {
        BoardStructure structure = BoardStructure.parse(item.kind, item.text);
        BoardStructureEditor editor = new BoardStructureEditor(context, structure);
        int title;
        switch (item.kind) {
            case TABLE: title = R.string.structure_table; break;
            case MIND_MAP: title = R.string.structure_mind_map; break;
            case KANBAN: title = R.string.structure_kanban; break;
            default: title = R.string.structure_timeline; break;
        }
        String original = structure.encode();
        AlertDialog dialog = new AlertDialog.Builder(context).setTitle(title).setView(editor.panel)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.structure_save, (d, which) -> {
                    String edited = structure.encode();
                    if (!edited.equals(original)) onSave.accept(edited);
                }).show();
        Window window = dialog.getWindow();
        if (window != null) {
            int screen = context.getResources().getDisplayMetrics().widthPixels;
            window.setLayout(Math.min(editor.dp(780), screen - editor.dp(16)), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private BoardStructureEditor(Context context, BoardStructure draft) {
        this.context = context;
        this.draft = draft;
        density = context.getResources().getDisplayMetrics().density;
        locale = context.getResources().getConfiguration().getLocales().get(0);
        bodyHeight = Math.min(dp(475), context.getResources().getDisplayMetrics().heightPixels * 53 / 100);
        panel = column();
        panel.setPadding(dp(16), 0, dp(16), 0);
        refresh();
    }

    private void refresh() {
        int position = scroll == null ? 0 : scroll.getScrollY();
        int horizontal = tableScroll == null ? 0 : tableScroll.getScrollX();
        int first = tableRows == null ? 0 : tableRows.getFirstVisiblePosition();
        View firstRow = tableRows == null ? null : tableRows.getChildAt(0);
        int firstOffset = firstRow == null ? 0 : firstRow.getTop();
        panel.removeAllViews();
        LinearLayout tools = row();
        HorizontalScrollView toolScroll = new HorizontalScrollView(context);
        toolScroll.setScrollbarFadingEnabled(false);
        toolScroll.addView(tools);
        panel.addView(toolScroll, new LinearLayout.LayoutParams(-1, -2));
        if (draft instanceof BoardTable) {
            BoardTable table = (BoardTable) draft;
            tool(tools, R.string.structure_add_row, () -> {
                table.addRow(table.rows.size(), Collections.emptyList());
                refresh();
                tableRows.setSelection(tableRows.getCount() - 1);
            });
            tool(tools, R.string.structure_add_column, () -> input(R.string.structure_column, "", 0, false, value -> {
                table.addColumn(table.columns.size(), value);
                refresh();
                tableScroll.post(() -> tableScroll.fullScroll(View.FOCUS_RIGHT));
                return true;
            }));
            tool(tools, R.string.structure_filter, () -> filter(table.filter, value -> table.filter = value));
            tool(tools, R.string.structure_csv, () -> input(R.string.structure_csv, table.csv(),
                    R.string.structure_csv_prompt, true, value -> {
                        try {
                            table.replaceCsv(value);
                            refresh();
                            return true;
                        } catch (IllegalArgumentException invalid) {
                            return false;
                        }
                    }));
            createTable(table);
            tableRows.setSelectionFromTop(first, firstOffset);
            tableScroll.post(() -> tableScroll.scrollTo(horizontal, 0));
        } else {
            scroll = new ScrollView(context);
            LinearLayout content = column();
            scroll.addView(content);
            panel.addView(scroll, new LinearLayout.LayoutParams(-1, bodyHeight));
            if (draft instanceof BoardMindMap) {
                BoardMindMap map = (BoardMindMap) draft;
                tool(tools, R.string.structure_add_child, () -> addNode(map, map.root, false));
                tool(tools, map.vertical ? R.string.structure_horizontal_layout : R.string.structure_vertical_layout, () -> {
                    map.vertical = !map.vertical;
                    map.layout();
                    refresh();
                });
                createMindMap(content, map);
            } else if (draft instanceof BoardKanban) {
                BoardKanban kanban = (BoardKanban) draft;
                tool(tools, R.string.structure_add_card, () -> editCard(kanban, null));
                tool(tools, R.string.structure_columns, () -> sections(kanban, kanban.columns));
                tool(tools, R.string.structure_lanes, () -> sections(kanban, kanban.lanes));
                tool(tools, R.string.structure_filter, () -> filter(kanban.filter, value -> kanban.filter = value));
                createKanban(content, kanban);
            } else {
                BoardTimeline timeline = (BoardTimeline) draft;
                tool(tools, R.string.structure_add_task, () -> editTimelineEntry(timeline, new BoardTimeline.Entry(false)));
                tool(tools, R.string.structure_add_milestone, () -> editTimelineEntry(timeline, new BoardTimeline.Entry(true)));
                tool(tools, R.string.structure_date_range, () -> timelineRange(timeline));
                tool(tools, R.string.structure_sort_dates, () -> { timeline.sortByStart(); refresh(); });
                tool(tools, R.string.structure_filter, () -> filter(timeline.filter, value -> timeline.filter = value));
                createTimeline(content, timeline);
            }
            scroll.post(() -> scroll.scrollTo(0, position));
        }
    }

    private void createTable(BoardTable table) {
        tableScroll = new HorizontalScrollView(context);
        panel.addView(tableScroll, new LinearLayout.LayoutParams(-1, bodyHeight));
        LinearLayout grid = column();
        int width = dp(ROW_NUMBER_WIDTH) + table.columns.size() * dp(CELL_WIDTH);
        tableScroll.addView(grid, new HorizontalScrollView.LayoutParams(width, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout headers = row();
        grid.addView(headers, new LinearLayout.LayoutParams(-1, dp(CELL_HEIGHT)));
        cell(headers, "#", ROW_NUMBER_WIDTH, true);
        for (int i = 0; i < table.columns.size(); i++) {
            int field = i;
            String name = table.columns.get(i);
            TextView column = cell(headers, name.isEmpty() ? BoardTable.columnLabel(i) : name, CELL_WIDTH, true);
            column.setOnClickListener(v -> tableColumnMenu(table, field, v));
        }
        List<ArrayList<String>> rows = table.visibleRows();
        tableRows = new ListView(context);
        tableRows.setDivider(null);
        grid.addView(tableRows, new LinearLayout.LayoutParams(-1, 0, 1));
        tableRows.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return rows.size(); }
            @Override public Object getItem(int position) { return rows.get(position); }
            @Override public long getItemId(int position) { return position; }
            @Override public View getView(int position, View recycled, ViewGroup parent) {
                ArrayList<String> record = rows.get(position);
                LinearLayout line = recycled == null ? row() : (LinearLayout) recycled;
                if (line.getChildCount() == 0) {
                    line.setLayoutParams(new android.widget.AbsListView.LayoutParams(-1, dp(CELL_HEIGHT)));
                    cell(line, "", ROW_NUMBER_WIDTH, true);
                    for (int i = 0; i < table.columns.size(); i++) cell(line, "", CELL_WIDTH, false);
                }
                TextView number = (TextView) line.getChildAt(0);
                number.setText(Integer.toString(position + 1));
                number.setOnClickListener(v -> tableRowMenu(table, record, v));
                for (int i = 0; i < table.columns.size(); i++) {
                    int field = i;
                    TextView text = (TextView) line.getChildAt(i + 1);
                    String column = table.columns.get(i);
                    String value = record.get(i);
                    String heading = column.isEmpty() ? BoardTable.columnLabel(i) : column;
                    text.setText(value);
                    text.setContentDescription(heading + " · " + (position + 1) + (value.isEmpty() ? "" : " · " + value));
                    text.setOnClickListener(v -> input(heading, record.get(field), 0, true, edited -> {
                        record.set(field, edited);
                        refresh();
                        return true;
                    }));
                }
                return line;
            }
        });
    }

    private TextView cell(LinearLayout row, String text, int width, boolean heading) {
        TextView view = text(text, heading);
        view.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        view.setSingleLine();
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setPadding(dp(8), 0, dp(8), 0);
        GradientDrawable box = new GradientDrawable();
        box.setColor(heading ? BoardStructure.PALE : Color.WHITE);
        box.setStroke(dp(1), 0xffb4b4b4);
        view.setBackground(box);
        row.addView(view, new LinearLayout.LayoutParams(dp(width), dp(CELL_HEIGHT)));
        return view;
    }

    private void tableColumnMenu(BoardTable table, int column, View anchor) {
        Actions actions = new Actions(anchor);
        actions.add(R.string.structure_rename, () -> input(R.string.structure_column, table.columns.get(column),
                0, false, value -> { table.columns.set(column, value); refresh(); return true; }));
        if (column > 0) actions.add(R.string.structure_move_left, () -> { table.moveColumn(column, column - 1); refresh(); });
        if (column + 1 < table.columns.size()) {
            actions.add(R.string.structure_move_right, () -> { table.moveColumn(column, column + 1); refresh(); });
        }
        actions.add(R.string.structure_sort_up, () -> { table.sort(column, locale, true); refresh(); });
        actions.add(R.string.structure_sort_down, () -> { table.sort(column, locale, false); refresh(); });
        if (table.columns.size() > 1) {
            actions.add(R.string.structure_delete, () -> { table.removeColumn(column); refresh(); });
        }
        actions.show();
    }

    private void tableRowMenu(BoardTable table, ArrayList<String> row, View anchor) {
        int index = 0;
        while (table.rows.get(index) != row) index++;
        final int source = index;
        Actions actions = new Actions(anchor);
        actions.add(R.string.structure_duplicate, () -> { table.addRow(source + 1, row); refresh(); });
        if (source > 0) {
            actions.add(R.string.structure_move_up, () -> { Collections.swap(table.rows, source, source - 1); refresh(); });
        }
        if (source + 1 < table.rows.size()) {
            actions.add(R.string.structure_move_down, () -> { Collections.swap(table.rows, source, source + 1); refresh(); });
        }
        actions.add(R.string.structure_delete, () -> { table.rows.remove(source); refresh(); });
        actions.show();
    }

    private void createMindMap(LinearLayout content, BoardMindMap map) {
        for (BoardMindMap.Node node : map.visibleNodes()) {
            BoardMindMap.Node parent = map.parent(node);
            String detail = parent == null ? label(R.string.structure_root)
                    : label(R.string.structure_parent) + " · " + nodeLabel(map, parent);
            if (node.collapsed) detail += " · +" + map.descendants(node).size();
            entry(content, nodeLabel(map, node), detail, BoardMindMap.COLORS[node.color],
                    () -> input(R.string.structure_node, node.label, 0, true, value -> {
                        node.label = value;
                        refresh();
                        return true;
                    }), anchor -> mindNodeMenu(map, node, anchor));
        }
    }

    private String nodeLabel(BoardMindMap map, BoardMindMap.Node node) {
        return node.label.isEmpty() ? label(node == map.root ? R.string.structure_root : R.string.structure_unnamed)
                : node.label;
    }

    private void addNode(BoardMindMap map, BoardMindMap.Node parent, boolean sibling) {
        input(sibling ? R.string.structure_add_sibling : R.string.structure_add_child, "", 0, true, value -> {
            map.add(parent, value);
            refresh();
            return true;
        });
    }

    private void mindNodeMenu(BoardMindMap map, BoardMindMap.Node node, View anchor) {
        Actions actions = new Actions(anchor);
        actions.add(R.string.structure_add_child, () -> addNode(map, node, false));
        BoardMindMap.Node parent = map.parent(node);
        if (parent != null) {
            actions.add(R.string.structure_add_sibling, () -> addNode(map, parent, true));
            List<BoardMindMap.Node> siblings = map.children(parent);
            int index = siblings.indexOf(node);
            if (index > 0) actions.add(R.string.structure_move_up, () -> { map.move(node, -1); refresh(); });
            if (index < siblings.size() - 1) {
                actions.add(R.string.structure_move_down, () -> { map.move(node, 1); refresh(); });
            }
            actions.add(R.string.structure_change_parent, () -> {
                List<BoardMindMap.Node> choices = map.parentChoices(node);
                String[] names = new String[choices.size()];
                for (int i = 0; i < choices.size(); i++) names[i] = nodeLabel(map, choices.get(i));
                choose(R.string.structure_change_parent, names, indexChosen -> {
                    map.reparent(node, choices.get(indexChosen));
                    refresh();
                });
            });
        }
        if (!map.children(node).isEmpty()) {
            actions.add(node.collapsed ? R.string.structure_expand : R.string.structure_collapse, () -> {
                node.collapsed = !node.collapsed;
                map.layout();
                refresh();
            });
        }
        actions.add(R.string.structure_change_color, () -> choose(R.string.structure_change_color, labels(MIND_COLORS),
                index -> { node.color = index; refresh(); }));
        String[] shapes = labels(NODE_SHAPES);
        if (node == map.root) shapes = new String[]{shapes[0], shapes[1]};
        String[] availableShapes = shapes;
        actions.add(R.string.structure_change_shape, () -> choose(R.string.structure_change_shape, availableShapes,
                index -> { node.shape = index; refresh(); }));
        if (parent != null) {
            actions.add(R.string.structure_delete, () -> {
                if (map.children(node).isEmpty()) {
                    map.remove(node);
                    refresh();
                } else {
                    confirm(R.string.structure_delete_branch, () -> { map.remove(node); refresh(); });
                }
            });
        }
        actions.show();
    }

    private void createKanban(LinearLayout content, BoardKanban kanban) {
        Map<String, Map<String, List<BoardKanban.Card>>> indexed = kanban.filteredCards();
        List<BoardKanban.Section> columns = kanban.visibleColumns();
        for (BoardKanban.Section lane : kanban.lanes) {
            if (kanban.lanes.size() > 1 || !lane.name.isEmpty()) heading(content, sectionName(kanban.lanes, lane));
            Map<String, List<BoardKanban.Card>> laneCards = indexed.getOrDefault(lane.id, Collections.emptyMap());
            for (BoardKanban.Section column : columns) {
                LinearLayout title = row();
                title.setGravity(Gravity.CENTER_VERTICAL);
                content.addView(title);
                TextView label = text(sectionName(kanban.columns, column), true);
                label.setPadding(dp(4), 0, 0, 0);
                title.addView(label, new LinearLayout.LayoutParams(0, dp(36), 1));
                label.setGravity(Gravity.CENTER_VERTICAL);
                tool(title, R.string.structure_add_card, () -> editCard(kanban, new BoardKanban.Card(column, lane)));
                for (BoardKanban.Card card : laneCards.getOrDefault(column.id, Collections.emptyList())) {
                    String name = card.title.isEmpty() ? label(R.string.structure_unnamed) : card.title;
                    entry(content, name, card.description, BoardStructure.INK, () -> editCard(kanban, card),
                            anchor -> cardMenu(kanban, card, column, lane, anchor));
                }
            }
        }
    }

    private void editCard(BoardKanban kanban, BoardKanban.Card existing) {
        BoardKanban.Card card = existing == null
                ? new BoardKanban.Card(kanban.visibleColumns().get(0), kanban.lanes.get(0)) : existing;
        LinearLayout fields = column();
        fields.setPadding(dp(24), 0, dp(24), 0);
        EditText title = field(card.title, false);
        title.setHint(R.string.structure_title);
        fields.addView(title);
        EditText description = field(card.description, true);
        description.setMinLines(2);
        description.setMaxLines(5);
        description.setHint(R.string.structure_description);
        fields.addView(description);
        Spinner columns = spinner(fields, R.string.structure_column, sectionNames(kanban.columns),
                BoardKanban.sectionIndex(kanban.columns, card.column));
        Spinner lanes = spinner(fields, R.string.structure_lane, sectionNames(kanban.lanes),
                BoardKanban.sectionIndex(kanban.lanes, card.lane));
        Spinner colors = spinner(fields, R.string.structure_change_color, labels(KANBAN_COLORS), card.color);
        ScrollView form = new ScrollView(context);
        form.addView(fields);
        AlertDialog dialog = new AlertDialog.Builder(context).setTitle(R.string.structure_card).setView(form)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.structure_save, (d, which) -> {
                    card.title = title.getText().toString();
                    card.description = description.getText().toString();
                    card.column = kanban.columns.get(columns.getSelectedItemPosition()).id;
                    card.lane = kanban.lanes.get(lanes.getSelectedItemPosition()).id;
                    card.color = colors.getSelectedItemPosition();
                    if (!kanban.cards.contains(card)) kanban.cards.add(card);
                    refresh();
                }).create();
        dialog.show();
    }

    private void cardMenu(BoardKanban kanban, BoardKanban.Card card, BoardKanban.Section column,
                          BoardKanban.Section lane, View anchor) {
        Actions actions = new Actions(anchor);
        actions.add(R.string.structure_duplicate, () -> {
            BoardKanban.Card copy = new BoardKanban.Card(column, lane);
            copy.title = card.title;
            copy.description = card.description;
            copy.color = card.color;
            kanban.cards.add(kanban.cards.indexOf(card) + 1, copy);
            refresh();
        });
        List<BoardKanban.Card> cell = kanban.cardsIn(column, lane, false);
        int index = cell.indexOf(card);
        if (index > 0) actions.add(R.string.structure_move_up, () -> { kanban.move(card, -1); refresh(); });
        if (index + 1 < cell.size()) actions.add(R.string.structure_move_down, () -> { kanban.move(card, 1); refresh(); });
        actions.add(R.string.structure_delete, () -> { kanban.cards.remove(card); refresh(); });
        actions.show();
    }

    private void sections(BoardKanban kanban, List<BoardKanban.Section> sections) {
        boolean columns = sections == kanban.columns;
        String[] names = sectionNames(sections);
        String[] options = java.util.Arrays.copyOf(names, names.length + 1);
        options[names.length] = label(columns ? R.string.structure_add_column : R.string.structure_add_lane);
        choose(columns ? R.string.structure_columns : R.string.structure_lanes, options, index -> {
            if (index == sections.size()) {
                input(columns ? R.string.structure_column : R.string.structure_lane, "", 0, false, value -> {
                    sections.add(new BoardKanban.Section(value));
                    refresh();
                    return true;
                });
            } else {
                editSection(kanban, sections, index);
            }
        });
    }

    private void editSection(BoardKanban kanban, List<BoardKanban.Section> sections, int index) {
        BoardKanban.Section section = sections.get(index);
        boolean columns = sections == kanban.columns;
        List<Integer> names = new ArrayList<>();
        List<Runnable> handlers = new ArrayList<>();
        names.add(R.string.structure_rename);
        handlers.add(() -> input(columns ? R.string.structure_column : R.string.structure_lane, section.name, 0,
                false, value -> { section.name = value; refresh(); return true; }));
        if (index > 0) {
            names.add(columns ? R.string.structure_move_left : R.string.structure_move_up);
            handlers.add(() -> { Collections.swap(sections, index, index - 1); refresh(); });
        }
        if (index + 1 < sections.size()) {
            names.add(columns ? R.string.structure_move_right : R.string.structure_move_down);
            handlers.add(() -> { Collections.swap(sections, index, index + 1); refresh(); });
        }
        if (columns && (section.hidden || kanban.visibleColumns().size() > 1)) {
            names.add(section.hidden ? R.string.structure_show : R.string.structure_hide);
            handlers.add(() -> { section.hidden = !section.hidden; refresh(); });
        }
        if (sections.size() > 1) {
            names.add(R.string.structure_delete);
            handlers.add(() -> removeSection(kanban, sections, section));
        }
        String[] options = new String[names.size()];
        for (int i = 0; i < names.size(); i++) options[i] = label(names.get(i));
        choose(sectionName(sections, section), options, command -> handlers.get(command).run());
    }

    private void removeSection(BoardKanban kanban, List<BoardKanban.Section> sections, BoardKanban.Section section) {
        List<BoardKanban.Section> replacements = new ArrayList<>(sections);
        replacements.remove(section);
        boolean used = false;
        for (BoardKanban.Card card : kanban.cards) {
            if ((sections == kanban.columns ? card.column : card.lane).equals(section.id)) {
                used = true;
                break;
            }
        }
        if (!used) {
            kanban.replaceSection(sections, section, replacements.get(0));
            refresh();
            return;
        }
        choose(R.string.structure_delete_section, sectionNames(replacements), index -> {
            kanban.replaceSection(sections, section, replacements.get(index));
            refresh();
        });
    }

    private String[] sectionNames(List<BoardKanban.Section> sections) {
        String[] names = new String[sections.size()];
        for (int i = 0; i < sections.size(); i++) names[i] = sectionName(sections, sections.get(i));
        return names;
    }

    private String sectionName(List<BoardKanban.Section> sections, BoardKanban.Section section) {
        String name = section.name.isEmpty() ? Integer.toString(sections.indexOf(section) + 1) : section.name;
        return section.hidden ? name + " · " + label(R.string.structure_hidden) : name;
    }

    private void createTimeline(LinearLayout content, BoardTimeline timeline) {
        for (BoardTimeline.Entry record : timeline.visibleEntries()) {
            String name = record.title.isEmpty() ? label(record.milestone
                    ? R.string.structure_milestone : R.string.structure_unnamed) : record.title;
            String dates = displayDate(record.start);
            if (!record.milestone && !record.end.equals(record.start)) dates += " – " + displayDate(record.end);
            String detail = dates + " · " + label(TIMELINE_STATUSES[record.status]);
            entry(content, name, detail, BoardTimeline.STATUS_COLORS[record.status],
                    () -> editTimelineEntry(timeline, record), anchor -> timelineEntryMenu(timeline, record, anchor));
        }
    }

    private void timelineEntryMenu(BoardTimeline timeline, BoardTimeline.Entry record, View anchor) {
        int index = timeline.entries.indexOf(record);
        Actions actions = new Actions(anchor);
        actions.add(R.string.structure_duplicate, () -> {
            timeline.entries.add(index + 1, new BoardTimeline.Entry(record));
            refresh();
        });
        if (index > 0) actions.add(R.string.structure_move_up, () -> {
            Collections.swap(timeline.entries, index, index - 1);
            refresh();
        });
        if (index + 1 < timeline.entries.size()) actions.add(R.string.structure_move_down, () -> {
            Collections.swap(timeline.entries, index, index + 1);
            refresh();
        });
        actions.add(R.string.structure_delete, () -> { timeline.entries.remove(record); refresh(); });
        actions.show();
    }

    private void editTimelineEntry(BoardTimeline timeline, BoardTimeline.Entry record) {
        LinearLayout form = column();
        form.setPadding(dp(24), 0, dp(24), 0);
        EditText title = field(record.title, false);
        title.setHint(R.string.structure_title);
        form.addView(title);
        EditText description = field(record.description, true);
        description.setHint(R.string.structure_description);
        description.setMinLines(2);
        description.setMaxLines(5);
        form.addView(description);
        DateField start = new DateField(form, record.milestone ? R.string.structure_date
                : R.string.structure_start, record.start);
        DateField end = record.milestone ? start : new DateField(form, R.string.structure_end, record.end);
        Spinner status = spinner(form, R.string.structure_status, labels(TIMELINE_STATUSES), record.status);
        showDateForm(record.milestone ? R.string.structure_milestone : R.string.structure_task, form, start, end, () -> {
            record.title = title.getText().toString();
            record.description = description.getText().toString();
            record.start = start.value;
            record.end = end.value;
            record.status = status.getSelectedItemPosition();
            if (!timeline.entries.contains(record)) timeline.entries.add(record);
            refresh();
        });
    }

    private void timelineRange(BoardTimeline timeline) {
        int[] options = {R.string.structure_auto_range, R.string.structure_custom_range};
        choose(R.string.structure_date_range, labels(options), index -> {
            if (index == 0) {
                timeline.rangeStart = timeline.rangeEnd = null;
                refresh();
                return;
            }
            LinearLayout form = column();
            form.setPadding(dp(24), 0, dp(24), 0);
            LocalDate[] range = timeline.dateRange();
            DateField start = new DateField(form, R.string.structure_start, range[0]);
            DateField end = new DateField(form, R.string.structure_end, range[1]);
            showDateForm(R.string.structure_date_range, form, start, end, () -> {
                timeline.rangeStart = start.value;
                timeline.rangeEnd = end.value;
                refresh();
            });
        });
    }

    private void showDateForm(int title, LinearLayout form, DateField start, DateField end, Runnable save) {
        TextView error = text(label(R.string.structure_invalid_dates), false);
        error.setVisibility(View.GONE);
        form.addView(error);
        ScrollView scroll = new ScrollView(context);
        scroll.addView(form);
        AlertDialog dialog = new AlertDialog.Builder(context).setTitle(title).setView(scroll)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.structure_save, null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (end.value.isBefore(start.value)) {
                error.setVisibility(View.VISIBLE);
            } else {
                save.run();
                dialog.dismiss();
            }
        });
    }

    private String displayDate(LocalDate date) {
        return DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(date);
    }

    private final class DateField {
        private LocalDate value;

        DateField(LinearLayout form, int title, LocalDate value) {
            this.value = value;
            form.addView(text(label(title), true));
            Button picker = new Button(context, null, android.R.attr.borderlessButtonStyle);
            picker.setText(displayDate(value));
            picker.setContentDescription(label(title) + " · " + displayDate(value));
            picker.setOnClickListener(v -> {
                LocalDate date = this.value;
                DatePickerDialog calendar = new DatePickerDialog(context, (view, year, month, day) -> {
                    this.value = LocalDate.of(year, month + 1, day);
                    picker.setText(displayDate(this.value));
                    picker.setContentDescription(label(title) + " · " + displayDate(this.value));
                }, date.getYear(), date.getMonthValue() - 1, date.getDayOfMonth());
                calendar.show();
            });
            form.addView(picker, new LinearLayout.LayoutParams(-1, dp(48)));
        }
    }

    private void filter(String original, Consumer<String> apply) {
        input(R.string.structure_filter, original, R.string.structure_filter_prompt, false, value -> {
            apply.accept(value);
            refresh();
            return true;
        });
    }

    private void input(int title, String start, int hint, boolean multiline, Predicate<String> commit) {
        input(label(title), start, hint, multiline, commit);
    }

    private void input(String title, String start, int hint, boolean multiline, Predicate<String> commit) {
        LinearLayout form = column();
        form.setPadding(dp(22), dp(4), dp(22), 0);
        if (hint != 0) form.addView(text(label(hint), false));
        EditText field = field(start, multiline);
        form.addView(field);
        if (multiline) {
            field.setMinLines(3);
            field.setMaxLines(10);
        }
        AlertDialog dialog = new AlertDialog.Builder(context).setTitle(title).setView(form)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.structure_save, null).create();
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                if (commit.test(field.getText().toString())) dialog.dismiss();
                else field.setError(label(R.string.structure_csv_bad));
            });
            field.requestFocus();
        });
        Window window = dialog.getWindow();
        if (window != null) window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        dialog.show();
    }

    private EditText field(String value, boolean multiline) {
        EditText field = new EditText(context);
        field.setText(value);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | (multiline ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        field.setGravity(Gravity.TOP | Gravity.START);
        field.setSelectAllOnFocus(!multiline);
        return field;
    }

    private Spinner spinner(LinearLayout form, int title, String[] choices, int current) {
        TextView label = text(label(title), true);
        form.addView(label);
        Spinner spinner = new Spinner(context);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(context, android.R.layout.simple_spinner_item, choices);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(Math.max(0, current));
        form.addView(spinner);
        return spinner;
    }

    private void choose(int title, String[] options, IntConsumer select) {
        choose(label(title), options, select);
    }

    private void choose(String title, String[] options, IntConsumer select) {
        new AlertDialog.Builder(context).setTitle(title).setItems(options, (dialog, which) -> select.accept(which))
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    private void confirm(int title, Runnable action) {
        new AlertDialog.Builder(context).setTitle(title).setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.structure_delete, (dialog, which) -> action.run()).show();
    }

    private void entry(LinearLayout content, String label, String detail, int color, Runnable open,
                       Consumer<View> menu) {
        LinearLayout entry = row();
        entry.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout captions = column();
        captions.setPadding(dp(8), dp(8), 0, dp(8));
        captions.setMinimumHeight(dp(48));
        TextView main = text(label, true);
        main.setTextColor(color);
        main.setMaxLines(2);
        main.setEllipsize(TextUtils.TruncateAt.END);
        captions.addView(main);
        if (!detail.isEmpty()) {
            TextView secondary = text(detail, false);
            secondary.setMaxLines(2);
            secondary.setEllipsize(TextUtils.TruncateAt.END);
            captions.addView(secondary);
        }
        captions.setFocusable(true);
        captions.setOnClickListener(v -> open.run());
        entry.addView(captions, new LinearLayout.LayoutParams(0, -2, 1));
        Button button = new Button(context, null, android.R.attr.borderlessButtonStyle);
        button.setText("⋮");
        button.setContentDescription(context.getString(R.string.structure_item_actions, label));
        button.setMinWidth(0);
        button.setOnClickListener(menu::accept);
        entry.addView(button, new LinearLayout.LayoutParams(dp(48), dp(48)));
        content.addView(entry);
        View divider = new View(context);
        divider.setBackgroundColor(0xffdadada);
        content.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
    }

    private void heading(LinearLayout content, String label) {
        TextView title = text(label, true);
        title.setPadding(dp(8), dp(8), dp(8), dp(8));
        title.setBackgroundColor(BoardStructure.PALE);
        content.addView(title);
    }

    private void tool(LinearLayout tools, int label, Runnable action) {
        Button button = new Button(context, null, android.R.attr.borderlessButtonStyle);
        button.setText(label);
        button.setAllCaps(false);
        button.setMinWidth(0);
        button.setOnClickListener(v -> action.run());
        tools.addView(button, new LinearLayout.LayoutParams(-2, dp(48)));
    }

    private TextView text(String value, boolean bold) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(15);
        view.setTextColor(BoardStructure.INK);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    private LinearLayout row() {
        return new LinearLayout(context);
    }

    private LinearLayout column() {
        LinearLayout group = new LinearLayout(context);
        group.setOrientation(LinearLayout.VERTICAL);
        return group;
    }

    private String label(int id) { return context.getString(id); }

    private String[] labels(int[] ids) {
        String[] strings = new String[ids.length];
        for (int i = 0; i < ids.length; i++) strings[i] = label(ids[i]);
        return strings;
    }

    private int dp(int value) { return Math.round(value * density); }

    private final class Actions {
        private final PopupMenu menu;

        Actions(View anchor) { menu = new PopupMenu(context, anchor); }

        void add(int label, Runnable action) {
            menu.getMenu().add(label).setOnMenuItemClickListener(item -> { action.run(); return true; });
        }

        void show() { menu.show(); }
    }
}
