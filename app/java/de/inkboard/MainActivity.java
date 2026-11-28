package de.inkboard;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.os.LocaleList;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.util.EnumMap;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.json.JSONException;

public final class MainActivity extends Activity {
    private static final String PREFERENCES = "inkboard";
    private static final String LANGUAGE = "language";
    private static final String PEN_WIDTH = "pen_width";
    private static final int DARK = 0xff202020;
    private static final int BORDER = 0xffb0b0b0;
    private static final ExecutorService STORAGE = Executors.newSingleThreadExecutor();

    private final EnumMap<BoardView.Tool, TextView> tools = new EnumMap<>(BoardView.Tool.class);
    private final boolean booxDevice = BooxPen.isBoox();
    private FrameLayout frame;
    private BoardView board;
    private BoardStore store;
    private BooxPen booxPen;
    private TextView undo, redo, zoom, width, noteAction, status;
    private BoardView.Tool tool = BoardView.Tool.PEN;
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
        }
        store = new BoardStore(getFilesDir());
        frame = new FrameLayout(this);
        frame.setBackgroundColor(Color.WHITE);
        setContentView(frame);
        openBoard();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        out.putString("tool", tool.name());
        super.onSaveInstanceState(out);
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
        TextView language = action(getString(R.string.language_short), R.string.language, this::chooseLanguage);
        frame.addView(panel, new FrameLayout.LayoutParams(-1, -1));
        frame.addView(language, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END));
    }

    private void createBoard(BoardStore.State state) {
        board = new BoardView(this, state, booxDevice, this::boardChanged, this::updateInteraction);
        board.setTool(tool);
        board.setPenWidth(penWidth);
        if (booxDevice) {
            booxPen = new BooxPen(board, () -> {
                nativeAvailable = false;
                booxPen.stop();
                updateControls();
            });
            board.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> syncPen());
        }

        LinearLayout root = new LinearLayout(this);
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
    }

    private View header() {
        LinearLayout bar = row(14);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView app = label(getString(R.string.app_name), 20);
        app.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        titles.addView(app);
        titles.addView(label(getString(R.string.board_title), 12));
        bar.addView(titles, new LinearLayout.LayoutParams(0, dp(58), 1));
        titles.setGravity(Gravity.CENTER_VERTICAL);
        undo = action("↶", R.string.undo, board::undo);
        redo = action("↷", R.string.redo, board::redo);
        undo.setTextSize(22);
        redo.setTextSize(22);
        bar.addView(undo);
        bar.addView(redo);
        bar.addView(action(getString(R.string.language_short), R.string.language, this::chooseLanguage));
        return bar;
    }

    private View toolbar() {
        HorizontalScrollView scroller = new HorizontalScrollView(this);
        scroller.setFillViewport(true);
        LinearLayout bar = row(8);
        bar.setPadding(dp(8), dp(5), dp(8), dp(5));
        addTool(bar, BoardView.Tool.SELECT, R.string.select);
        addTool(bar, BoardView.Tool.HAND, R.string.hand);
        addTool(bar, BoardView.Tool.PEN, R.string.pen);
        addTool(bar, BoardView.Tool.RECTANGLE, R.string.rectangle);
        addTool(bar, BoardView.Tool.ELLIPSE, R.string.ellipse);
        addTool(bar, BoardView.Tool.LINE, R.string.line);
        addTool(bar, BoardView.Tool.ERASER, R.string.eraser);
        bar.addView(action(getString(R.string.note), R.string.add_note, () -> showNote(null)));
        scroller.addView(bar);
        return scroller;
    }

    private void addTool(LinearLayout bar, BoardView.Tool type, int title) {
        TextView button = action(getString(title), title, () -> chooseTool(type));
        bar.addView(button);
        tools.put(type, button);
    }

    private View footer() {
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.VERTICAL);

        LinearLayout bar = row(8);
        bar.addView(action("−", R.string.zoom_out, () -> board.zoomBy(1 / 1.25f)));
        zoom = action("", R.string.fit, board::fit);
        zoom.setMinWidth(dp(58));
        bar.addView(zoom);
        bar.addView(action("+", R.string.zoom_in, () -> board.zoomBy(1.25f)));
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        width = action("", R.string.width, this::chooseWidth);
        width.setBackground(background(false, true));
        bar.addView(width);
        footer.addView(bar);

        LinearLayout lower = row(14);
        status = label("", 12);
        lower.addView(status, new LinearLayout.LayoutParams(0, dp(48), 1));
        noteAction = action(getString(R.string.edit_note), R.string.edit_note, () -> {
            BoardItem note = board.selectedNote();
            if (note != null) {
                showNote(note);
            }
        });
        lower.addView(noteAction);
        footer.addView(lower);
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

    private TextView action(String text, int description, Runnable callback) {
        TextView button = label(text, 14);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setGravity(Gravity.CENTER);
        button.setMinWidth(dp(46));
        button.setMinHeight(dp(48));
        button.setPadding(dp(10), 0, dp(10), 0);
        button.setContentDescription(getString(description));
        button.setTooltipText(getString(description));
        button.setBackground(background(false, false));
        button.setOnClickListener(view -> callback.run());
        button.setFocusable(true);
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
            TextView button = tools.get(choice);
            boolean active = choice == next;
            button.setSelected(active);
            button.setTextColor(active ? Color.WHITE : DARK);
            button.setBackground(background(active, false));
        }
        updateInteraction();
    }

    private void updateControls() {
        if (undo == null) {
            return;
        }
        enable(undo, board.canUndo());
        enable(redo, board.canRedo());
        String percent = getString(R.string.zoom_percent, board.zoomPercent());
        zoom.setText(percent);
        zoom.setContentDescription(getString(R.string.fit) + ", " + percent);
        width.setText(getString(R.string.width_chip, penWidth));
        width.setContentDescription(getString(R.string.width) + ", " + penWidth);
        noteAction.setVisibility(board.selectedNote() != null ? View.VISIBLE : View.GONE);
        if (saveFailed) {
            status.setText(R.string.save_error);
        } else if (tool == BoardView.Tool.SELECT) {
            status.setText(R.string.select_help);
        } else if (booxDevice) {
            status.setText(tool == BoardView.Tool.PEN
                    ? (nativeAvailable ? R.string.native_on : R.string.native_off) : R.string.finger_pan);
        } else {
            status.setText(R.string.touch_help);
        }
    }

    private static void enable(TextView button, boolean enabled) {
        button.setEnabled(enabled);
        button.setTextColor(enabled ? DARK : 0xffa0a0a0);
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
        if (resumed && hasWindowFocus() && nativeAvailable && board.wantsNativePen()) {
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

    private void showNote(BoardItem existing) {
        EditText input = new EditText(this);
        input.setHint(R.string.note_hint);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setMinLines(3);
        input.setMaxLines(6);
        input.setGravity(Gravity.TOP);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(500)});
        if (existing != null) {
            input.setText(existing.text);
            input.setSelection(input.length());
        }
        FrameLayout panel = new FrameLayout(this);
        panel.setPadding(dp(22), 0, dp(22), 0);
        panel.addView(input, new FrameLayout.LayoutParams(-1, -2));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(existing == null ? R.string.add_note : R.string.edit_note)
                .setView(panel)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, (alert, which) -> {
                    String text = input.getText().toString().trim();
                    if (!text.isEmpty()) {
                        if (existing == null) {
                            chooseTool(BoardView.Tool.SELECT);
                            board.addNote(text);
                        } else {
                            board.editNote(existing, text);
                        }
                    }
                }).create();
        input.requestFocus();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.show();
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
