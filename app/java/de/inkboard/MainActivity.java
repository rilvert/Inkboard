package de.inkboard;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.PointF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.os.LocaleList;
import android.text.InputFilter;
import android.text.InputType;
import android.view.DragAndDropPermissions;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.EnumMap;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import org.json.JSONException;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private static final String PREFERENCES = "inkboard";
    private static final String LANGUAGE = "language";
    private static final String PEN_WIDTH = "pen_width";
    private static final String MINIMAP = "minimap";
    private static final int IMPORT_MARKDOWN = 1;
    private static final int MAX_MARKDOWN_BYTES = 1024 * 1024;
    private static final int DARK = 0xff202020;
    private static final int BORDER = 0xffb0b0b0;
    private static final ExecutorService STORAGE = Executors.newSingleThreadExecutor();

    private final EnumMap<BoardView.Tool, ImageButton> tools = new EnumMap<>(BoardView.Tool.class);
    private final boolean booxDevice = BooxPen.isBoox();
    private FrameLayout frame;
    private BoardView board;
    private BoardStore store;
    private BooxPen booxPen;
    private ImageButton undo, redo, editAction, openAction, minimap, connectionAction, insertAction, multiMode, selectionActions;
    private ImageView nativeIndicator;
    private TextView zoom, width, status;
    private BoardView.Tool tool = BoardView.Tool.PEN;
    private MarkdownThumbnails thumbnails;
    private MarkdownWebView reader;
    private View documentScreen;
    private BoardItem openedDocument;
    private String restoreDocument, legacyShapeClipboard;
    private BoardClipboard restoreClipboard;
    private boolean resumed;
    private boolean nativeAvailable = true;
    private boolean saveFailed;
    private int penWidth;
    private int saveGeneration;

    @Override
    protected void attachBaseContext(Context base) {
        String saved = base.getSharedPreferences(PREFERENCES, MODE_PRIVATE).getString(LANGUAGE, "en");
        Locale locale = "de".equals(saved) ? Locale.GERMAN : Locale.ENGLISH;
        Configuration configuration = new Configuration(base.getResources().getConfiguration());
        configuration.setLocales(new LocaleList(locale));
        super.attachBaseContext(base.createConfigurationContext(configuration));
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        penWidth = Math.max(1, Math.min(12, preferences().getInt(PEN_WIDTH, 3)));
        if (state != null) {
            tool = BoardView.Tool.valueOf(state.getString("tool", BoardView.Tool.PEN.name()));
            restoreDocument = state.getString("document");
            legacyShapeClipboard = state.getString("shapeClipboard");
        }
        Object retained = getLastNonConfigurationInstance();
        if (retained instanceof BoardClipboard) restoreClipboard = (BoardClipboard) retained;
        store = new BoardStore(getFilesDir());
        frame = new FrameLayout(this);
        frame.setBackgroundColor(Color.WHITE);
        setContentView(frame);
        openBoard();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        out.putString("tool", tool.name());
        if (openedDocument != null) out.putString("document", openedDocument.id);
        super.onSaveInstanceState(out);
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        return board == null ? restoreClipboard : board.clipboard();
    }

    private void openBoard() {
        showLoading(false);
        STORAGE.execute(() -> {
            try {
                BoardStore.State state = store.read();
                runOnUiThread(() -> {
                    if (!isDestroyed() && !isFinishing()) {
                        createBoard(state);
                    }
                });
            } catch (IOException | JSONException | IllegalArgumentException error) {
                android.util.Log.e("Inkboard", "Could not load the board", error);
                runOnUiThread(() -> {
                    if (!isDestroyed() && !isFinishing()) {
                        showLoading(true);
                    }
                });
            }
        });
    }

    private void showLoading(boolean failed) {
        frame.removeAllViews();
        LinearLayout panel = new LinearLayout(this);
        panel.setGravity(Gravity.CENTER);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.addView(label(getString(failed ? R.string.load_error : R.string.loading), 16));
        if (failed) {
            panel.addView(action(getString(R.string.retry), R.string.retry, this::openBoard));
        }
        View language = icon(R.drawable.ic_language, R.string.language, this::chooseLanguage);
        frame.addView(panel, new FrameLayout.LayoutParams(-1, -1));
        frame.addView(language, new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP | Gravity.END));
    }

    private void createBoard(BoardStore.State state) {
        thumbnails = new MarkdownThumbnails(frame, () -> board.invalidate());
        board = new BoardView(this, state, booxDevice, this::boardChanged, this::updateInteraction,
                this::openDocument, thumbnails::get, this::editShapeAt, this::showShapeActions);
        if (restoreClipboard != null) {
            board.restoreClipboard(restoreClipboard);
        } else if (legacyShapeClipboard != null) {
            try {
                board.copyShape(BoardItem.fromJson(new JSONObject(legacyShapeClipboard)));
            } catch (JSONException | IllegalArgumentException error) {
                android.util.Log.w("Inkboard", "Could not restore the shape clipboard", error);
            }
        }
        restoreClipboard = null;
        legacyShapeClipboard = null;
        board.setOnDragListener((view, event) -> receiveDrop(event));
        board.setTool(tool);
        board.setPenWidth(penWidth);
        board.setMinimapVisible(preferences().getBoolean(MINIMAP, true));
        if (booxDevice) {
            booxPen = new BooxPen(board, () -> {
                nativeAvailable = false;
                booxPen.stop();
                updateControls();
            });
            board.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> syncPen());
        }

        LinearLayout root = new LinearLayout(this);
        root.setBackgroundColor(Color.WHITE);
        root.setOrientation(LinearLayout.VERTICAL);
        root.addView(header());
        root.addView(separator());
        root.addView(toolbar());
        root.addView(separator());
        root.addView(board, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(separator());
        root.addView(footer());
        frame.removeAllViews();
        frame.addView(root);
        chooseTool(tool);
        if (restoreDocument != null) {
            for (BoardItem item : state.items) {
                if (item.kind == BoardItem.Kind.MARKDOWN && restoreDocument.equals(item.id)) {
                    openDocument(item);
                    break;
                }
            }
            restoreDocument = null;
        }
    }

    private View header() {
        LinearLayout bar = row(12);
        TextView title = label(getString(R.string.app_name), 20);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        bar.addView(title, new LinearLayout.LayoutParams(0, dp(54), 1));
        if (booxDevice) {
            nativeIndicator = new ImageView(this);
            nativeIndicator.setImageResource(R.drawable.ic_native);
            nativeIndicator.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            bar.addView(nativeIndicator, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
        undo = icon(R.drawable.ic_undo, R.string.undo, board::undo);
        redo = icon(R.drawable.ic_redo, R.string.redo, board::redo);
        bar.addView(undo);
        bar.addView(redo);
        selectionActions = icon(R.drawable.ic_selection_actions, R.string.selection_actions, this::showSelectionActions);
        bar.addView(selectionActions);
        bar.addView(icon(R.drawable.ic_import, R.string.import_markdown, this::pickMarkdown));
        bar.addView(icon(R.drawable.ic_language, R.string.language, this::chooseLanguage));
        return bar;
    }

    private View toolbar() {
        HorizontalScrollView scroller = new HorizontalScrollView(this);
        scroller.setFillViewport(true);
        LinearLayout bar = row(8);
        bar.setPadding(dp(8), dp(5), dp(8), dp(5));
        addTool(bar, BoardView.Tool.SELECT, R.drawable.ic_select, R.string.select);
        multiMode = icon(R.drawable.ic_multiselect, R.string.multi_select, this::chooseSelectionMode);
        bar.addView(multiMode);
        addTool(bar, BoardView.Tool.HAND, R.drawable.ic_hand, R.string.hand);
        bar.addView(toolDivider());
        addTool(bar, BoardView.Tool.PEN, R.drawable.ic_pen, R.string.pen);
        addTool(bar, BoardView.Tool.RECTANGLE, R.drawable.ic_rectangle, R.string.rectangle);
        addTool(bar, BoardView.Tool.ELLIPSE, R.drawable.ic_ellipse, R.string.ellipse);
        addTool(bar, BoardView.Tool.DIAMOND, R.drawable.ic_diamond, R.string.diamond);
        addTool(bar, BoardView.Tool.LINE, R.drawable.ic_line, R.string.line);
        addTool(bar, BoardView.Tool.ARROW, R.drawable.ic_arrow, R.string.arrow);
        addTool(bar, BoardView.Tool.ERASER, R.drawable.ic_eraser, R.string.eraser);
        bar.addView(toolDivider());
        bar.addView(icon(R.drawable.ic_note, R.string.add_note, () -> showNote(null)));
        editAction = icon(R.drawable.ic_edit_note, R.string.edit_label, () -> {
            BoardItem item = board.selectedItem();
            if (item != null && item.connector != null) chooseConnectionLabel(item);
            else if (item != null && item.canLabel()) showNote(item);
        });
        bar.addView(editAction);
        openAction = icon(R.drawable.ic_preview, R.string.open_markdown, () -> {
            BoardItem item = board.selectedItem();
            if (item != null && item.kind == BoardItem.Kind.MARKDOWN) openDocument(item);
        });
        bar.addView(openAction);
        scroller.addView(bar);
        return scroller;
    }

    private void addTool(LinearLayout bar, BoardView.Tool type, int drawable, int title) {
        ImageButton button = icon(drawable, title, () -> chooseTool(type));
        bar.addView(button);
        tools.put(type, button);
    }

    private View toolDivider() {
        View line = new View(this);
        line.setBackgroundColor(BORDER);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(1), dp(24));
        params.setMargins(dp(4), 0, dp(4), 0);
        line.setLayoutParams(params);
        return line;
    }

    private View footer() {
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout bar = row(8);
        bar.addView(icon(R.drawable.ic_minus, R.string.zoom_out, () -> board.zoomBy(1 / 1.25f)));
        zoom = label("", 14);
        zoom.setGravity(Gravity.CENTER);
        zoom.setMinWidth(dp(53));
        bar.addView(zoom);
        bar.addView(icon(R.drawable.ic_plus, R.string.zoom_in, () -> board.zoomBy(1.25f)));
        bar.addView(icon(R.drawable.ic_fit, R.string.fit, board::fit));
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        minimap = icon(R.drawable.ic_minimap, R.string.minimap, () -> {
            boolean visible = !board.minimapVisible();
            board.setMinimapVisible(visible);
            preferences().edit().putBoolean(MINIMAP, visible).apply();
            updateInteraction();
        });
        bar.addView(minimap);
        width = action("", R.string.width, this::chooseWidth);
        width.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_width, 0, 0, 0);
        width.setCompoundDrawablePadding(dp(7));
        width.setBackground(background(false, true));
        bar.addView(width);
        connectionAction = icon(R.drawable.ic_connection_settings, R.string.connection_style, () -> {
            BoardItem item = board.selectedItem();
            if (item != null && item.connector != null) showConnectionStyle(item);
        });
        insertAction = icon(R.drawable.ic_insert_step, R.string.insert_step, () -> {
            BoardItem item = board.selectedItem();
            if (board.canInsertStep(item)) chooseInsertStep(item);
        });
        bar.addView(connectionAction);
        bar.addView(insertAction);
        footer.addView(bar);
        status = label(getString(R.string.save_error), 13);
        status.setPadding(dp(14), dp(8), dp(14), dp(8));
        status.setVisibility(View.GONE);
        footer.addView(status);
        return footer;
    }

    private LinearLayout row(int horizontalPadding) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(horizontalPadding), 0, dp(horizontalPadding), 0);
        return row;
    }

    private View separator() {
        View line = new View(this);
        line.setBackgroundColor(BORDER);
        line.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(1)));
        return line;
    }

    private TextView label(String text, int size) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(DARK);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private ImageButton icon(int image, int description, Runnable callback) {
        ImageButton button = new ImageButton(this);
        button.setMinimumWidth(dp(48));
        button.setMinimumHeight(dp(48));
        button.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        button.setImageResource(image);
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.setPadding(dp(12), dp(12), dp(12), dp(12));
        configureAction(button, description, callback);
        return button;
    }

    private void configureAction(View button, int description, Runnable callback) {
        setActionTitle(button, description);
        button.setBackground(background(false, false));
        button.setOnClickListener(view -> callback.run());
        button.setFocusable(true);
    }

    private void setActionTitle(View button, int description) {
        String title = getString(description);
        button.setContentDescription(title);
        button.setTooltipText(title);
    }

    private TextView action(String text, int description, Runnable callback) {
        TextView button = label(text, 14);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setGravity(Gravity.CENTER);
        button.setMinWidth(dp(46));
        button.setMinHeight(dp(48));
        button.setPadding(dp(10), 0, dp(10), 0);
        configureAction(button, description, callback);
        button.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host,
                    android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(android.widget.Button.class.getName());
            }
        });
        return button;
    }

    private RippleDrawable background(boolean selected, boolean outlined) {
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(selected ? DARK : Color.WHITE);
        if (outlined) {
            fill.setStroke(dp(1), DARK);
        }
        fill.setCornerRadius(dp(5));
        return new RippleDrawable(ColorStateList.valueOf(0x28000000), fill, null);
    }

    private void chooseTool(BoardView.Tool next) {
        tool = next;
        board.setTool(next);
        for (BoardView.Tool choice : tools.keySet()) {
            ImageButton button = tools.get(choice);
            boolean active = choice == next;
            setIconSelected(button, active);
        }
        updateInteraction();
    }

    private void setIconSelected(ImageButton button, boolean active) {
        button.setSelected(active);
        button.setColorFilter(active ? Color.WHITE : DARK);
        button.setBackground(background(active, false));
    }

    private void updateControls() {
        if (undo == null) {
            return;
        }
        enable(undo, board.canUndo());
        enable(redo, board.canRedo());
        zoom.setText(getString(R.string.zoom_percent, board.zoomPercent()));
        if (minimap.isSelected() != board.minimapVisible()) {
            setIconSelected(minimap, board.minimapVisible());
        }
        width.setText(String.valueOf(penWidth));
        width.setContentDescription(getString(R.string.width_value, penWidth));
        width.setTooltipText(getString(R.string.width_value, penWidth));
        BoardItem selected = board.selectedItem();
        selectionActions.setVisibility(board.hasSelection() ? View.VISIBLE : View.GONE);
        BoardView.SelectionMode mode = board.selectionMode();
        updateSelectionModeIcon(mode);
        ImageButton single = tools.get(BoardView.Tool.SELECT);
        boolean singleActive = tool == BoardView.Tool.SELECT && mode == BoardView.SelectionMode.SINGLE;
        if (single.isSelected() != singleActive) setIconSelected(single, singleActive);
        boolean connectionSelected = selected != null && selected.connector != null;
        width.setVisibility(connectionSelected ? View.GONE : View.VISIBLE);
        connectionAction.setVisibility(connectionSelected ? View.VISIBLE : View.GONE);
        insertAction.setVisibility(board.canInsertStep(selected) ? View.VISIBLE : View.GONE);
        enable(editAction, selected != null && selected.canLabel());
        setActionTitle(editAction, connectionSelected ? R.string.connection_labels
                : selected != null && selected.kind == BoardItem.Kind.NOTE ? R.string.edit_note : R.string.edit_label);
        openAction.setVisibility(selected != null && selected.kind == BoardItem.Kind.MARKDOWN
                ? View.VISIBLE : View.GONE);
        status.setVisibility(saveFailed ? View.VISIBLE : View.GONE);
        if (nativeIndicator != null) {
            boolean nativePen = nativeAvailable && tool == BoardView.Tool.PEN;
            nativeIndicator.setVisibility(tool == BoardView.Tool.PEN ? View.VISIBLE : View.INVISIBLE);
            nativeIndicator.setColorFilter(nativePen ? DARK : 0xff8a8a8a);
            String description = getString(nativePen ? R.string.native_on : R.string.native_off);
            nativeIndicator.setContentDescription(description);
            nativeIndicator.setTooltipText(description);
        }
    }

    private void updateSelectionModeIcon(BoardView.SelectionMode mode) {
        int icon;
        int description;
        switch (mode) {
            case RECTANGLE: icon = R.drawable.ic_select_rect; description = R.string.rectangle_select; break;
            case LASSO: icon = R.drawable.ic_lasso; description = R.string.lasso_select; break;
            case TOGGLE: icon = R.drawable.ic_multiselect; description = R.string.toggle_select; break;
            default: icon = R.drawable.ic_multiselect; description = R.string.multi_select; break;
        }
        String title = getString(description);
        if (!title.contentEquals(multiMode.getContentDescription())) {
            multiMode.setImageResource(icon);
            setActionTitle(multiMode, description);
        }
        boolean active = mode != BoardView.SelectionMode.SINGLE;
        if (multiMode.isSelected() != active) setIconSelected(multiMode, active);
    }

    private void chooseSelectionMode() {
        LinearLayout panel = row(4);
        PopupWindow popup = newBoardPopup(panel);
        addSelectionMode(panel, popup, BoardView.SelectionMode.TOGGLE,
                R.drawable.ic_multiselect, R.string.toggle_select);
        addSelectionMode(panel, popup, BoardView.SelectionMode.RECTANGLE,
                R.drawable.ic_select_rect, R.string.rectangle_select);
        addSelectionMode(panel, popup, BoardView.SelectionMode.LASSO,
                R.drawable.ic_lasso, R.string.lasso_select);
        popup.showAsDropDown(multiMode);
    }

    private void addSelectionMode(LinearLayout panel, PopupWindow popup, BoardView.SelectionMode mode,
                                  int drawable, int label) {
        ImageButton button = icon(drawable, label, () -> {
            popup.dismiss();
            chooseTool(BoardView.Tool.SELECT);
            board.setSelectionMode(mode);
        });
        setIconSelected(button, mode == board.selectionMode());
        panel.addView(button);
    }

    private void showSelectionActions() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        PopupWindow popup = newBoardPopup(panel);
        LinearLayout clipboard = row(4);
        addMenuAction(clipboard, popup, R.drawable.ic_copy_shape, R.string.copy_selection, () -> {
            board.copySelection();
            Toast.makeText(this, R.string.selection_copied, Toast.LENGTH_SHORT).show();
        });
        addMenuAction(clipboard, popup, R.drawable.ic_duplicate, R.string.duplicate_selection, board::duplicateSelection);
        addMenuAction(clipboard, popup, R.drawable.ic_delete, R.string.delete_selection, board::deleteSelection);
        panel.addView(clipboard);
        LinearLayout editing = row(4);
        if (board.canGroupSelection()) {
            addMenuAction(editing, popup, R.drawable.ic_group, R.string.group_selection, board::groupSelection);
        }
        if (board.canUngroupSelection()) {
            addMenuAction(editing, popup, R.drawable.ic_ungroup, R.string.ungroup_selection, board::ungroupSelection);
        }
        if (board.canArrangeSelection()) {
            addMenuAction(editing, popup, R.drawable.ic_arrange, R.string.arrange_selection, this::showArrange);
        }
        if (board.canLockSelection()) {
            addMenuAction(editing, popup, R.drawable.ic_lock, R.string.lock_selection,
                    () -> board.setSelectionLocked(true));
        }
        if (board.canUnlockSelection()) {
            addMenuAction(editing, popup, R.drawable.ic_unlock, R.string.unlock_selection,
                    () -> board.setSelectionLocked(false));
        }
        panel.addView(editing);
        popup.showAsDropDown(selectionActions, 0, 0, Gravity.END);
    }

    private void addMenuAction(LinearLayout row, PopupWindow popup, int drawable, int title, Runnable action) {
        row.addView(icon(drawable, title, () -> {
            popup.dismiss();
            action.run();
        }));
    }

    private void showArrange() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(12), dp(6), dp(12), dp(8));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(R.string.arrange_selection)
                .setView(panel).setNegativeButton(R.string.cancel, null).create();
        SelectionLayout layout = board.selectionLayout();
        addArrangeRow(panel, dialog, layout,
                new SelectionLayout.Action[]{SelectionLayout.Action.LEFT, SelectionLayout.Action.CENTER_X,
                        SelectionLayout.Action.RIGHT, SelectionLayout.Action.DISTRIBUTE_X},
                new int[]{R.drawable.ic_align_left, R.drawable.ic_align_center_x, R.drawable.ic_align_right,
                        R.drawable.ic_distribute_x},
                new int[]{R.string.align_left, R.string.align_center_x, R.string.align_right, R.string.distribute_x});
        addArrangeRow(panel, dialog, layout,
                new SelectionLayout.Action[]{SelectionLayout.Action.TOP, SelectionLayout.Action.CENTER_Y,
                        SelectionLayout.Action.BOTTOM, SelectionLayout.Action.DISTRIBUTE_Y},
                new int[]{R.drawable.ic_align_top, R.drawable.ic_align_center_y, R.drawable.ic_align_bottom,
                        R.drawable.ic_distribute_y},
                new int[]{R.string.align_top, R.string.align_center_y, R.string.align_bottom, R.string.distribute_y});
        dialog.show();
    }

    private void addArrangeRow(LinearLayout panel, AlertDialog dialog, SelectionLayout layout,
                               SelectionLayout.Action[] actions, int[] icons, int[] titles) {
        LinearLayout row = row(0);
        for (int i = 0; i < actions.length; i++) {
            SelectionLayout.Action action = actions[i];
            ImageButton button = icon(icons[i], titles[i], () -> {
                dialog.dismiss();
                board.arrangeSelection(action);
            });
            enable(button, layout.canApply(action));
            row.addView(button);
        }
        panel.addView(row);
    }

    private static void enable(ImageButton button, boolean enabled) {
        button.setEnabled(enabled);
        button.setColorFilter(enabled ? DARK : 0xffa0a0a0);
    }

    private void boardChanged() {
        queueSave();
        updateInteraction();
    }

    private void queueSave() {
        BoardStore.State state = board.snapshot();
        int generation = ++saveGeneration;
        STORAGE.execute(() -> {
            boolean saved = store.write(state);
            runOnUiThread(() -> {
                if (!isDestroyed() && generation == saveGeneration && saveFailed != !saved) {
                    saveFailed = !saved;
                    updateControls();
                    if (!saved) {
                        Toast.makeText(this, R.string.save_error, Toast.LENGTH_LONG).show();
                    }
                }
            });
        });
    }

    private void updateInteraction() {
        syncPen();
        updateControls();
    }

    private void syncPen() {
        if (booxPen == null) {
            return;
        }
        if (resumed && documentScreen == null && hasWindowFocus() && nativeAvailable && board.wantsNativePen()) {
            booxPen.sync();
        } else if (booxPen.isActive()) {
            booxPen.stop();
        }
    }

    @Override
    public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (board != null && !focused) {
            board.cancelGesture();
        }
        syncPen();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        syncPen();
    }

    @Override
    protected void onPause() {
        resumed = false;
        if (booxPen != null) {
            booxPen.stop();
        }
        if (board != null) {
            board.cancelGesture();
            if (saveFailed) {
                queueSave();
            }
        }
        super.onPause();
    }

    private SharedPreferences preferences() {
        return getSharedPreferences(PREFERENCES, MODE_PRIVATE);
    }

    private void chooseLanguage() {
        boolean german = "de".equals(preferences().getString(LANGUAGE, "en"));
        new AlertDialog.Builder(this)
                .setTitle(R.string.language)
                .setSingleChoiceItems(new String[]{"English", "Deutsch"}, german ? 1 : 0, (dialog, index) -> {
                    dialog.dismiss();
                    if ((index == 1) != german) {
                        preferences().edit().putString(LANGUAGE, index == 1 ? "de" : "en").apply();
                        recreate();
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void chooseWidth() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(22), dp(8), dp(22), 0);
        TextView value = label(getString(R.string.width_value, penWidth), 16);
        panel.addView(value);
        SeekBar thickness = new SeekBar(this);
        thickness.setContentDescription(getString(R.string.width));
        thickness.setMin(1);
        thickness.setMax(12);
        thickness.setProgress(penWidth);
        thickness.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar slider, int current, boolean fromUser) {
                value.setText(getString(R.string.width_value, current));
            }

            @Override
            public void onStartTrackingTouch(SeekBar slider) {}

            @Override
            public void onStopTrackingTouch(SeekBar slider) {}
        });
        panel.addView(thickness);
        new AlertDialog.Builder(this)
                .setTitle(R.string.width)
                .setView(panel)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, (dialog, which) -> {
                    penWidth = thickness.getProgress();
                    board.setPenWidth(penWidth);
                    preferences().edit().putInt(PEN_WIDTH, penWidth).apply();
                    updateInteraction();
                })
                .show();
    }

    private void showConnectionStyle(BoardItem item) {
        Connector original = item.connector;
        Connector.Route[] routes = Connector.Route.values();
        int[] routeLabels = {R.string.route_straight, R.string.route_elbow, R.string.route_curved};
        int[] routeIcons = {R.drawable.ic_line, R.drawable.ic_elbow, R.drawable.ic_curve};
        Connector.Route[] route = {original.route};
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20), dp(6), dp(20), 0);
        LinearLayout row = row(0);
        ImageButton[] styles = new ImageButton[routes.length];
        for (int i = 0; i < routes.length; i++) {
            Connector.Route choice = routes[i];
            styles[i] = icon(routeIcons[i], routeLabels[i], () -> {
                route[0] = choice;
                for (int j = 0; j < routes.length; j++) setIconSelected(styles[j], route[0] == routes[j]);
            });
            setIconSelected(styles[i], route[0] == choice);
            row.addView(styles[i]);
        }
        panel.addView(row);
        Spinner start = headSelector(panel, R.string.start_head, original.fromHead);
        Spinner end = headSelector(panel, R.string.end_head, original.toHead);
        CheckBox dashed = new CheckBox(this);
        dashed.setText(R.string.dashed);
        dashed.setChecked(original.dashed);
        panel.addView(dashed);
        CheckBox jumps = new CheckBox(this);
        jumps.setText(R.string.line_jumps);
        jumps.setChecked(original.jumps);
        panel.addView(jumps);
        SeekBar thickness = new SeekBar(this);
        thickness.setMin(1);
        thickness.setMax(12);
        thickness.setProgress(Math.round(item.width));
        thickness.setContentDescription(getString(R.string.width));
        panel.addView(label(getString(R.string.width), 14));
        panel.addView(thickness);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(panel);
        AlertDialog.Builder dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.connection_style)
                .setView(scroll)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, (alert, which) -> {
                    Connector style = original.withStyle(route[0],
                            Connector.Head.values()[start.getSelectedItemPosition()],
                            Connector.Head.values()[end.getSelectedItemPosition()], dashed.isChecked())
                            .withJumps(jumps.isChecked());
                    board.updateConnection(item, style, thickness.getProgress());
                });
        if (original.hasBend) {
            dialog.setNeutralButton(R.string.reset_path, (alert, which) ->
                    board.updateConnection(item, original.withBend(null), item.width));
        }
        dialog.show();
    }

    private Spinner headSelector(LinearLayout panel, int title, Connector.Head selected) {
        LinearLayout row = row(0);
        row.addView(label(getString(title), 14), new LinearLayout.LayoutParams(0, dp(44), 1));
        Spinner spinner = new Spinner(this);
        spinner.setContentDescription(getString(title));
        String[] entries = {getString(R.string.no_head), getString(R.string.open_head), getString(R.string.filled_head)};
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, entries);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(selected.ordinal());
        row.addView(spinner);
        panel.addView(row);
        return spinner;
    }

    private void chooseInsertStep(BoardItem item) {
        chooseFlowShape(R.string.insert_step, null, kind -> board.insertStep(item, kind));
    }

    private void chooseFlowShape(int title, BoardItem.Kind selected, Consumer<BoardItem.Kind> action) {
        BoardItem.Kind[] kinds = {BoardItem.Kind.RECTANGLE, BoardItem.Kind.DIAMOND, BoardItem.Kind.ELLIPSE};
        int[] labels = {R.string.rectangle, R.string.diamond, R.string.ellipse};
        int[] icons = {R.drawable.ic_rectangle, R.drawable.ic_diamond, R.drawable.ic_ellipse};
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(8), dp(16), dp(16));
        AlertDialog dialog = new AlertDialog.Builder(this).setView(content).create();

        LinearLayout header = row(0);
        TextView heading = label(getString(title), 19);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading.setAccessibilityHeading(true);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1f));
        header.addView(icon(R.drawable.ic_close, R.string.cancel, dialog::dismiss));
        content.addView(header);

        LinearLayout choices = row(0);
        choices.setPadding(0, dp(8), 0, 0);
        for (int i = 0; i < kinds.length; i++) {
            BoardItem.Kind choice = kinds[i];
            ImageButton button = icon(icons[i], labels[i], () -> {
                dialog.dismiss();
                action.accept(choice);
            });
            setIconSelected(button, choice == selected);
            button.setBackground(background(choice == selected, true));
            button.setScaleType(ImageView.ScaleType.FIT_CENTER);
            button.setPadding(dp(16), dp(16), dp(16), dp(16));
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, dp(68), 1f);
            if (i > 0) size.setMarginStart(dp(8));
            choices.addView(button, size);
        }
        content.addView(choices, new LinearLayout.LayoutParams(-1, -2));
        dialog.show();
    }

    private void showShapeActions(BoardItem item, PointF position) {
        if (item == null && board.clipboard() == null) {
            Toast.makeText(this, R.string.copy_selection_first, Toast.LENGTH_SHORT).show();
            return;
        }
        LinearLayout menu = row(4);
        menu.setPadding(dp(4), dp(4), dp(4), dp(4));
        PopupWindow popup = newBoardPopup(menu);
        if (item == null) {
            menu.addView(icon(R.drawable.ic_paste_shape, R.string.paste_selection, () -> {
                popup.dismiss();
                board.pasteShape(position);
            }));
        } else {
            menu.addView(icon(R.drawable.ic_copy_shape, R.string.copy_shape, () -> {
                popup.dismiss();
                board.copyShape(item);
                Toast.makeText(this, R.string.shape_copied, Toast.LENGTH_SHORT).show();
            }));
            menu.addView(icon(R.drawable.ic_change_shape, R.string.change_shape, () -> {
                popup.dismiss();
                chooseFlowShape(R.string.change_shape, item.kind, kind -> board.changeShape(item, kind));
            }));
        }
        showBoardPopup(popup, menu, position, false);
    }

    private void editShapeAt(BoardItem item) {
        LinearLayout editor = row(4);
        EditText input = new EditText(this);
        input.setSingleLine();
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setHint(R.string.label_hint);
        input.setContentDescription(getString(R.string.edit_label));
        input.setGravity(Gravity.CENTER);
        input.setTextSize(16);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});
        input.setText(item.text);
        input.setSelection(input.length());

        PointF center = item.center();
        float onScreenWidth = Math.abs(board.viewportPoint(new PointF(item.x + item.endX, item.y)).x
                - board.viewportPoint(new PointF(item.x, item.y)).x);
        int available = Math.min(dp(330), Math.max(dp(96), frame.getWidth() - dp(66)));
        int textWidth = Math.min(available, Math.max(dp(96), Math.round(onScreenWidth) - dp(48)));
        editor.addView(input, new LinearLayout.LayoutParams(textWidth, dp(48)));
        PopupWindow popup = newBoardPopup(editor);
        popup.setInputMethodMode(PopupWindow.INPUT_METHOD_NEEDED);
        popup.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        popup.setOnDismissListener(() -> board.editLabel(item, input.getText().toString().trim()));
        editor.addView(icon(R.drawable.ic_apply, R.string.save, popup::dismiss));
        input.setOnEditorActionListener((field, action, event) -> {
            boolean enter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_UP;
            if (action != EditorInfo.IME_ACTION_DONE && !enter) return false;
            popup.dismiss();
            return true;
        });
        showBoardPopup(popup, editor, center, true);
        input.requestFocus();
        input.post(() -> {
            if (popup.isShowing()) {
                getSystemService(InputMethodManager.class).showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
            }
        });
    }

    private PopupWindow newBoardPopup(View content) {
        GradientDrawable border = new GradientDrawable();
        border.setColor(Color.WHITE);
        border.setStroke(dp(1), DARK);
        border.setCornerRadius(dp(6));
        PopupWindow popup = new PopupWindow(content, -2, -2, true);
        popup.setBackgroundDrawable(border);
        popup.setOutsideTouchable(true);
        return popup;
    }

    private void showBoardPopup(PopupWindow popup, View content, PointF position, boolean centered) {
        PointF onBoard = board.viewportPoint(position);
        content.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int[] boardLocation = new int[2];
        int[] frameLocation = new int[2];
        board.getLocationInWindow(boardLocation);
        frame.getLocationInWindow(frameLocation);
        int left = boardLocation[0] + Math.round(onBoard.x) - content.getMeasuredWidth() / 2;
        int touchY = boardLocation[1] + Math.round(onBoard.y);
        int top = centered ? touchY - content.getMeasuredHeight() / 2 : touchY - content.getMeasuredHeight() - dp(8);
        if (!centered && top < frameLocation[1]) top = touchY + dp(8);
        left = Math.max(frameLocation[0], Math.min(left, frameLocation[0] + frame.getWidth() - content.getMeasuredWidth()));
        top = Math.max(frameLocation[1], Math.min(top, frameLocation[1] + frame.getHeight() - content.getMeasuredHeight()));
        popup.showAtLocation(frame, Gravity.TOP | Gravity.LEFT, left, top);
    }

    private void chooseConnectionLabel(BoardItem item) {
        List<Connector.Label> labels = item.connector.labels;
        if (labels.isEmpty()) {
            showConnectionLabel(item, 0);
            return;
        }
        String[] options = new String[labels.size() + 1];
        for (int i = 0; i < labels.size(); i++) options[i] = labels.get(i).text;
        options[labels.size()] = getString(R.string.add_label);
        new AlertDialog.Builder(this)
                .setTitle(R.string.connection_labels)
                .setItems(options, (dialog, index) -> showConnectionLabel(item, index))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showConnectionLabel(BoardItem item, int index) {
        boolean existing = index < item.connector.labels.size();
        EditText input = new EditText(this);
        input.setHint(R.string.label_hint);
        input.setSingleLine();
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});
        if (existing) {
            input.setText(item.connector.labels.get(index).text);
            input.setSelection(input.length());
        }
        LinearLayout panel = row(18);
        panel.addView(input, new LinearLayout.LayoutParams(-1, -2));
        AlertDialog.Builder dialog = new AlertDialog.Builder(this)
                .setTitle(existing ? R.string.edit_label : R.string.add_label)
                .setView(panel)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, (alert, which) -> {
                    String text = input.getText().toString().trim();
                    if (text.isEmpty()) return;
                    float at = existing ? item.connector.labels.get(index).position : unoccupiedLabelPosition(item);
                    board.updateConnection(item, item.connector.withLabel(index, text, at), item.width);
                });
        if (existing) {
            dialog.setNeutralButton(R.string.delete_label, (alert, which) ->
                    board.updateConnection(item, item.connector.withLabel(index, "", 0), item.width));
        }
        AlertDialog editor = dialog.create();
        input.requestFocus();
        editor.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        editor.show();
    }

    private static float unoccupiedLabelPosition(BoardItem item) {
        if (item.connector.labels.isEmpty()) return 0.5f;
        float best = 0.5f;
        float greatest = -1;
        for (float position : new float[]{0.25f, 0.75f, 0.5f, 0.1f, 0.9f, 0.35f, 0.65f}) {
            float distance = 1;
            for (Connector.Label label : item.connector.labels) {
                distance = Math.min(distance, Math.abs(position - label.position));
            }
            if (distance > greatest) {
                greatest = distance;
                best = position;
            }
        }
        return best;
    }

    private void showNote(BoardItem existing) {
        EditText input = new EditText(this);
        boolean label = existing != null && existing.kind != BoardItem.Kind.NOTE;
        input.setHint(label ? R.string.label_hint : R.string.note_hint);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | (label ? 0 : InputType.TYPE_TEXT_FLAG_MULTI_LINE));
        input.setMinLines(label ? 1 : 3);
        input.setMaxLines(label ? 1 : 6);
        input.setGravity(Gravity.TOP);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(label ? 80 : 500)});
        if (existing != null) {
            input.setText(existing.text);
            input.setSelection(input.length());
        }
        FrameLayout panel = new FrameLayout(this);
        panel.setPadding(dp(22), 0, dp(22), 0);
        panel.addView(input, new FrameLayout.LayoutParams(-1, -2));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(existing == null ? R.string.add_note : label ? R.string.edit_label : R.string.edit_note)
                .setView(panel)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, (alert, which) -> {
                    String text = input.getText().toString().trim();
                    if (existing != null && (label || !text.isEmpty())) {
                        board.editLabel(existing, text);
                    } else if (existing == null && !text.isEmpty()) {
                        chooseTool(BoardView.Tool.SELECT);
                        board.addNote(text);
                    }
                }).create();
        input.requestFocus();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.show();
    }

    private void pickMarkdown() {
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        picker.setType("*/*");
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        picker.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(picker, IMPORT_MARKDOWN);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == IMPORT_MARKDOWN && result == RESULT_OK && data != null) {
            importMarkdown(uris(data.getClipData(), data.getData()), null, null);
        }
    }

    private boolean receiveDrop(DragEvent event) {
        if (event.getAction() == DragEvent.ACTION_DRAG_STARTED) {
            return event.getClipDescription() != null
                    && (event.getClipDescription().hasMimeType("text/*")
                    || event.getClipDescription().hasMimeType("application/*"));
        }
        if (event.getAction() == DragEvent.ACTION_DROP) {
            List<Uri> files = uris(event.getClipData(), null);
            if (files.isEmpty()) return false;
            PointF position = board.documentDropPosition(event.getX(), event.getY());
            importMarkdown(files, requestDragAndDropPermissions(event), position);
        }
        return true;
    }

    private static List<Uri> uris(ClipData clip, Uri single) {
        List<Uri> result = new ArrayList<>();
        if (single != null) result.add(single);
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri uri = clip.getItemAt(i).getUri();
                if (uri != null && !result.contains(uri)) result.add(uri);
            }
        }
        return result;
    }

    private void importMarkdown(List<Uri> files, DragAndDropPermissions permissions, PointF position) {
        STORAGE.execute(() -> {
            try {
                for (Uri uri : files) {
                    try {
                        if (!"content".equals(uri.getScheme())) throw new IOException("Invalid source");
                        String name = fileName(uri);
                        String lower = name.toLowerCase(Locale.ROOT);
                        if (!lower.endsWith(".md") && !lower.endsWith(".markdown") && !lower.endsWith(".mdown")) {
                            throw new IOException("Not Markdown");
                        }
                        String content = readMarkdown(uri);
                        runOnUiThread(() -> {
                            if (isDestroyed() || board == null) return;
                            chooseTool(BoardView.Tool.SELECT);
                            board.addDocument(name, content, position);
                        });
                    } catch (IOException | SecurityException failure) {
                        runOnUiThread(() -> {
                            if (!isDestroyed()) Toast.makeText(this, R.string.import_failed, Toast.LENGTH_LONG).show();
                        });
                    }
                }
            } finally {
                if (permissions != null) permissions.release();
            }
        });
    }

    private String fileName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME},
                null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && cursor.getString(0) != null) {
                return cursor.getString(0);
            }
        }
        String part = uri.getLastPathSegment();
        return part == null ? "" : part;
    }

    private String readMarkdown(Uri uri) throws IOException {
        try (InputStream input = getContentResolver().openInputStream(uri);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            if (input == null) throw new IOException("Empty input");
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (output.size() + count > MAX_MARKDOWN_BYTES) throw new IOException("File too large");
                output.write(buffer, 0, count);
            }
            String text = new String(output.toByteArray(), StandardCharsets.UTF_8);
            return text.startsWith("\ufeff") ? text.substring(1) : text;
        }
    }

    private void openDocument(BoardItem item) {
        if (documentScreen != null) return;
        openedDocument = item;
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(Color.WHITE);
        LinearLayout header = row(4);
        header.addView(icon(R.drawable.ic_back, R.string.back_to_board, this::closeDocument));
        TextView title = label(item.title, 16);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(54), 1));
        String modeKey = "document_mode_" + item.id;
        String[] modes = {"source", "split", "preview"};
        int[] icons = {R.drawable.ic_source, R.drawable.ic_split, R.drawable.ic_preview};
        int[] labels = {R.string.source_only, R.string.source_and_preview, R.string.preview_only};
        String initial = preferences().getString(modeKey, "preview");
        ImageButton[] buttons = new ImageButton[modes.length];
        for (int i = 0; i < modes.length; i++) {
            String mode = modes[i];
            buttons[i] = icon(icons[i], labels[i], () -> {
                preferences().edit().putString(modeKey, mode).apply();
                reader.mode(mode);
                for (int j = 0; j < modes.length; j++) setIconSelected(buttons[j], mode.equals(modes[j]));
            });
            setIconSelected(buttons[i], mode.equals(initial));
            header.addView(buttons[i]);
        }
        screen.addView(header);
        screen.addView(separator());
        reader = new MarkdownWebView(this, false);
        reader.mode(initial);
        reader.show(item.text);
        screen.addView(reader, new LinearLayout.LayoutParams(-1, 0, 1));
        documentScreen = screen;
        syncPen();
        // Keep the board viewport and undo history in place under the document.
        frame.addView(screen, new FrameLayout.LayoutParams(-1, -1));
    }

    private void closeDocument() {
        if (documentScreen == null) return;
        frame.removeView(documentScreen);
        ((LinearLayout) documentScreen).removeView(reader);
        reader.dispose();
        documentScreen = null;
        reader = null;
        openedDocument = null;
        syncPen();
    }

    @Override
    public void onBackPressed() {
        if (documentScreen != null) closeDocument();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        closeDocument();
        if (thumbnails != null) thumbnails.close();
        super.onDestroy();
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
