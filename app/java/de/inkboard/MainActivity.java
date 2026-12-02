package de.inkboard;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PointF;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.os.LocaleList;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.DragAndDropPermissions;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private static final String PREFERENCES = "inkboard";
    private static final String LANGUAGE = "language";
    private static final String PEN_WIDTH = "pen_width";
    private static final String PEN_COLOR = "pen_color";
    private static final int[] PEN_COLORS = {Color.BLACK, 0xff595959, 0xff234893, 0xff176f61, 0xffad3428, 0xff956500};
    private static final int[] PEN_COLOR_NAMES = {R.string.color_black, R.string.color_gray, R.string.color_blue,
            R.string.color_teal, R.string.color_red, R.string.color_ochre};
    private static final int[] FILL_COLORS = {Color.TRANSPARENT, Color.WHITE, 0xffe1e1e1, 0xffc7dcfa,
            0xffbfe4d5, 0xfff8cbc6, 0xfff9e1a2, 0xffe4d3f5};
    private static final int[] FILL_COLOR_NAMES = {R.string.no_fill, R.string.color_white, R.string.color_gray,
            R.string.color_blue, R.string.color_teal, R.string.color_red, R.string.color_ochre, R.string.color_purple};
    private static final String SNAPPING = "snapping";
    private static final String MINIMAP = "minimap";
    private static final String GRID_MODE = "grid_mode";
    private static final String GRID_SNAP = "grid_snap";
    private static final String SHOW_DIMENSIONS = "show_dimensions";
    private static final String LAST_PROJECT = "last_project";
    private static final int IMPORT_DOCUMENTS = 1;
    private static final int EXPORT_DOCUMENT = 2;
    private static final int EXPORT_BOARD = 3;
    private static final int MAX_MARKDOWN_BYTES = 1024 * 1024;
    private static final long EDITOR_PREVIEW_DELAY_MS = 450;
    private static final int DARK = 0xff202020;
    private static final int BORDER = 0xffb0b0b0;
    private static final ExecutorService STORAGE = Executors.newSingleThreadExecutor();
    private static final ExecutorService HANDWRITING = Executors.newSingleThreadExecutor();
    private static final ExecutorService MEDIA = Executors.newSingleThreadExecutor();
    private static final ExecutorService DIAGRAMS = Executors.newSingleThreadExecutor();

    private final EnumMap<BoardView.Tool, ImageButton> tools = new EnumMap<>(BoardView.Tool.class);
    private final boolean booxDevice = BooxPen.isBoox();
    private FrameLayout frame;
    private BoardView board;
    private AlertDialog sketchDialog;
    private DiagramConversion diagramConversion;
    private ProjectStore projects;
    private ProjectStore.Project project;
    private BoardStore store;
    private String openingProject;
    private String folderId = "";
    private List<ProjectStore.Project> projectEntries;
    private List<Uri> pendingMarkdown;
    private int importsInProgress;
    private BooxPen booxPen;
    private ImageButton undo, redo, editAction, openAction, minimap, connectionAction, insertAction, multiMode,
            selectionActions, snapToggle;
    private TextView zoom, width, status;
    private BoardView.Tool tool = BoardView.Tool.PEN;
    private BoardItem.Kind diagramShape = BoardItem.Kind.ROUNDED_RECTANGLE;
    private MarkdownThumbnails thumbnails;
    private BoardAttachments attachments;
    private BoardTemplates templates;
    private final Set<String> requestedPreviews = new HashSet<>();
    private MarkdownWebView reader;
    private View documentScreen;
    private View diagramSelectionHeader;
    private BoardItem openedDocument;
    private DocumentDraft draft;
    private EditText documentName;
    private SourceEditText documentSource;
    private String pendingExport;
    private BoardExport.Format boardExportFormat;
    private String boardExportFrame;
    private Uri pendingBoardExportDestination;
    private TextView dimensions;
    private View presentationPreview;
    private boolean showDimensions;
    private int previousEditorSoftInputMode;
    private final Runnable refreshEditorPreview = this::renderEditorPreview;

    private enum DocumentMode {
        SOURCE("source", R.drawable.ic_source, R.string.source_only),
        SPLIT("split", R.drawable.ic_split, R.string.source_and_preview),
        PREVIEW("preview", R.drawable.ic_preview, R.string.preview_only);

        final String key;
        final int icon, label;

        DocumentMode(String key, int icon, int label) {
            this.key = key;
            this.icon = icon;
            this.label = label;
        }

        static DocumentMode fromKey(String key) {
            for (DocumentMode mode : values()) {
                if (mode.key.equals(key)) return mode;
            }
            return PREVIEW;
        }
    }

    private static final class DocumentDraft {
        final String id, extension, initialName, initialSource;
        final PointF position;
        final Set<String> replacementTargets;
        String name, source;
        DocumentMode mode = DocumentMode.SPLIT;

        DocumentDraft(String id, String title, String source, PointF position, Set<String> replacementTargets) {
            int extensionStart = title.lastIndexOf('.');
            this.id = id;
            this.extension = title.substring(extensionStart);
            this.name = initialName = title.substring(0, extensionStart);
            this.source = initialSource = source;
            this.position = position;
            this.replacementTargets = replacementTargets;
        }
    }

    private static final class RetainedBoard {
        final BoardClipboard clipboard;
        final DocumentDraft draft;
        final String export;

        RetainedBoard(BoardClipboard clipboard, DocumentDraft draft, String export) {
            this.clipboard = clipboard;
            this.draft = draft;
            this.export = export;
        }
    }
    private String restoreDocument, legacyShapeClipboard;
    private BoardClipboard restoreClipboard;
    private boolean resumed;
    private boolean nativeAvailable = true;
    private boolean saveFailed;
    private boolean dirtyBoard;
    private View savingOverlay;
    private int projectRequest;
    private int penWidth, penColorChoice;
    private volatile int saveGeneration;
    private long autosaveSince;
    private final Runnable autosave = () -> {
        if (board != null && dirtyBoard) queueSave(false, null);
    };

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
        penColorChoice = Math.max(0, Math.min(PEN_COLORS.length - 1, preferences().getInt(PEN_COLOR, 0)));
        if (state != null) {
            tool = BoardView.Tool.valueOf(state.getString("tool", BoardView.Tool.PEN.name()));
            diagramShape = BoardItem.Kind.valueOf(state.getString("diagramShape", diagramShape.name()));
            folderId = state.getString("folder", "");
            restoreDocument = state.getString("document");
            legacyShapeClipboard = state.getString("shapeClipboard");
            pendingMarkdown = state.getParcelableArrayList("pendingMarkdown");
            String format = state.getString("boardExportFormat");
            if (format != null) boardExportFormat = BoardExport.Format.valueOf(format);
            boardExportFrame = state.getString("boardExportFrame");
            pendingBoardExportDestination = state.getParcelable("boardExportDestination");
        }
        Object retained = getLastNonConfigurationInstance();
        if (retained instanceof RetainedBoard) {
            RetainedBoard previous = (RetainedBoard) retained;
            restoreClipboard = previous.clipboard;
            draft = previous.draft;
            pendingExport = previous.export;
        }
        projects = new ProjectStore(getFilesDir());
        attachments = new BoardAttachments(getFilesDir());
        templates = new BoardTemplates(getFilesDir());
        frame = new FrameLayout(this);
        frame.setBackgroundColor(Color.WHITE);
        setContentView(frame);
        String requested = state != null && state.containsKey("project")
                ? state.getString("project") : preferences().getString(LAST_PROJECT, ProjectStore.LEGACY_ID);
        loadProjects(requested);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        out.putString("tool", tool.name());
        out.putString("diagramShape", diagramShape.name());
        out.putString("project", project != null ? project.id : openingProject);
        out.putString("folder", folderId);
        if (pendingMarkdown != null) out.putParcelableArrayList("pendingMarkdown", new ArrayList<>(pendingMarkdown));
        if (openedDocument != null) out.putString("document", openedDocument.id);
        if (boardExportFormat != null) out.putString("boardExportFormat", boardExportFormat.name());
        if (boardExportFrame != null) out.putString("boardExportFrame", boardExportFrame);
        if (pendingBoardExportDestination != null) out.putParcelable("boardExportDestination", pendingBoardExportDestination);
        super.onSaveInstanceState(out);
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        if (draft != null && documentName != null) {
            draft.name = documentName.getText().toString();
            draft.source = documentSource.getText().toString();
        }
        return new RetainedBoard(board == null ? restoreClipboard : board.clipboard(), draft, pendingExport);
    }

    private void loadProjects(String requested) {
        openingProject = requested;
        int request = ++projectRequest;
        showProjectStatus(R.string.loading_projects, null, false);
        String legacyName = getString(R.string.legacy_project);
        STORAGE.execute(() -> {
            try {
                projects.registerLegacy(legacyName);
                List<ProjectStore.Project> entries = projects.list();
                runOnUiThread(() -> {
                    if (!currentRequest(request)) return;
                    projectEntries = entries;
                    for (ProjectStore.Project entry : entries) {
                        if (!entry.folder && entry.id.equals(requested)) {
                            openBoard(entry);
                            return;
                        }
                    }
                    showProjects();
                });
            } catch (IOException | JSONException error) {
                android.util.Log.e("Inkboard", "Could not load projects", error);
                runOnUiThread(() -> {
                    if (currentRequest(request)) {
                        showProjectStatus(R.string.projects_error, () -> loadProjects(requested), false);
                    }
                });
            }
        });
    }

    private boolean currentRequest(int request) {
        return request == projectRequest && !isDestroyed() && !isFinishing();
    }

    private void showProjectStatus(int text, Runnable retry, boolean backToProjects) {
        frame.removeAllViews();
        LinearLayout panel = new LinearLayout(this);
        panel.setGravity(Gravity.CENTER);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.addView(label(getString(text), 16));
        if (retry != null) panel.addView(action(getString(R.string.retry), R.string.retry, retry));
        frame.addView(panel, new FrameLayout.LayoutParams(-1, -1));
        if (backToProjects) {
            frame.addView(icon(R.drawable.ic_back, R.string.projects, this::returnToProjectList),
                    new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP | Gravity.START));
        }
        frame.addView(icon(R.drawable.ic_language, R.string.language, this::chooseLanguage),
                new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP | Gravity.END));
    }

    private ProjectStore.Project folder(String id) {
        for (ProjectStore.Project entry : projectEntries) {
            if (entry.folder && entry.id.equals(id)) return entry;
        }
        return null;
    }

    private String folderPath(ProjectStore.Project entry) {
        List<String> names = new ArrayList<>();
        while (entry != null) {
            names.add(0, entry.name);
            entry = folder(entry.parent);
        }
        return String.join(" / ", names);
    }

    private void showProjects() {
        openingProject = null;
        restoreDocument = null;
        pendingMarkdown = null;
        ProjectStore.Project current = folder(folderId);
        if (current == null) folderId = "";
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        LinearLayout header = row(8);
        if (current != null) {
            header.addView(icon(R.drawable.ic_back, R.string.parent_folder, this::showParentFolder));
        }
        String path = current == null ? getString(R.string.projects) : folderPath(current);
        TextView title = label(path, 20);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setSingleLine();
        title.setEllipsize(TextUtils.TruncateAt.START);
        title.setTooltipText(path);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(56), 1));
        header.addView(icon(R.drawable.ic_plus, R.string.new_project, () -> editProjectName(null, false)));
        header.addView(icon(R.drawable.ic_new_folder, R.string.new_folder, () -> editProjectName(null, true)));
        header.addView(icon(R.drawable.ic_language, R.string.language, this::chooseLanguage));
        root.addView(header);
        root.addView(separator());

        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        DateFormat date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT,
                getResources().getConfiguration().getLocales().get(0));
        for (ProjectStore.Project entry : projectEntries) {
            if (!folderId.equals(entry.parent)) continue;
            LinearLayout item = row(8);
            LinearLayout details = row(8);
            details.setPadding(dp(8), dp(8), dp(8), dp(8));
            details.setMinimumHeight(dp(60));
            ImageView symbol = new ImageView(this);
            symbol.setImageResource(entry.folder ? R.drawable.ic_projects : R.drawable.ic_board);
            details.addView(symbol, new LinearLayout.LayoutParams(dp(24), dp(24)));
            LinearLayout captions = new LinearLayout(this);
            captions.setOrientation(LinearLayout.VERTICAL);
            captions.setPadding(dp(12), 0, 0, 0);
            TextView name = label(entry.name, 17);
            name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            captions.addView(name);
            if (!entry.folder) captions.addView(label(date.format(new Date(entry.modified)), 13));
            details.addView(captions, new LinearLayout.LayoutParams(0, -2, 1));
            configureAction(details, R.string.projects, () -> {
                if (entry.folder) {
                    folderId = entry.id;
                    showProjects();
                } else {
                    openBoard(entry);
                }
            });
            String open = getString(entry.folder ? R.string.open_folder_named : R.string.open_project_named, entry.name);
            details.setContentDescription(open);
            details.setTooltipText(open);
            item.addView(details, new LinearLayout.LayoutParams(0, -2, 1));
            item.addView(icon(R.drawable.ic_more, R.string.project_actions, () -> showProjectActions(entry)));
            list.addView(item);
            list.addView(separator());
        }
        if (list.getChildCount() == 0) {
            TextView empty = label(getString(current == null ? R.string.empty_projects : R.string.empty_folder), 16);
            empty.setGravity(Gravity.CENTER);
            root.addView(empty, new LinearLayout.LayoutParams(-1, 0, 1));
        } else {
            scroll.addView(list);
            root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        }
        frame.removeAllViews();
        frame.addView(root, new FrameLayout.LayoutParams(-1, -1));
    }

    private void showParentFolder() {
        ProjectStore.Project current = folder(folderId);
        folderId = current == null ? "" : current.parent;
        showProjects();
    }

    private void showProjectActions(ProjectStore.Project entry) {
        boolean canDelete = !entry.folder || projectEntries.stream().noneMatch(child -> child.parent.equals(entry.id));
        List<String> actions = new ArrayList<>();
        actions.add(getString(entry.folder ? R.string.rename_folder : R.string.rename_project));
        actions.add(getString(R.string.move_to_folder));
        if (canDelete) actions.add(getString(entry.folder ? R.string.delete_folder : R.string.delete_project));
        new AlertDialog.Builder(this).setTitle(entry.name)
                .setItems(actions.toArray(new String[0]), (dialog, which) -> {
                    if (which == 0) editProjectName(entry, entry.folder);
                    else if (which == 1) chooseProjectFolder(entry);
                    else confirmProjectDeletion(entry);
                }).show();
    }

    private void chooseProjectFolder(ProjectStore.Project entry) {
        List<String> ids = new ArrayList<>();
        List<String> names = new ArrayList<>();
        ids.add("");
        names.add(getString(R.string.projects));
        for (ProjectStore.Project candidate : projectEntries) {
            if (!candidate.folder) continue;
            ProjectStore.Project ancestor = candidate;
            while (ancestor != null && !ancestor.id.equals(entry.id)) ancestor = folder(ancestor.parent);
            if (ancestor != null) continue;
            ids.add(candidate.id);
            names.add(folderPath(candidate));
        }
        new AlertDialog.Builder(this).setTitle(R.string.move_to_folder)
                .setSingleChoiceItems(names.toArray(new String[0]), ids.indexOf(entry.parent), (dialog, which) -> {
                    dialog.dismiss();
                    String destination = ids.get(which);
                    if (!entry.parent.equals(destination)) {
                        changeProjects(() -> {
                            projects.move(entry, destination);
                            return null;
                        });
                    }
                }).setNegativeButton(R.string.cancel, null).show();
    }

    private void confirmProjectDeletion(ProjectStore.Project entry) {
        new AlertDialog.Builder(this)
                .setTitle(entry.folder ? R.string.delete_folder : R.string.delete_project)
                .setMessage(getString(entry.folder ? R.string.confirm_delete_folder : R.string.confirm_delete_project,
                        entry.name))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete, (dialog, which) -> changeProjects(() -> {
                    projects.delete(entry);
                    return null;
                })).show();
    }

    private void editProjectName(ProjectStore.Project entry, boolean folder) {
        EditText input = new EditText(this);
        input.setHint(folder ? R.string.folder_name : R.string.project_name);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setSingleLine(true);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        if (entry != null) {
            input.setText(entry.name);
            input.selectAll();
        }
        FrameLayout panel = new FrameLayout(this);
        panel.setPadding(dp(22), 0, dp(22), 0);
        panel.addView(input, new FrameLayout.LayoutParams(-1, -2));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(folder ? (entry == null ? R.string.new_folder : R.string.rename_folder)
                        : (entry == null ? R.string.new_project : R.string.rename_project))
                .setView(panel)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(entry == null ? R.string.create_project : R.string.save, null)
                .create();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        input.requestFocus();
        dialog.show();
        Runnable submit = () -> {
            String name = input.getText().toString().trim();
            if (name.isEmpty()) {
                input.setError(getString(folder ? R.string.folder_name_required : R.string.project_name_required));
                return;
            }
            dialog.dismiss();
            String parent = folderId;
            changeProjects(() -> {
                if (entry == null) {
                    ProjectStore.Project created = projects.create(name, parent, folder);
                    return folder ? null : created;
                }
                projects.rename(entry, name);
                return null;
            });
        };
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> submit.run());
        input.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            submit.run();
            return true;
        });
    }

    private interface ProjectChange {
        ProjectStore.Project run() throws IOException, JSONException;
    }

    private void changeProjects(ProjectChange change) {
        int request = ++projectRequest;
        showProjectStatus(R.string.project_saving, null, false);
        STORAGE.execute(() -> {
            try {
                ProjectStore.Project created = change.run();
                runOnUiThread(() -> {
                    if (!currentRequest(request)) return;
                    if (created == null) loadProjects(null);
                    else openBoard(created);
                });
            } catch (IOException | JSONException error) {
                android.util.Log.e("Inkboard", "Could not change projects", error);
                runOnUiThread(() -> {
                    if (!currentRequest(request)) return;
                    Toast.makeText(this, R.string.project_change_error, Toast.LENGTH_LONG).show();
                    loadProjects(null);
                });
            }
        });
    }

    private void openBoard(ProjectStore.Project entry) {
        openingProject = entry.id;
        int request = ++projectRequest;
        showProjectStatus(R.string.loading, null, true);
        BoardStore destination = projects.board(entry);
        STORAGE.execute(() -> {
            try {
                BoardStore.State state = destination.read();
                runOnUiThread(() -> {
                    if (!currentRequest(request)) return;
                    project = entry;
                    folderId = entry.parent;
                    store = destination;
                    openingProject = null;
                    preferences().edit().putString(LAST_PROJECT, entry.id).apply();
                    createBoard(state);
                    if (pendingMarkdown != null) {
                        List<Uri> files = pendingMarkdown;
                        pendingMarkdown = null;
                        importDocuments(files, null, null);
                    }
                });
            } catch (IOException | JSONException | IllegalArgumentException error) {
                android.util.Log.e("Inkboard", "Could not load the board", error);
                runOnUiThread(() -> {
                    if (currentRequest(request)) {
                        showProjectStatus(R.string.load_error, () -> openBoard(entry), true);
                    }
                });
            }
        });
    }

    private void returnToProjectList() {
        if (savingOverlay != null) return;
        if (importsInProgress != 0) {
            Toast.makeText(this, R.string.finish_import, Toast.LENGTH_SHORT).show();
            return;
        }
        if (board == null) {
            closeBoard();
            return;
        }
        board.cancelGesture();
        if (!dirtyBoard) {
            closeBoard();
            return;
        }
        TextView overlay = label(getString(R.string.project_saving), 16);
        overlay.setGravity(Gravity.CENTER);
        overlay.setBackgroundColor(0xeaffffff);
        overlay.setClickable(true);
        overlay.setFocusableInTouchMode(true);
        savingOverlay = overlay;
        frame.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
        overlay.requestFocus();
        syncPen();
        queueSave(false, saved -> {
            frame.removeView(savingOverlay);
            savingOverlay = null;
            if (saved) closeBoard();
            else syncPen();
        });
    }

    private void closeBoard() {
        frame.removeCallbacks(autosave);
        autosaveSince = 0;
        if (booxPen != null) booxPen.stop();
        booxPen = null;
        if (thumbnails != null) thumbnails.close();
        thumbnails = null;
        if (board != null) restoreClipboard = board.clipboard();
        board = null;
        project = null;
        pendingMarkdown = null;
        store = null;
        saveFailed = false;
        dirtyBoard = false;
        tools.clear();
        undo = null;
        preferences().edit().putString(LAST_PROJECT, "").apply();
        loadProjects(null);
    }

    private void createBoard(BoardStore.State state) {
        thumbnails = new MarkdownThumbnails(frame, () -> {
            if (board != null) board.invalidate();
        });
        board = new BoardView(this, state, booxDevice, this::boardChanged, this::updateInteraction,
                this::openDocument, this::boardThumbnail, this::editBoardItem, this::showShapeActions);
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
        board.setDiagramShape(diagramShape);
        board.setPenStyle(penWidth, PEN_COLORS[penColorChoice]);
        board.setMinimapVisible(preferences().getBoolean(MINIMAP, true));
        board.setSnappingEnabled(preferences().getBoolean(SNAPPING, true));
        board.setGridMode(BoardView.GridMode.valueOf(preferences().getString(GRID_MODE, "DOTS")));
        board.setGridSnapping(preferences().getBoolean(GRID_SNAP, false));
        showDimensions = preferences().getBoolean(SHOW_DIMENSIONS, false);
        if (booxDevice) {
            booxPen = new BooxPen(board, () -> {
                nativeAvailable = false;
                booxPen.stop();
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
        if (pendingBoardExportDestination != null) finishBoardExport(pendingBoardExportDestination);
        if (draft != null) {
            openDocumentEditor(draft);
        } else if (restoreDocument != null) {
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
        LinearLayout bar = row(4);
        bar.addView(icon(R.drawable.ic_projects, R.string.projects, this::returnToProjectList));
        TextView title = label(project.name, 18);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setTooltipText(project.name);
        bar.addView(title, new LinearLayout.LayoutParams(0, dp(54), 1));
        undo = icon(R.drawable.ic_undo, R.string.undo, board::undo);
        redo = icon(R.drawable.ic_redo, R.string.redo, board::redo);
        bar.addView(undo);
        bar.addView(redo);
        selectionActions = icon(R.drawable.ic_selection_actions, R.string.selection_actions, this::showSelectionActions);
        bar.addView(selectionActions);
        bar.addView(icon(R.drawable.ic_search, R.string.board_find, this::findBoardContent));
        bar.addView(icon(R.drawable.ic_more, R.string.board_tools, this::showBoardTools));
        bar.addView(icon(R.drawable.ic_save, R.string.save_project, () -> queueSave(true, null)));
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
        bar.addView(icon(R.drawable.ic_plus, R.string.board_add_content, this::chooseBoardContent));
        snapToggle = icon(R.drawable.ic_snap, R.string.snap_off, () -> {
            boolean enabled = !board.snappingEnabled();
            board.setSnappingEnabled(enabled);
            preferences().edit().putBoolean(SNAPPING, enabled).apply();
            updateSnapToggle();
        });
        updateSnapToggle();
        bar.addView(snapToggle);
        editAction = icon(R.drawable.ic_edit_note, R.string.edit_label, () -> {
            BoardItem item = board.selectedItem();
            if (item != null) editBoardItem(item);
        });
        bar.addView(editAction);
        openAction = icon(R.drawable.ic_preview, R.string.open_document, () -> {
            BoardItem item = board.selectedItem();
            if (item != null && item.kind == BoardItem.Kind.MARKDOWN) openDocument(item);
        });
        bar.addView(openAction);
        bar.addView(toolDivider());
        addTool(bar, BoardView.Tool.PEN, R.drawable.ic_pen, R.string.pen);
        addTool(bar, BoardView.Tool.HIGHLIGHTER, R.drawable.ic_highlighter, R.string.board_highlighter);
        bar.addView(icon(R.drawable.ic_mermaid, R.string.new_diagram,
                () -> chooseDiagramFormat(null, null, Collections.emptySet())));
        addTool(bar, BoardView.Tool.RECTANGLE, R.drawable.ic_rectangle, R.string.rectangle);
        addTool(bar, BoardView.Tool.ELLIPSE, R.drawable.ic_ellipse, R.string.ellipse);
        addTool(bar, BoardView.Tool.DIAMOND, R.drawable.ic_diamond, R.string.diamond);
        ImageButton moreShapes = icon(R.drawable.ic_change_shape, R.string.diagram_shapes,
                () -> chooseFlowShape(R.string.diagram_shapes, diagramShape, kind -> {
                    diagramShape = kind;
                    board.setDiagramShape(kind);
                    chooseTool(BoardView.Tool.DIAGRAM_SHAPE);
                }));
        tools.put(BoardView.Tool.DIAGRAM_SHAPE, moreShapes);
        bar.addView(moreShapes);
        addTool(bar, BoardView.Tool.LINE, R.drawable.ic_line, R.string.line);
        addTool(bar, BoardView.Tool.ARROW, R.drawable.ic_arrow, R.string.arrow);
        addTool(bar, BoardView.Tool.ERASER, R.drawable.ic_eraser, R.string.eraser);
        bar.addView(toolDivider());
        addTool(bar, BoardView.Tool.FRAME, R.drawable.ic_frame, R.string.board_frame);
        scroller.addView(bar);
        return scroller;
    }

    private void chooseBoardContent() {
        int[] labels = {R.string.board_text, R.string.board_sticky, R.string.board_bulk_stickies,
                R.string.board_card, R.string.board_frame, R.string.board_table, R.string.board_mind_map,
                R.string.board_kanban, R.string.structure_timeline, R.string.board_doc, R.string.board_templates, R.string.add_note,
                R.string.new_diagram, R.string.board_import};
        Runnable[] actions = {
                () -> placeOnBoard(point -> showTextEditor(null, BoardItem.Kind.TEXT, point)),
                () -> placeOnBoard(point -> showTextEditor(null, BoardItem.Kind.STICKY, point)),
                this::showBulkStickies,
                () -> placeOnBoard(point -> showCard(null, point)),
                () -> {
                    chooseTool(BoardView.Tool.FRAME);
                    Toast.makeText(this, R.string.board_start_frame, Toast.LENGTH_SHORT).show();
                },
                () -> placeOnBoard(point -> board.addStructure(BoardItem.Kind.TABLE, point)),
                () -> placeOnBoard(point -> board.addStructure(BoardItem.Kind.MIND_MAP, point)),
                () -> placeOnBoard(point -> board.addStructure(BoardItem.Kind.KANBAN, point)),
                () -> placeOnBoard(point -> board.addStructure(BoardItem.Kind.TIMELINE, point)),
                () -> openDocumentEditor(new DocumentDraft(null, getString(R.string.board_doc) + ".md", "",
                        null, Collections.emptySet())),
                this::showTemplates,
                () -> showTextEditor(null, BoardItem.Kind.NOTE, null),
                () -> chooseDiagramFormat(null, null, Collections.emptySet()),
                this::pickDocuments
        };
        chooseAction(R.string.board_add_content, labels, actions);
    }

    private void placeOnBoard(Consumer<PointF> placement) {
        chooseTool(BoardView.Tool.SELECT);
        board.armPlacement(placement);
        Toast.makeText(this, R.string.board_tap_to_place, Toast.LENGTH_SHORT).show();
    }

    private void showBoardTools() {
        chooseAction(R.string.board_tools,
                new int[]{R.string.board_find, R.string.board_frames, R.string.board_layers, R.string.board_view,
                        R.string.board_select_all, R.string.board_paste_text, R.string.board_import, R.string.board_export},
                new Runnable[]{this::findBoardContent, this::showFrames, this::showLayers, this::showCanvasSettings,
                        this::selectWholeBoard, this::pasteExternalText, this::pickDocuments, () -> chooseBoardExport(null)});
    }

    private void saveSelectionTemplate() {
        BoardView target = board;
        askName(R.string.board_save_template, "", name -> {
            if (board != target || !board.hasSelection()) return;
            BoardClipboard previous = board.clipboard();
            board.copySelection();
            List<BoardItem> items = board.clipboard().pasteAt(new PointF());
            board.restoreClipboard(previous);
            STORAGE.execute(() -> {
                boolean saved = false;
                try {
                    templates.save(name, items);
                    saved = true;
                } catch (IOException | JSONException failure) {
                    android.util.Log.w("Inkboard", "Could not save board template", failure);
                }
                boolean result = saved;
                runOnUiThread(() -> {
                    if (board == target && !isDestroyed()) Toast.makeText(this,
                            result ? R.string.board_template_saved : R.string.board_template_failed,
                            Toast.LENGTH_SHORT).show();
                });
            });
        });
    }

    private void showTemplates() {
        BoardView target = board;
        STORAGE.execute(() -> {
            List<BoardTemplates.Entry> entries = templates.list();
            runOnUiThread(() -> {
                if (board != target || isDestroyed()) return;
                List<String> names = new ArrayList<>();
                names.add(getString(R.string.board_template_brainstorm));
                names.add(getString(R.string.board_template_planning));
                for (BoardTemplates.Entry entry : entries) names.add(entry.name);
                new AlertDialog.Builder(this).setTitle(R.string.board_templates)
                        .setItems(names.toArray(new String[0]), (dialog, index) -> placeOnBoard(point -> {
                            if (index == 0) {
                                board.appendItems(brainstormTemplate(point));
                            } else if (index == 1) {
                                board.addStructure(BoardItem.Kind.KANBAN, point);
                            } else {
                                List<BoardItem> items = entries.get(index - 2).items;
                                Set<String> ids = new HashSet<>();
                                for (BoardItem item : items) ids.add(item.id);
                                BoardClipboard copy = new BoardClipboard(items, ids, item -> item);
                                board.appendItems(copy.pasteAt(point));
                            }
                        })).setNegativeButton(R.string.cancel, null).show();
            });
        });
    }

    private List<BoardItem> brainstormTemplate(PointF center) {
        float x = center.x - 280, y = center.y - 145;
        List<BoardItem> items = new ArrayList<>();
        items.add(BoardItem.frame(x, y, 560, 290, getString(R.string.board_template_brainstorm)));
        int[] headings = {R.string.board_template_ideas, R.string.board_template_questions, R.string.board_template_next};
        for (int i = 0; i < headings.length; i++) {
            float left = x + 24 + i * 176;
            items.add(BoardItem.text(left, y + 32, getString(headings[i]),
                    new BoardTextStyle(18, BoardTextStyle.BOLD)));
            items.add(BoardItem.sticky(left, y + 90, "", BoardItem.defaultTextStyle(BoardItem.Kind.STICKY),
                    FILL_COLORS[5 + i], false));
        }
        return items;
    }

    private void chooseAction(int title, int[] labels, Runnable[] actions) {
        String[] names = new String[labels.length];
        for (int i = 0; i < names.length; i++) names[i] = getString(labels[i]);
        new AlertDialog.Builder(this).setTitle(title).setItems(names, (dialog, index) -> actions[index].run())
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void askName(int title, String initial, Consumer<String> callback) {
        EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setHint(R.string.board_name);
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(120)});
        name.setText(initial);
        name.selectAll();
        LinearLayout panel = editorPanel();
        panel.addView(name);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(title).setView(panel)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String result = name.getText().toString().trim();
            if (result.isEmpty()) return;
            dialog.dismiss();
            callback.accept(result);
        }));
        name.requestFocus();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.show();
    }

    private void findBoardContent() {
        LinearLayout panel = editorPanel();
        EditText query = new EditText(this);
        query.setHint(R.string.board_find_hint);
        query.setSingleLine(true);
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        panel.addView(query);
        ListView results = new ListView(this);
        panel.addView(results, new LinearLayout.LayoutParams(-1, dp(232)));
        TextView message = label("", 13);
        panel.addView(message);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(R.string.board_find).setView(panel)
                .setNegativeButton(R.string.cancel, null).create();
        List<SearchEntry> index = new ArrayList<>();
        for (BoardItem item : board.searchableItems()) {
            String text = item.searchText();
            String title = item.kind == BoardItem.Kind.CARD
                    ? item.cardDetails.startDate + " " + item.cardDetails.dueDate : "";
            if (!text.isEmpty() || !title.isEmpty()) index.add(new SearchEntry(item, title, text));
        }
        List<BoardItem> matches = new ArrayList<>();
        List<String> rows = new ArrayList<>();
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, rows);
        results.setAdapter(adapter);
        Runnable filter = () -> {
            String needle = query.getText().toString().trim().toLowerCase(Locale.ROOT);
            rows.clear();
            matches.clear();
            int found = 0;
            if (!needle.isEmpty()) for (SearchEntry entry : index) {
                if (!entry.queryText.contains(needle)) continue;
                if (++found > 150) break;
                matches.add(entry.item);
                rows.add(entry.snippet(needle));
            }
            adapter.notifyDataSetChanged();
            message.setText(needle.isEmpty() ? "" : found == 0 ? getString(R.string.board_find_empty)
                    : found > 150 ? getString(R.string.board_find_limit, 150) : "");
        };
        watchText(query, filter);
        results.setOnItemClickListener((parent, view, position, id) -> {
            dialog.dismiss();
            chooseTool(BoardView.Tool.SELECT);
            board.focusItem(matches.get(position));
        });
        query.setOnEditorActionListener((view, action, event) -> {
            if (matches.isEmpty()) return false;
            dialog.dismiss();
            chooseTool(BoardView.Tool.SELECT);
            board.focusItem(matches.get(0));
            return true;
        });
        query.requestFocus();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.show();
    }

    private static final class SearchEntry {
        final BoardItem item;
        final String display, queryText;

        SearchEntry(BoardItem item, String title, String text) {
            this.item = item;
            display = (title + " " + text).trim().replaceAll("\\s+", " ");
            queryText = display.toLowerCase(Locale.ROOT);
        }

        String snippet(String needle) {
            int start = Math.max(0, Math.min(display.length(), queryText.indexOf(needle)) - 28);
            int end = Math.min(display.length(), start + 125);
            return (start == 0 ? "" : "…") + display.substring(start, end)
                    + (end == display.length() ? "" : "…");
        }
    }

    private void showFrames() {
        List<BoardItem> frames = board.frames();
        List<String> names = new ArrayList<>();
        for (BoardItem item : frames) names.add(item.text);
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle(R.string.board_frames)
                .setNegativeButton(R.string.cancel, null).setPositiveButton(R.string.board_frame, (alert, which) -> {
                    chooseTool(BoardView.Tool.FRAME);
                    Toast.makeText(this, R.string.board_start_frame, Toast.LENGTH_SHORT).show();
                });
        if (names.isEmpty()) dialog.setMessage(R.string.board_frame_empty);
        else dialog.setItems(names.toArray(new String[0]), (alert, index) -> {
            chooseTool(BoardView.Tool.SELECT);
            board.focusFrame(frames.get(index));
        }).setNeutralButton(R.string.board_present_frames, (alert, which) -> presentFrames(frames));
        dialog.show();
    }

    private void presentFrames(List<BoardItem> slides) {
        BoardView target = board;
        int[] index = {0};
        LinearLayout panel = editorPanel();
        TextView position = label("", 15);
        position.setGravity(Gravity.CENTER);
        ImageButton previous = icon(R.drawable.ic_back, R.string.board_previous_page, () -> {});
        ImageButton next = icon(R.drawable.ic_arrow, R.string.board_next_page, () -> {});
        View preview = new View(this) {
            @Override protected void onDraw(Canvas canvas) {
                if (board != target) return;
                BoardItem frame = slides.get(index[0]);
                RectF area = new RectF();
                frame.alignmentBounds(area);
                float margin = dp(8);
                float scale = Math.min((getWidth() - 2 * margin) / area.width(),
                        (getHeight() - 2 * margin) / area.height());
                if (scale <= 0) return;
                canvas.save();
                canvas.translate(getWidth() / 2f - area.centerX() * scale,
                        getHeight() / 2f - area.centerY() * scale);
                canvas.scale(scale, scale);
                target.drawExport(canvas, area);
                canvas.restore();
            }
        };
        presentationPreview = preview;
        panel.addView(preview, new LinearLayout.LayoutParams(-1, dp(Math.min(500,
                getResources().getConfiguration().screenHeightDp / 2))));
        LinearLayout nav = row(0);
        nav.addView(previous);
        nav.addView(position, new LinearLayout.LayoutParams(0, -2, 1));
        nav.addView(next);
        panel.addView(nav);
        Runnable refresh = () -> {
            position.setText(getString(R.string.board_frame_slide, slides.get(index[0]).text,
                    index[0] + 1, slides.size()));
            preview.setContentDescription(position.getText());
            enable(previous, index[0] > 0);
            enable(next, index[0] + 1 < slides.size());
            preview.invalidate();
        };
        previous.setOnClickListener(v -> { index[0]--; refresh.run(); });
        next.setOnClickListener(v -> { index[0]++; refresh.run(); });
        refresh.run();
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(R.string.board_present_frames)
                .setView(panel).setPositiveButton(R.string.board_close, null).create();
        dialog.setOnDismissListener(ignored -> presentationPreview = null);
        dialog.show();
    }

    private void showFrameActions(BoardItem item) {
        chooseAction(R.string.board_frame, new int[]{R.string.board_rename, R.string.board_ratios,
                        R.string.board_frame_order, R.string.board_export_frame},
                new Runnable[]{() -> askName(R.string.board_rename, item.text, value -> board.renameFrame(item, value)),
                        () -> chooseFrameRatio(item), () -> chooseFrameOrder(item), () -> chooseBoardExport(item)});
    }

    private void chooseFrameOrder(BoardItem item) {
        chooseAction(R.string.board_frame_order, new int[]{R.string.board_layer_up, R.string.board_layer_down},
                new Runnable[]{() -> { board.moveFrame(item, -1); showFrames(); },
                        () -> { board.moveFrame(item, 1); showFrames(); }});
    }

    private void chooseFrameRatio(BoardItem item) {
        String[] ratios = {"16:9", "4:3", "1:1", getString(R.string.board_frame_a4)};
        float[] values = {16f / 9f, 4f / 3f, 1f, 297f / 210f};
        new AlertDialog.Builder(this).setTitle(R.string.board_ratios)
                .setItems(ratios, (dialog, which) -> {
                    RectF bounds = new RectF();
                    item.bounds(bounds);
                    board.updateItem(item, item.resized(bounds.left, bounds.top, bounds.width(), bounds.width() / values[which]));
                }).setNegativeButton(R.string.cancel, null).show();
    }

    private void showLayers() {
        List<BoardStore.Layer> layers = board.layers();
        List<String> labels = new ArrayList<>();
        for (int i = layers.size() - 1; i >= 0; i--) {
            BoardStore.Layer layer = layers.get(i);
            String name = layer.name;
            if (!layer.visible) name = getString(R.string.board_layer_hidden, name);
            if (layer.locked) name = getString(R.string.board_layer_locked, name);
            if (layer.id.equals(board.activeLayer())) name = getString(R.string.board_layer_active, name);
            labels.add(name);
        }
        String base = getString(R.string.board_default_layer);
        labels.add(board.activeLayer().isEmpty() ? getString(R.string.board_layer_active, base) : base);
        new AlertDialog.Builder(this).setTitle(R.string.board_layers)
                .setItems(labels.toArray(new String[0]), (dialog, index) -> {
                    if (index == layers.size()) {
                        board.setActiveLayer("");
                        showLayers();
                    } else showLayerActions(layers.get(layers.size() - 1 - index));
                }).setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.board_add_layer, (dialog, which) ->
                        askName(R.string.board_add_layer, "", name -> {
                            board.addLayer(name);
                            showLayers();
                        })).show();
    }

    private void showLayerActions(BoardStore.Layer layer) {
        List<Integer> names = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (layer.visible && !layer.locked) {
            names.add(R.string.board_layer_activate);
            actions.add(() -> board.setActiveLayer(layer.id));
        }
        names.add(R.string.board_rename);
        actions.add(() -> askName(R.string.board_rename, layer.name, name -> {
            board.renameLayer(layer.id, name);
            showLayers();
        }));
        names.add(layer.visible ? R.string.board_layer_hide : R.string.board_layer_show);
        actions.add(() -> board.setLayerVisible(layer.id, !layer.visible));
        names.add(layer.locked ? R.string.board_layer_unlock : R.string.board_layer_lock);
        actions.add(() -> board.setLayerLocked(layer.id, !layer.locked));
        names.add(R.string.board_layer_up);
        actions.add(() -> board.moveLayer(layer.id, 1));
        names.add(R.string.board_layer_down);
        actions.add(() -> board.moveLayer(layer.id, -1));
        names.add(R.string.board_layer_duplicate);
        actions.add(() -> board.duplicateLayer(layer.id, getString(R.string.board_layer_copy, layer.name)));
        names.add(R.string.board_layer_remove);
        actions.add(() -> new AlertDialog.Builder(this).setTitle(R.string.board_layer_remove)
                .setMessage(R.string.board_layer_remove_confirm).setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.board_layer_remove, (dialog, which) -> {
                    board.removeLayer(layer.id);
                    showLayers();
                }).show());
        String[] title = new String[names.size()];
        for (int i = 0; i < names.size(); i++) title[i] = getString(names.get(i));
        new AlertDialog.Builder(this).setTitle(layer.name).setItems(title, (dialog, index) -> {
            actions.get(index).run();
            int name = names.get(index);
            if (name != R.string.board_rename && name != R.string.board_layer_remove) showLayers();
        }).setNegativeButton(R.string.cancel, null).show();
    }

    private void chooseSelectionLayer() {
        List<String> names = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        names.add(getString(R.string.board_default_layer));
        ids.add("");
        for (BoardStore.Layer layer : board.layers()) {
            if (!layer.visible || layer.locked) continue;
            names.add(layer.name);
            ids.add(layer.id);
        }
        new AlertDialog.Builder(this).setTitle(R.string.board_layer_selection)
                .setItems(names.toArray(new String[0]), (dialog, index) -> board.moveSelectionToLayer(ids.get(index)))
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void showCanvasSettings() {
        LinearLayout panel = editorPanel();
        Spinner grid = optionSpinner(new int[]{R.string.board_grid_dots, R.string.board_grid_lines, R.string.board_grid_none},
                board.gridMode().ordinal(), R.string.board_grid);
        panel.addView(label(getString(R.string.board_grid), 14));
        panel.addView(grid);
        CheckBox snap = checkBox(R.string.board_grid_snap, board.gridSnapping());
        panel.addView(snap);
        CheckBox dimensions = checkBox(R.string.board_dimensions, showDimensions);
        panel.addView(dimensions);
        Spinner background = colorSpinner(FILL_COLORS, FILL_COLOR_NAMES, board.boardBackground(), R.string.board_bg, 1);
        panel.addView(label(getString(R.string.board_bg), 14));
        panel.addView(background);
        new AlertDialog.Builder(this).setTitle(R.string.board_view).setView(panel).setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, (dialog, which) -> {
                    BoardView.GridMode mode = BoardView.GridMode.values()[grid.getSelectedItemPosition()];
                    showDimensions = dimensions.isChecked();
                    board.setGridMode(mode);
                    board.setGridSnapping(snap.isChecked());
                    board.setBoardBackground(FILL_COLORS[background.getSelectedItemPosition() + 1]);
                    preferences().edit().putString(GRID_MODE, mode.name()).putBoolean(GRID_SNAP, snap.isChecked())
                            .putBoolean(SHOW_DIMENSIONS, showDimensions).apply();
                    updateControls();
                }).show();
    }

    private void selectWholeBoard() {
        chooseTool(BoardView.Tool.SELECT);
        board.selectAll();
    }

    private void cutSelection() {
        if (!board.hasSelection()) return;
        board.copySelection();
        board.deleteSelection();
    }

    private void pasteExternalText() {
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        ClipData data = clipboard.getPrimaryClip();
        if (data == null || data.getItemCount() == 0) return;
        CharSequence value = data.getItemAt(0).getText();
        if (value == null || value.toString().trim().isEmpty()) return;
        String text = value.subSequence(0, Math.min(6000, value.length())).toString();
        chooseTool(BoardView.Tool.SELECT);
        board.addText(text, BoardItem.defaultTextStyle(BoardItem.Kind.TEXT));
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (board == null || documentScreen != null || savingOverlay != null || getCurrentFocus() instanceof EditText) {
            return super.onKeyDown(keyCode, event);
        }
        if (event.isCtrlPressed()) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_A: selectWholeBoard(); return true;
                case KeyEvent.KEYCODE_C: board.copySelection(); return true;
                case KeyEvent.KEYCODE_X: cutSelection(); return true;
                case KeyEvent.KEYCODE_V:
                    if (board.clipboard() == null) pasteExternalText();
                    else board.pasteShape(board.viewportCenter());
                    return true;
                case KeyEvent.KEYCODE_D: board.duplicateSelection(); return true;
                case KeyEvent.KEYCODE_F: findBoardContent(); return true;
                case KeyEvent.KEYCODE_Z:
                    if (event.isShiftPressed()) board.redo();
                    else board.undo();
                    return true;
                case KeyEvent.KEYCODE_Y: board.redo(); return true;
                default: return super.onKeyDown(keyCode, event);
            }
        }
        if (event.isAltPressed() || event.isMetaPressed()) return super.onKeyDown(keyCode, event);
        switch (keyCode) {
            case KeyEvent.KEYCODE_V: chooseTool(BoardView.Tool.SELECT); return true;
            case KeyEvent.KEYCODE_ESCAPE:
                chooseTool(BoardView.Tool.SELECT);
                board.clearCurrentSelection();
                return true;
            case KeyEvent.KEYCODE_H: chooseTool(BoardView.Tool.HAND); return true;
            case KeyEvent.KEYCODE_P: chooseTool(BoardView.Tool.PEN); return true;
            case KeyEvent.KEYCODE_E: chooseTool(BoardView.Tool.ERASER); return true;
            case KeyEvent.KEYCODE_F: chooseTool(BoardView.Tool.FRAME); return true;
            case KeyEvent.KEYCODE_T:
                placeOnBoard(point -> showTextEditor(null, BoardItem.Kind.TEXT, point)); return true;
            case KeyEvent.KEYCODE_N:
                placeOnBoard(point -> showTextEditor(null, BoardItem.Kind.STICKY, point)); return true;
            case KeyEvent.KEYCODE_DEL: case KeyEvent.KEYCODE_FORWARD_DEL: board.deleteSelection(); return true;
            default: return super.onKeyDown(keyCode, event);
        }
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
        bar.addView(icon(R.drawable.ic_layers, R.string.board_layers, this::showLayers));
        bar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        minimap = icon(R.drawable.ic_minimap, R.string.minimap, () -> {
            boolean visible = !board.minimapVisible();
            board.setMinimapVisible(visible);
            preferences().edit().putBoolean(MINIMAP, visible).apply();
            updateInteraction();
        });
        bar.addView(minimap);
        width = action("", R.string.pen_settings, this::choosePen);
        Drawable penSample = getDrawable(R.drawable.ic_width).mutate();
        width.setCompoundDrawablesRelativeWithIntrinsicBounds(penSample, null, null, null);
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
        HorizontalScrollView controls = new HorizontalScrollView(this);
        controls.setFillViewport(true);
        controls.setHorizontalScrollBarEnabled(false);
        controls.addView(bar);
        footer.addView(controls);
        dimensions = label("", 13);
        dimensions.setPadding(dp(14), 0, dp(14), dp(6));
        dimensions.setVisibility(View.GONE);
        footer.addView(dimensions);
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

    private void updateSnapToggle() {
        boolean enabled = board.snappingEnabled();
        setIconSelected(snapToggle, enabled);
        setActionTitle(snapToggle, enabled ? R.string.snap_on : R.string.snap_off);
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
        width.getCompoundDrawablesRelative()[0].setTint(PEN_COLORS[penColorChoice]);
        String penSettings = getString(R.string.pen_settings_value, getString(PEN_COLOR_NAMES[penColorChoice]), penWidth);
        width.setContentDescription(penSettings);
        width.setTooltipText(penSettings);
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
        editAction.setVisibility(canEditBoardItem(selected) ? View.VISIBLE : View.GONE);
        setActionTitle(editAction, connectionSelected ? R.string.connection_labels
                : selected != null && selected.kind == BoardItem.Kind.NOTE ? R.string.edit_note : R.string.edit_label);
        openAction.setVisibility(selected != null && selected.kind == BoardItem.Kind.MARKDOWN
                ? View.VISIBLE : View.GONE);
        updateSelectionDimensions();
        status.setVisibility(saveFailed ? View.VISIBLE : View.GONE);
    }

    private void updateSelectionDimensions() {
        dimensions.setVisibility(showDimensions && board.hasSelection() ? View.VISIBLE : View.GONE);
        if (dimensions.getVisibility() != View.VISIBLE) return;
        List<BoardItem> selected = board.selectedItems();
        RectF total = new RectF();
        RectF next = new RectF();
        boolean first = true;
        for (BoardItem item : selected) {
            board.resolved(item).bounds(next);
            if (first) total.set(next);
            else {
                total.left = Math.min(total.left, next.left);
                total.top = Math.min(total.top, next.top);
                total.right = Math.max(total.right, next.right);
                total.bottom = Math.max(total.bottom, next.bottom);
            }
            first = false;
        }
        dimensions.setText(getString(R.string.board_dimensions_value, Math.round(total.width()),
                Math.round(total.height())));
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
        int margin = dp(6);
        int menuWidth = Math.min(dp(272), board.getWidth() - 2 * margin);
        int availableHeight = board.getHeight() - 2 * margin;
        if (menuWidth <= 0 || availableHeight <= 0) return;

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(8), dp(4), dp(8), dp(4));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(panel, new ScrollView.LayoutParams(-1, -2));
        PopupWindow popup = newBoardPopup(scroll);
        int columns = Math.max(1, (menuWidth - dp(16)) / dp(48));
        GridLayout clipboard = selectionMenuGrid(columns);
        addMenuAction(clipboard, popup, R.drawable.ic_copy_shape, R.string.copy_selection, () -> {
            board.copySelection();
            Toast.makeText(this, R.string.selection_copied, Toast.LENGTH_SHORT).show();
        });
        addMenuAction(clipboard, popup, R.drawable.ic_scissors, R.string.board_cut_selection, this::cutSelection);
        addMenuAction(clipboard, popup, R.drawable.ic_duplicate, R.string.duplicate_selection, board::duplicateSelection);
        addMenuAction(clipboard, popup, R.drawable.ic_delete, R.string.delete_selection, board::deleteSelection);
        addSelectionMenuGrid(panel, clipboard);
        GridLayout editing = selectionMenuGrid(columns);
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
        if (editing.getChildCount() > 0) addSelectionMenuGrid(panel, editing);
        if (board.canFillSelection()) {
            addSelectionTextAction(panel, popup, R.drawable.ic_fill, R.string.fill_color, this::showFillColors);
        }
        BoardItem selected = board.selectedItem();
        if (selected != null && selected.canStroke()) {
            addSelectionTextAction(panel, popup, R.drawable.ic_width, R.string.board_stroke,
                    () -> showStrokeOptions(selected));
        }
        if (selected != null && selected.canRotate() && !selected.locked) {
            addSelectionTextAction(panel, popup, R.drawable.ic_rotate, R.string.board_rotate,
                    () -> showRotation(selected));
        }
        Uri cardLink = selected != null && selected.kind == BoardItem.Kind.CARD ? cardLink(selected) : null;
        if (cardLink != null) {
            addSelectionTextAction(panel, popup, R.drawable.ic_line, R.string.board_open_link,
                    () -> openCardLink(cardLink));
        }
        if (board.canFrameSelection()) {
            addSelectionTextAction(panel, popup, R.drawable.ic_frame, R.string.board_frame_selection,
                    () -> askName(R.string.board_frame_selection, getString(R.string.board_frame), board::frameSelection));
        }
        EnumSet<BoardItem.Kind> kinds = EnumSet.noneOf(BoardItem.Kind.class);
        for (BoardItem item : board.selectedItems()) kinds.add(item.kind);
        if (kinds.size() > 1) {
            addSelectionTextAction(panel, popup, R.drawable.ic_select_rect, R.string.board_filter_selection,
                    () -> showSelectionFilter(kinds));
        }
        addSelectionTextAction(panel, popup, R.drawable.ic_copy_shape, R.string.board_save_template,
                this::saveSelectionTemplate);
        if (!board.layers().isEmpty()) {
            addSelectionTextAction(panel, popup, R.drawable.ic_layers, R.string.board_layer_selection,
                    this::chooseSelectionLayer);
        }
        if (board.canReorderSelection(true)) {
            addSelectionTextAction(panel, popup, R.drawable.ic_bring_front, R.string.bring_front,
                    () -> board.reorderSelection(true));
        }
        if (board.canReorderSelection(false)) {
            addSelectionTextAction(panel, popup, R.drawable.ic_send_back, R.string.send_back,
                    () -> board.reorderSelection(false));
        }
        boolean canConvertSketch = board.canConvertSketch();
        boolean canOpenMermaid = board.canConvertSelection();
        if (canConvertSketch || canOpenMermaid) panel.addView(separator());
        if (canConvertSketch) {
            addSelectionTextAction(panel, popup, R.drawable.ic_change_shape, R.string.selection_to_inkboard,
                    this::beginSketchConversion);
        }
        if (canOpenMermaid) {
            addSelectionTextAction(panel, popup, R.drawable.ic_mermaid, R.string.selection_to_mermaid,
                    this::openSelectedMermaid);
        }
        panel.measure(View.MeasureSpec.makeMeasureSpec(menuWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        popup.setWidth(menuWidth);
        popup.setHeight(Math.min(availableHeight, panel.getMeasuredHeight()));
        int[] boardLocation = new int[2];
        int[] anchorLocation = new int[2];
        board.getLocationInWindow(boardLocation);
        selectionActions.getLocationInWindow(anchorLocation);
        int offset = boardLocation[1] - anchorLocation[1] - selectionActions.getHeight() + margin;
        popup.showAsDropDown(selectionActions, 0, offset, Gravity.END);
    }

    private void addSelectionTextAction(LinearLayout panel, PopupWindow popup, int drawable, int title,
                                        Runnable onClick) {
        TextView button = action(getString(title), title, () -> {
            popup.dismiss();
            onClick.run();
        });
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(drawable, 0, 0, 0);
        button.setCompoundDrawablePadding(dp(8));
        button.setPadding(dp(6), dp(4), dp(6), dp(4));
        panel.addView(button, new LinearLayout.LayoutParams(-1, -2));
    }

    private void showSelectionFilter(Set<BoardItem.Kind> kinds) {
        List<BoardItem.Kind> values = new ArrayList<>(kinds);
        String[] names = new String[values.size()];
        for (int i = 0; i < names.length; i++) names[i] = getString(boardKindTitle(values.get(i)));
        new AlertDialog.Builder(this).setTitle(R.string.board_filter_selection)
                .setItems(names, (dialog, position) -> board.filterSelection(values.get(position)))
                .setNegativeButton(R.string.cancel, null).show();
    }

    private int boardKindTitle(BoardItem.Kind kind) {
        switch (kind) {
            case INK: return R.string.pen;
            case NOTE: return R.string.add_note;
            case TEXT: return R.string.board_text;
            case STICKY: return R.string.board_sticky;
            case CARD: return R.string.board_card;
            case MARKDOWN: return R.string.board_doc;
            case FRAME: return R.string.board_frame;
            case TABLE: return R.string.board_table;
            case MIND_MAP: return R.string.board_mind_map;
            case KANBAN: return R.string.board_kanban;
            case TIMELINE: return R.string.structure_timeline;
            case IMAGE: return R.string.board_image;
            case PDF: return R.string.board_pdf;
            case LINE: return R.string.line;
            case ARROW: return R.string.arrow;
            case RECTANGLE: return R.string.rectangle;
            case ELLIPSE: return R.string.ellipse;
            case DIAMOND: return R.string.diamond;
            case ROUNDED_RECTANGLE: return R.string.rounded_rectangle;
            case STADIUM: return R.string.stadium;
            case PARALLELOGRAM: return R.string.parallelogram;
            case HEXAGON: return R.string.hexagon;
            case CYLINDER: return R.string.cylinder;
            case SUBROUTINE: return R.string.subroutine;
            default: return R.string.diagram_shapes;
        }
    }

    private void beginSketchConversion() {
        BoardView target = board;
        SketchDiagram.Plan plan = target.planSketch();
        if (plan.labels.isEmpty()) {
            applySketch(target, plan, Collections.emptyList());
            return;
        }

        String locale = getResources().getConfiguration().getLocales().get(0).getLanguage();
        String language = "de".equals(locale) ? "de_DE" : "en_US";
        AlertDialog waiting = new AlertDialog.Builder(this).setTitle(R.string.sketch_recognizing)
                .setNegativeButton(R.string.cancel, null).create();
        Context application = getApplicationContext();
        Future<?> task = HANDWRITING.submit(() -> {
            try {
                BooxHandwriting.Result result = BooxHandwriting.recognize(application, plan.labels, language);
                runOnUiThread(() -> {
                    if (sketchDialog != waiting || !waiting.isShowing() || board != target || isFinishing()) return;
                    waiting.dismiss();
                    reviewSketch(target, plan, result);
                });
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
            }
        });
        sketchDialog = waiting;
        waiting.setOnDismissListener(dialog -> {
            task.cancel(true);
            if (sketchDialog == waiting) sketchDialog = null;
        });
        waiting.show();
    }

    private void reviewSketch(BoardView target, SketchDiagram.Plan plan, BooxHandwriting.Result result) {
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(20), dp(8), dp(20), dp(8));
        fields.setFocusableInTouchMode(true);
        fields.addView(label(getString(result.available ? R.string.sketch_review_help
                : R.string.sketch_recognition_unavailable), 14));
        List<EditText> inputs = new ArrayList<>();
        for (int i = 0; i < plan.labels.size(); i++) {
            fields.addView(sketchLabelPreview(plan.labels.get(i)), new LinearLayout.LayoutParams(-1, dp(44)));
            EditText input = new EditText(this);
            input.setHint(R.string.label_hint);
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            input.setMaxLines(4);
            input.setText(result.labels.get(i));
            inputs.add(input);
            fields.addView(input, new LinearLayout.LayoutParams(-1, -2));
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(fields);
        AlertDialog review = new AlertDialog.Builder(this).setTitle(R.string.sketch_review_labels)
                .setView(scroll).setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.sketch_apply, (dialog, which) -> {
                    List<String> labels = new ArrayList<>();
                    for (EditText input : inputs) labels.add(input.getText().toString());
                    applySketch(target, plan, labels);
                }).create();
        sketchDialog = review;
        review.setOnDismissListener(dialog -> {
            if (sketchDialog == review) sketchDialog = null;
        });
        fields.requestFocus();
        review.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        review.show();
    }

    private View sketchLabelPreview(SketchDiagram.Label label) {
        return new View(this) {
            private final Paint inkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override protected void onDraw(Canvas canvas) {
                RectF bounds = label.bounds;
                float scale = Math.min((getWidth() - dp(12)) / (bounds.width() + 6),
                        (getHeight() - dp(8)) / (bounds.height() + 6));
                if (scale <= 0) return;
                inkPaint.setStrokeCap(Paint.Cap.ROUND);
                inkPaint.setStrokeJoin(Paint.Join.ROUND);
                canvas.save();
                canvas.translate(dp(6) + (3 - bounds.left) * scale,
                        getHeight() / 2f - bounds.centerY() * scale);
                canvas.scale(scale, scale);
                for (BoardItem stroke : label.ink) stroke.draw(canvas, inkPaint, null, Collections.emptyList());
                canvas.restore();
            }
        };
    }

    private void applySketch(BoardView target, SketchDiagram.Plan plan, List<String> labels) {
        if (board == target && !target.applySketch(plan, labels)) {
            Toast.makeText(this, R.string.sketch_not_recognized, Toast.LENGTH_SHORT).show();
        }
    }

    private void openSelectedMermaid() {
        try {
            chooseDiagramFormat(board.selectionMermaidDocument(), board.selectionDocumentPosition(),
                    board.mermaidReplacementTargets());
        } catch (JSONException invalid) {
            Toast.makeText(this, R.string.native_diagram_export_failed, Toast.LENGTH_LONG).show();
        }
    }

    private GridLayout selectionMenuGrid(int columns) {
        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(columns);
        return grid;
    }

    private void addSelectionMenuGrid(LinearLayout panel, GridLayout grid) {
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-2, -2);
        size.gravity = Gravity.CENTER_HORIZONTAL;
        panel.addView(grid, size);
    }

    private void addMenuAction(GridLayout grid, PopupWindow popup, int drawable, int title, Runnable action) {
        ImageButton button = icon(drawable, title, () -> {
            popup.dismiss();
            action.run();
        });
        GridLayout.LayoutParams size = new GridLayout.LayoutParams();
        size.width = size.height = dp(48);
        grid.addView(button, size);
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
        dirtyBoard = true;
        saveGeneration++;
        long now = android.os.SystemClock.uptimeMillis();
        if (autosaveSince == 0) autosaveSince = now;
        frame.removeCallbacks(autosave);
        frame.postDelayed(autosave, Math.max(0, Math.min(200, 1000 - (now - autosaveSince))));
        updateInteraction();
    }

    private void queueSave(boolean manual, Consumer<Boolean> completion) {
        frame.removeCallbacks(autosave);
        autosaveSince = 0;
        BoardView target = board;
        BoardStore destination = store;
        BoardStore.State state = target.snapshot();
        int generation = ++saveGeneration;
        STORAGE.execute(() -> {
            if (!manual && completion == null && generation != saveGeneration) return;
            boolean saved = destination.write(state);
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing() || board != target) return;
                if (generation == saveGeneration) {
                    dirtyBoard = !saved;
                    if (saveFailed != !saved) {
                        saveFailed = !saved;
                        updateControls();
                        if (!saved && !manual && completion == null) {
                            Toast.makeText(this, R.string.save_error, Toast.LENGTH_LONG).show();
                        }
                    }
                }
                if (manual || (completion != null && !saved)) {
                    Toast.makeText(this, saved ? R.string.project_saved : R.string.save_error,
                            saved ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG).show();
                }
                if (completion != null) completion.accept(saved && generation == saveGeneration);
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
        if (resumed && savingOverlay == null && documentScreen == null && hasWindowFocus()
                && nativeAvailable && board.wantsNativePen()) {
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
            if (dirtyBoard && savingOverlay == null) queueSave(false, null);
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

    private void choosePen() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(22), dp(8), dp(22), 0);
        int[] selectedColor = {penColorChoice};

        TextView value = label(getString(R.string.width_value, penWidth), 16);
        panel.addView(value);
        SeekBar thickness = new SeekBar(this);
        thickness.setContentDescription(getString(R.string.width));
        thickness.setMin(1);
        thickness.setMax(12);
        thickness.setProgress(penWidth);
        panel.addView(thickness);

        FrameLayout preview = new FrameLayout(this);
        preview.setPadding(dp(8), 0, dp(8), 0);
        View sample = new View(this);
        sample.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        preview.addView(sample, new FrameLayout.LayoutParams(-1, dp(penWidth), Gravity.CENTER));
        panel.addView(preview, new LinearLayout.LayoutParams(-1, dp(30)));
        TextView colorName = label("", 16);
        panel.addView(colorName);
        ImageButton[] swatches = new ImageButton[PEN_COLORS.length];
        Runnable updatePreview = () -> {
            int current = thickness.getProgress();
            value.setText(getString(R.string.width_value, current));
            colorName.setText(getString(R.string.pen_color_value, getString(PEN_COLOR_NAMES[selectedColor[0]])));
            GradientDrawable stroke = new GradientDrawable();
            stroke.setCornerRadius(dp(current) / 2f);
            stroke.setColor(PEN_COLORS[selectedColor[0]]);
            sample.setBackground(stroke);
            sample.setLayoutParams(new FrameLayout.LayoutParams(-1, dp(current), Gravity.CENTER));
        };

        LinearLayout palette = row(0);
        for (int i = 0; i < swatches.length; i++) {
            int choice = i;
            ImageButton button = icon(R.drawable.ic_width, PEN_COLOR_NAMES[i], () -> {
                ImageButton previous = swatches[selectedColor[0]];
                previous.setSelected(false);
                previous.setBackground(background(false, false));
                selectedColor[0] = choice;
                ImageButton selected = swatches[choice];
                selected.setSelected(true);
                selected.setBackground(background(false, true));
                updatePreview.run();
            });
            GradientDrawable dot = new GradientDrawable();
            dot.setShape(GradientDrawable.OVAL);
            dot.setSize(dp(22), dp(22));
            dot.setColor(PEN_COLORS[i]);
            button.setImageDrawable(dot);
            button.setSelected(i == selectedColor[0]);
            button.setBackground(background(false, i == selectedColor[0]));
            swatches[i] = button;
            palette.addView(button, new LinearLayout.LayoutParams(0, dp(48), 1));
        }
        panel.addView(palette);
        thickness.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar slider, int current, boolean fromUser) {
                updatePreview.run();
            }

            @Override public void onStartTrackingTouch(SeekBar slider) {}
            @Override public void onStopTrackingTouch(SeekBar slider) {}
        });
        updatePreview.run();

        new AlertDialog.Builder(this)
                .setTitle(R.string.pen_settings)
                .setView(panel)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, (dialog, which) -> {
                    penWidth = thickness.getProgress();
                    penColorChoice = selectedColor[0];
                    board.setPenStyle(penWidth, PEN_COLORS[penColorChoice]);
                    preferences().edit().putInt(PEN_WIDTH, penWidth).putInt(PEN_COLOR, penColorChoice).apply();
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
        String[] entries = {getString(R.string.no_head), getString(R.string.open_head), getString(R.string.filled_head),
                getString(R.string.circle_head), getString(R.string.cross_head)};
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
        BoardItem.Kind[] kinds = {BoardItem.Kind.RECTANGLE, BoardItem.Kind.DIAMOND, BoardItem.Kind.ELLIPSE,
                BoardItem.Kind.ROUNDED_RECTANGLE, BoardItem.Kind.STADIUM, BoardItem.Kind.PARALLELOGRAM,
                BoardItem.Kind.HEXAGON, BoardItem.Kind.CYLINDER, BoardItem.Kind.SUBROUTINE};
        int[] labels = {R.string.rectangle, R.string.diamond, R.string.ellipse, R.string.rounded_rectangle,
                R.string.stadium, R.string.parallelogram, R.string.hexagon, R.string.cylinder, R.string.subroutine};
        int[] icons = {R.drawable.ic_rectangle, R.drawable.ic_diamond, R.drawable.ic_ellipse,
                R.drawable.ic_rounded_rectangle, R.drawable.ic_stadium, R.drawable.ic_parallelogram,
                R.drawable.ic_hexagon, R.drawable.ic_cylinder, R.drawable.ic_subroutine};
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

        LinearLayout choices = new LinearLayout(this);
        choices.setOrientation(LinearLayout.VERTICAL);
        LinearLayout choiceRow = null;
        for (int i = 0; i < kinds.length; i++) {
            if (i % 3 == 0) {
                choiceRow = row(0);
                choiceRow.setPadding(0, dp(8), 0, 0);
                choices.addView(choiceRow);
            }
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
            if (i % 3 != 0) size.setMarginStart(dp(8));
            choiceRow.addView(button, size);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(choices);
        content.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
        dialog.show();
    }

    private void showShapeActions(BoardItem item, PointF position) {
        LinearLayout menu = row(4);
        menu.setPadding(dp(4), dp(4), dp(4), dp(4));
        PopupWindow popup = newBoardPopup(menu);
        if (item == null) {
            if (board.clipboard() == null) {
                menu.addView(icon(R.drawable.ic_plus, R.string.board_add_content, () -> {
                    popup.dismiss();
                    chooseBoardContent();
                }));
            } else {
                menu.addView(icon(R.drawable.ic_paste_shape, R.string.paste_selection, () -> {
                    popup.dismiss();
                    board.pasteShape(position);
                }));
            }
        } else {
            menu.addView(icon(R.drawable.ic_copy_shape, R.string.copy_selection, () -> {
                popup.dismiss();
                board.copySelection();
                Toast.makeText(this, R.string.selection_copied, Toast.LENGTH_SHORT).show();
            }));
            if (item.isNode()) menu.addView(icon(R.drawable.ic_change_shape, R.string.change_shape, () -> {
                    popup.dismiss();
                    chooseFlowShape(R.string.change_shape, item.kind, kind -> board.changeShape(item, kind));
                }));
            if (canEditBoardItem(item)) menu.addView(icon(R.drawable.ic_edit_note, R.string.edit_label, () -> {
                    popup.dismiss();
                    editBoardItem(item);
                }));
            if (item.canFill()) menu.addView(icon(R.drawable.ic_fill, R.string.fill_color, () -> {
                    popup.dismiss();
                    showFillColors();
                }));
        }
        showBoardPopup(popup, menu, position);
    }

    private void showFillColors() {
        Integer current = board.selectionFill();
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(16), dp(8), dp(16), dp(8));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(R.string.fill_color)
                .setView(panel).setNegativeButton(android.R.string.cancel, null).create();
        LinearLayout palette = null;
        for (int i = 0; i < FILL_COLORS.length; i++) {
            if (i % 4 == 0) {
                palette = row(0);
                panel.addView(palette);
            }
            int color = FILL_COLORS[i];
            ImageButton button = icon(R.drawable.ic_no_fill, FILL_COLOR_NAMES[i], () -> {
                board.setSelectionFill(color);
                dialog.dismiss();
            });
            if (color != Color.TRANSPARENT) {
                GradientDrawable swatch = new GradientDrawable();
                swatch.setSize(dp(24), dp(24));
                swatch.setColor(color);
                swatch.setCornerRadius(dp(3));
                swatch.setStroke(dp(1), DARK);
                button.clearColorFilter();
                button.setImageDrawable(swatch);
            }
            boolean selected = current != null && current == color;
            button.setSelected(selected);
            button.setBackground(background(false, selected));
            palette.addView(button, new LinearLayout.LayoutParams(0, dp(48), 1));
        }
        dialog.show();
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

    private void showBoardPopup(PopupWindow popup, View content, PointF position) {
        PointF onBoard = board.viewportPoint(position);
        content.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int[] boardLocation = new int[2];
        int[] frameLocation = new int[2];
        board.getLocationInWindow(boardLocation);
        frame.getLocationInWindow(frameLocation);
        int left = boardLocation[0] + Math.round(onBoard.x) - content.getMeasuredWidth() / 2;
        int touchY = boardLocation[1] + Math.round(onBoard.y);
        int top = touchY - content.getMeasuredHeight() - dp(8);
        if (top < frameLocation[1]) top = touchY + dp(8);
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
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMaxLines(6);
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
                    String text = input.getText().toString();
                    if (text.trim().isEmpty()) return;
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

    private void editBoardItem(BoardItem item) {
        if (item.connector != null) {
            chooseConnectionLabel(item);
        } else if (item.kind == BoardItem.Kind.FRAME) {
            showFrameActions(item);
        } else if (item.kind == BoardItem.Kind.CARD) {
            showCard(item, null);
        } else if (BoardStructure.supports(item.kind)) {
            BoardView target = board;
            BoardStructureEditor.show(this, item, value -> {
                if (board == target) target.editLabel(item, value, item.textStyle);
            });
        } else if (isAttachment(item)) {
            showAttachmentActions(item);
        } else if (item.canLabel()) {
            showTextEditor(item, item.kind, null);
        }
    }

    private boolean canEditBoardItem(BoardItem item) {
        return item != null && (item.canLabel() || item.kind == BoardItem.Kind.CARD
                || BoardStructure.supports(item.kind) || isAttachment(item));
    }

    private void showStrokeOptions(BoardItem item) {
        LinearLayout panel = editorPanel();
        Spinner palette = colorSpinner(PEN_COLORS, PEN_COLOR_NAMES,
                item.strokeColor | 0xff000000, R.string.board_text_color, 0);
        panel.addView(palette);
        EditText thickness = boardField(R.string.text_size, String.valueOf(Math.round(item.width)), false, 2);
        thickness.setInputType(InputType.TYPE_CLASS_NUMBER);
        panel.addView(label(getString(R.string.pen_settings), 14));
        panel.addView(thickness);
        showEditor(R.string.board_stroke, panel, thickness, () -> {
            String value = thickness.getText().toString();
            if (value.isEmpty()) return false;
            int width = Integer.parseInt(value);
            if (width < 1 || width > 64) {
                thickness.setError(getString(R.string.board_stroke_range));
                return false;
            }
            int color = (PEN_COLORS[palette.getSelectedItemPosition()] & 0x00ffffff) | (item.strokeColor & 0xff000000);
            board.updateItem(item, item.withStroke(color, width));
            return true;
        });
    }

    private void showRotation(BoardItem item) {
        LinearLayout panel = editorPanel();
        EditText angle = boardField(R.string.board_degrees, String.valueOf(Math.round(item.rotation)), false, 8);
        angle.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        panel.addView(label(getString(R.string.board_degrees), 14));
        panel.addView(angle);
        showEditor(R.string.board_rotate, panel, angle, () -> {
            try {
                float degrees = Float.parseFloat(angle.getText().toString().replace(',', '.'));
                board.updateItem(item, item.rotated(degrees));
                return true;
            } catch (NumberFormatException invalid) {
                angle.setError(getString(R.string.board_degrees));
                return false;
            }
        });
    }

    private static Uri cardLink(BoardItem item) {
        Uri uri = Uri.parse(item.cardDetails.link);
        String scheme = uri.getScheme();
        return ("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme)) && uri.getHost() != null
                ? uri : null;
    }

    private void openCardLink(Uri link) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, link));
        } catch (ActivityNotFoundException unavailable) {
            Toast.makeText(this, R.string.board_link_unavailable, Toast.LENGTH_SHORT).show();
        }
    }

    private LinearLayout editorPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20), dp(6), dp(20), dp(8));
        return panel;
    }

    private EditText boardField(int hint, String value, boolean multiline, int limit) {
        EditText input = new EditText(this);
        input.setHint(hint);
        input.setInputType(InputType.TYPE_CLASS_TEXT | (multiline
                ? InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        input.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
        input.setText(value);
        if (multiline) {
            input.setMinLines(3);
            input.setMaxLines(7);
            input.setGravity(Gravity.TOP | Gravity.START);
        } else input.setSingleLine(true);
        return input;
    }

    private static void watchText(EditText input, Runnable changed) {
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) { changed.run(); }
            @Override public void afterTextChanged(Editable value) {}
        });
    }

    private Spinner optionSpinner(int[] labels, int selected, int description) {
        List<String> names = new ArrayList<>();
        for (int item : labels) names.add(getString(item));
        return boardSpinner(names, selected, description);
    }

    private Spinner boardSpinner(List<?> values, int selected, int description) {
        Spinner spinner = new Spinner(this);
        spinner.setContentDescription(getString(description));
        spinner.setMinimumHeight(dp(44));
        ArrayAdapter<?> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, values);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(selected);
        return spinner;
    }

    private Spinner colorSpinner(int[] colors, int[] labels, int current, int title, int start) {
        List<String> names = new ArrayList<>();
        int selected = 0;
        for (int i = start; i < colors.length; i++) {
            if (colors[i] == current) selected = i - start;
            names.add(getString(labels[i]));
        }
        Spinner colorsList = boardSpinner(names, selected, title);
        ArrayAdapter<String> swatches = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, names) {
            @Override public View getView(int position, View recycled, ViewGroup parent) {
                return swatch(super.getView(position, recycled, parent), position);
            }
            @Override public View getDropDownView(int position, View recycled, ViewGroup parent) {
                return swatch(super.getDropDownView(position, recycled, parent), position);
            }
            private View swatch(View view, int position) {
                TextView text = (TextView) view;
                GradientDrawable mark = new GradientDrawable();
                mark.setColor(colors[position + start]);
                mark.setCornerRadius(dp(3));
                mark.setStroke(dp(1), BORDER);
                mark.setBounds(0, 0, dp(18), dp(18));
                text.setCompoundDrawablesRelative(mark, null, null, null);
                text.setCompoundDrawablePadding(dp(8));
                return text;
            }
        };
        swatches.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        colorsList.setAdapter(swatches);
        colorsList.setSelection(selected);
        return colorsList;
    }

    private CheckBox checkBox(int title, boolean checked) {
        CheckBox view = new CheckBox(this);
        view.setText(title);
        view.setChecked(checked);
        return view;
    }

    private final class BoardFormatting {
        final Spinner sizes, color, alignment, font;
        final CheckBox autoSize;
        int flags;

        BoardFormatting(LinearLayout panel, EditText input, BoardTextStyle original, boolean sticky) {
            flags = original.flags;
            List<Integer> values = new ArrayList<>();
            for (int i = BoardTextStyle.MIN_SIZE; i <= BoardTextStyle.MAX_SIZE; i++) values.add(i);
            sizes = boardSpinner(values, original.size - BoardTextStyle.MIN_SIZE, R.string.text_size);
            color = colorSpinner(PEN_COLORS, PEN_COLOR_NAMES, original.color, R.string.board_text_color, 0);
            alignment = optionSpinner(new int[]{R.string.board_align_left, R.string.board_align_center, R.string.board_align_right},
                    original.alignment.ordinal(), R.string.board_text_align);
            font = optionSpinner(new int[]{R.string.board_font_default, R.string.board_font_serif, R.string.board_font_mono},
                    original.font.ordinal(), R.string.board_text_font);
            autoSize = checkBox(R.string.board_auto_text, original.has(BoardTextStyle.AUTO_SIZE));
            LinearLayout first = row(0);
            first.addView(label(getString(R.string.text_size), 14));
            first.addView(sizes);
            panel.addView(first);
            LinearLayout weights = row(0);
            panel.addView(weights);
            int[] options = {BoardTextStyle.BOLD, BoardTextStyle.ITALIC, BoardTextStyle.UNDERLINE, BoardTextStyle.STRIKETHROUGH};
            int[] names = {R.string.text_bold, R.string.text_italic, R.string.text_underline, R.string.board_strike};
            String[] marks = {"B", "I", "U", "S"};
            Runnable preview = () -> {
                BoardTextStyle style = value();
                applyTextFormat(input, style);
                input.setTextColor(style.color);
                input.setGravity(Gravity.TOP | (style.alignment == BoardTextStyle.Alignment.CENTER
                        ? Gravity.CENTER_HORIZONTAL : style.alignment == BoardTextStyle.Alignment.RIGHT
                            ? Gravity.RIGHT : Gravity.LEFT));
            };
            for (int i = 0; i < options.length; i++) {
                int option = options[i];
                TextView button = action(marks[i], names[i], () -> {});
                applyTextFormat(button, new BoardTextStyle(18, option));
                setFormatSelected(button, original.has(option));
                button.setOnClickListener(view -> {
                    flags ^= option;
                    setFormatSelected(button, (flags & option) != 0);
                    preview.run();
                });
                weights.addView(button, new LinearLayout.LayoutParams(0, dp(46), 1f));
            }
            LinearLayout appearance = row(0);
            appearance.addView(font, new LinearLayout.LayoutParams(0, -2, 1));
            appearance.addView(alignment, new LinearLayout.LayoutParams(0, -2, 1));
            panel.addView(appearance);
            panel.addView(color, new LinearLayout.LayoutParams(-1, -2));
            if (sticky) panel.addView(autoSize);
            AdapterView.OnItemSelectedListener update = new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                    preview.run();
                }
                @Override public void onNothingSelected(AdapterView<?> parent) {}
            };
            sizes.setOnItemSelectedListener(update);
            color.setOnItemSelectedListener(update);
            alignment.setOnItemSelectedListener(update);
            font.setOnItemSelectedListener(update);
            preview.run();
        }

        BoardTextStyle value() {
            int activeFlags = (flags & ~BoardTextStyle.AUTO_SIZE) | (autoSize.isChecked() ? BoardTextStyle.AUTO_SIZE : 0);
            return new BoardTextStyle((Integer) sizes.getSelectedItem(), activeFlags,
                    PEN_COLORS[color.getSelectedItemPosition()], BoardTextStyle.Alignment.values()[alignment.getSelectedItemPosition()],
                    BoardTextStyle.Font.values()[font.getSelectedItemPosition()]);
        }
    }

    private void showTextEditor(BoardItem existing, BoardItem.Kind kind, PointF position) {
        boolean sticky = kind == BoardItem.Kind.STICKY;
        boolean note = kind == BoardItem.Kind.NOTE;
        int title = sticky ? R.string.board_sticky : kind == BoardItem.Kind.TEXT ? R.string.board_text
                : note ? (existing == null ? R.string.add_note : R.string.edit_note) : R.string.edit_label;
        LinearLayout panel = editorPanel();
        EditText input = boardField(note || sticky ? R.string.note_hint : R.string.label_hint,
                existing == null ? "" : existing.text, true, existing == null ? 6000 : Math.max(6000, existing.text.length()));
        panel.addView(input, new LinearLayout.LayoutParams(-1, -2));
        if (kind == BoardItem.Kind.TEXT) {
            LinearLayout lists = row(0);
            lists.addView(action("•", R.string.board_bullets, () -> prefixLines(input, false)));
            lists.addView(action("1.", R.string.board_numbered, () -> prefixLines(input, true)));
            panel.addView(lists);
        }
        BoardTextStyle original = existing == null ? BoardItem.defaultTextStyle(kind) : existing.textStyle;
        BoardFormatting formatting = new BoardFormatting(panel, input, original, sticky);
        Spinner fill = sticky ? colorSpinner(FILL_COLORS, FILL_COLOR_NAMES,
                existing == null ? FILL_COLORS[6] : existing.fillColor, R.string.fill_color, 1) : null;
        CheckBox rectangular = sticky ? checkBox(R.string.board_rectangular, existing != null
                && existing.endX > existing.endY * 1.2f) : null;
        if (sticky) {
            panel.addView(fill);
            panel.addView(rectangular);
        }
        showEditor(title, panel, input, () -> {
            String text = input.getText().toString();
            if (existing == null && text.trim().isEmpty()) return false;
            BoardTextStyle style = formatting.value();
            if (existing != null && sticky) {
                boolean oldWide = existing.endX > existing.endY * 1.2f;
                BoardItem updated = existing.withText(text, style).withFill(FILL_COLORS[fill.getSelectedItemPosition() + 1]);
                if (rectangular.isChecked() != oldWide) updated = updated.withStickyShape(rectangular.isChecked());
                board.updateItem(existing, updated);
            } else if (existing != null) {
                board.editLabel(existing, text, style);
            } else if (sticky) {
                board.addSticky(text, style, FILL_COLORS[fill.getSelectedItemPosition() + 1], rectangular.isChecked(), position);
            } else if (kind == BoardItem.Kind.TEXT) {
                board.addText(text, style, position);
            } else {
                chooseTool(BoardView.Tool.SELECT);
                board.addNote(text.trim(), style);
            }
            return true;
        });
    }

    private static void prefixLines(EditText input, boolean numbered) {
        Editable value = input.getText();
        int a = Math.min(input.getSelectionStart(), input.getSelectionEnd());
        int b = Math.max(input.getSelectionStart(), input.getSelectionEnd());
        if (a < 0) a = b = value.length();
        while (a > 0 && value.charAt(a - 1) != '\n') a--;
        while (b < value.length() && value.charAt(b) != '\n') b++;
        String[] lines = value.subSequence(a, b).toString().split("\\n", -1);
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) text.append('\n');
            text.append(numbered ? (i + 1) + ". " : "• ");
            text.append(lines[i].replaceFirst("^(?:• |[0-9]+\\. )", ""));
        }
        value.replace(a, b, text);
        input.setSelection(Math.min(a + text.length(), value.length()));
    }

    private void showBulkStickies() {
        LinearLayout panel = editorPanel();
        EditText lines = boardField(R.string.board_bulk_hint, "", true, 25000);
        panel.addView(lines);
        Spinner fill = colorSpinner(FILL_COLORS, FILL_COLOR_NAMES, FILL_COLORS[6], R.string.fill_color, 1);
        panel.addView(fill);
        CheckBox rectangular = checkBox(R.string.board_rectangular, false);
        panel.addView(rectangular);
        showEditor(R.string.board_bulk_stickies, panel, lines, () -> {
            List<String> notes = new ArrayList<>();
            for (String line : lines.getText().toString().split("\\R")) {
                if (!line.trim().isEmpty()) notes.add(line.trim());
            }
            if (notes.isEmpty()) return false;
            int color = FILL_COLORS[fill.getSelectedItemPosition() + 1];
            boolean wide = rectangular.isChecked();
            placeOnBoard(point -> {
                List<BoardItem> items = new ArrayList<>();
                BoardTextStyle style = BoardItem.defaultTextStyle(BoardItem.Kind.STICKY);
                int columns = Math.min(5, notes.size());
                float step = wide ? 238 : 166;
                for (int i = 0; i < notes.size(); i++) {
                    items.add(BoardItem.sticky(point.x + i % columns * step, point.y + i / columns * 166,
                            notes.get(i), style, color, wide));
                }
                board.appendItems(items);
            });
            return true;
        });
    }

    private void showCard(BoardItem existing, PointF position) {
        LinearLayout panel = editorPanel();
        BoardCardDetails details = existing == null ? BoardCardDetails.EMPTY : existing.cardDetails;
        EditText title = boardField(R.string.board_card_title, existing == null ? "" : existing.title, false, 180);
        EditText description = boardField(R.string.board_description, existing == null ? "" : existing.text, true, 6000);
        panel.addView(title);
        panel.addView(description);
        Spinner status = optionSpinner(new int[]{R.string.board_card_none, R.string.board_card_todo,
                R.string.board_card_in_progress, R.string.board_card_done}, details.status.ordinal(), R.string.board_card_status);
        panel.addView(status);
        EditText tags = boardField(R.string.board_card_tags, details.tags, false, 250);
        EditText link = boardField(R.string.board_card_link, details.link, false, 512);
        EditText startDate = boardField(R.string.board_card_start, details.startDate, false, 24);
        EditText dueDate = boardField(R.string.board_card_due, details.dueDate, false, 24);
        panel.addView(tags);
        panel.addView(link);
        panel.addView(startDate);
        panel.addView(dueDate);
        BoardTextStyle original = existing == null ? BoardItem.defaultTextStyle(BoardItem.Kind.CARD) : existing.textStyle;
        Spinner fill = colorSpinner(FILL_COLORS, FILL_COLOR_NAMES, existing == null ? Color.WHITE : existing.fillColor,
                R.string.fill_color, 1);
        panel.addView(fill);
        BoardFormatting formatting = new BoardFormatting(panel, description, original, false);
        showEditor(R.string.board_card, panel, title, () -> {
            String headline = title.getText().toString().trim();
            if (headline.isEmpty()) {
                title.setError(getString(R.string.board_card_title));
                return false;
            }
            String body = description.getText().toString();
            BoardTextStyle style = formatting.value();
            int color = FILL_COLORS[fill.getSelectedItemPosition() + 1];
            BoardCardDetails changed = new BoardCardDetails(BoardCardDetails.Status.values()[status.getSelectedItemPosition()],
                    tags.getText().toString().trim(), link.getText().toString().trim(),
                    startDate.getText().toString().trim(), dueDate.getText().toString().trim());
            if (existing == null) {
                BoardItem card = BoardItem.card(position.x, position.y, headline, body, style, color)
                        .withCard(headline, body, style, changed);
                RectF bounds = new RectF();
                card.bounds(bounds);
                board.appendItems(Collections.singletonList(card.moved(-bounds.width() / 2f, -bounds.height() / 2f)));
            } else {
                board.updateItem(existing, existing.withCard(headline, body, style, changed).withFill(color));
            }
            return true;
        });
    }

    private void showEditor(int title, LinearLayout panel, EditText input, java.util.function.BooleanSupplier save) {
        ScrollView scroll = new ScrollView(this);
        scroll.addView(panel);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(title).setView(scroll)
                .setNegativeButton(R.string.cancel, null).setPositiveButton(R.string.save, null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (save.getAsBoolean()) dialog.dismiss();
        }));
        input.requestFocus();
        input.setSelection(input.length());
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        dialog.show();
    }

    private void applyTextFormat(TextView view, BoardTextStyle format) {
        view.setTextSize(format.size);
        view.setTypeface(format.typeface());
        int flags = view.getPaintFlags() & ~(Paint.UNDERLINE_TEXT_FLAG | Paint.STRIKE_THRU_TEXT_FLAG);
        if (format.has(BoardTextStyle.UNDERLINE)) flags |= Paint.UNDERLINE_TEXT_FLAG;
        if (format.has(BoardTextStyle.STRIKETHROUGH)) flags |= Paint.STRIKE_THRU_TEXT_FLAG;
        view.setPaintFlags(flags);
    }

    private void setFormatSelected(TextView button, boolean selected) {
        button.setSelected(selected);
        button.setTextColor(selected ? Color.WHITE : DARK);
        button.setBackground(background(selected, true));
    }

    private static boolean isAttachment(BoardItem item) {
        return item.isAttachment();
    }

    private Bitmap boardThumbnail(BoardItem item) {
        if (!isAttachment(item)) return thumbnails.get(item);
        Bitmap cached = attachments.peek(item);
        if (cached != null) return cached;
        String key = item.text + ":" + item.attachmentPage;
        if (requestedPreviews.add(key)) {
            MEDIA.execute(() -> {
                try {
                    attachments.load(item);
                    runOnUiThread(() -> {
                        requestedPreviews.remove(key);
                        if (board != null) board.invalidate();
                        if (presentationPreview != null) presentationPreview.invalidate();
                    });
                } catch (IOException error) {
                    android.util.Log.w("Inkboard", "Could not render attachment", error);
                }
            });
        }
        return null;
    }

    private void showAttachmentActions(BoardItem item) {
        if (item.kind == BoardItem.Kind.IMAGE) {
            chooseAction(R.string.board_image, new int[]{R.string.board_open_attachment, R.string.board_crop},
                    new Runnable[]{() -> openAttachmentPreview(item), () -> cropAttachment(item)});
        } else {
            openAttachmentPreview(item);
        }
    }

    private void openAttachmentPreview(BoardItem item) {
        BoardView target = board;
        MEDIA.execute(() -> {
            try {
                int pages = item.kind == BoardItem.Kind.PDF ? attachments.pages(item) : 1;
                Bitmap image = attachments.load(item);
                runOnUiThread(() -> {
                    if (board == target && !isDestroyed() && !isFinishing()) {
                        showAttachmentPreview(item, pages, image);
                    }
                });
            } catch (IOException failure) {
                runOnUiThread(() -> attachmentFailure());
            }
        });
    }

    private void showAttachmentPreview(BoardItem item, int pageCount, Bitmap bitmap) {
        BoardView target = board;
        LinearLayout panel = editorPanel();
        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setContentDescription(item.title);
        image.setImageBitmap(bitmap);
        panel.addView(image, new LinearLayout.LayoutParams(-1, dp(370)));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(item.title).setView(panel)
                .setPositiveButton(R.string.board_close, null).create();
        if (pageCount > 1) {
            int[] page = {item.attachmentPage};
            TextView counter = label("", 14);
            counter.setGravity(Gravity.CENTER);
            ImageButton previous = icon(R.drawable.ic_back, R.string.board_previous_page, () -> {});
            ImageButton next = icon(R.drawable.ic_arrow, R.string.board_next_page, () -> {});
            LinearLayout navigation = row(0);
            navigation.addView(previous);
            navigation.addView(counter, new LinearLayout.LayoutParams(0, -2, 1));
            navigation.addView(next);
            panel.addView(navigation);
            Runnable update = () -> {
                counter.setText(getString(R.string.board_pdf_page, page[0] + 1, pageCount));
                enable(previous, page[0] > 0);
                enable(next, page[0] < pageCount - 1);
            };
            java.util.function.IntConsumer flip = offset -> {
                int destination = page[0] + offset;
                if (destination < 0 || destination >= pageCount) return;
                enable(previous, false);
                enable(next, false);
                BoardItem replacement = item.withAttachmentPage(destination);
                MEDIA.execute(() -> {
                    try {
                        Bitmap resolved = attachments.load(replacement);
                        runOnUiThread(() -> {
                            if (!dialog.isShowing() || board != target) return;
                            image.setImageBitmap(resolved);
                            page[0] = destination;
                            update.run();
                        });
                    } catch (IOException failure) {
                        runOnUiThread(() -> {
                            if (!dialog.isShowing()) return;
                            attachmentFailure();
                            update.run();
                        });
                    }
                });
            };
            previous.setOnClickListener(v -> flip.accept(-1));
            next.setOnClickListener(v -> flip.accept(1));
            update.run();
            dialog.setOnDismissListener(ignored -> {
                if (board == target && page[0] != item.attachmentPage) {
                    board.updateItem(item, item.withAttachmentPage(page[0]));
                }
            });
        }
        dialog.show();
    }

    private void cropAttachment(BoardItem item) {
        BoardView target = board;
        LinearLayout panel = editorPanel();
        int[] labels = {R.string.board_crop_left, R.string.board_crop_top, R.string.board_crop_right,
                R.string.board_crop_bottom};
        List<EditText> fields = new ArrayList<>();
        for (int label : labels) {
            panel.addView(label(getString(label), 14));
            EditText field = boardField(label, "0", false, 2);
            field.setInputType(InputType.TYPE_CLASS_NUMBER);
            fields.add(field);
            panel.addView(field);
        }
        showEditor(R.string.board_crop, panel, fields.get(0), () -> {
            int[] edges = new int[4];
            for (int i = 0; i < fields.size(); i++) {
                String value = fields.get(i).getText().toString();
                try {
                    edges[i] = value.isEmpty() ? 0 : Integer.parseInt(value);
                } catch (NumberFormatException invalid) {
                    fields.get(i).setError(getString(R.string.board_crop_invalid));
                    return false;
                }
            }
            if (edges[0] + edges[2] >= 100 || edges[1] + edges[3] >= 100) {
                fields.get(0).setError(getString(R.string.board_crop_invalid));
                return false;
            }
            if (edges[0] + edges[1] + edges[2] + edges[3] == 0) return true;
            MEDIA.execute(() -> {
                try {
                    String reference = attachments.crop(item, edges[0], edges[1], edges[2], edges[3]);
                    Bitmap cropped = attachments.load(item.withAttachmentReference(reference));
                    RectF bounds = new RectF();
                    item.alignmentBounds(bounds);
                    float ratio = bounds.width() * (100 - edges[0] - edges[2]) / 100f;
                    float height = ratio * cropped.getHeight() / cropped.getWidth();
                    BoardItem replacement = item.withAttachmentReference(reference).resized(bounds.left, bounds.top, ratio, height);
                    runOnUiThread(() -> {
                        if (board == target && !isDestroyed()) board.updateItem(item, replacement);
                    });
                } catch (IOException failure) {
                    runOnUiThread(() -> attachmentFailure());
                }
            });
            return true;
        });
    }

    private void attachmentFailure() {
        if (board != null && !isDestroyed()) {
            Toast.makeText(this, R.string.board_attachment_failed, Toast.LENGTH_LONG).show();
        }
    }

    private void chooseBoardExport(BoardItem onlyFrame) {
        BoardExport.Format[] formats = BoardExport.Format.values();
        int[] titles = {R.string.board_export_png, R.string.board_export_pdf, R.string.board_export_csv};
        Runnable[] actions = new Runnable[formats.length];
        for (int i = 0; i < formats.length; i++) {
            BoardExport.Format format = formats[i];
            actions[i] = () -> {
                boardExportFormat = format;
                boardExportFrame = onlyFrame == null ? null : onlyFrame.id;
                Intent destination = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(format.mime)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .putExtra(Intent.EXTRA_TITLE, (onlyFrame == null ? project.name : onlyFrame.text)
                                .replace('/', '_').replace('\\', '_') + format.extension);
                startActivityForResult(destination, EXPORT_BOARD);
            };
        }
        chooseAction(onlyFrame == null ? R.string.board_export : R.string.board_export_frame, titles, actions);
    }

    private void finishBoardExport(Uri destination) {
        BoardExport.Format format = boardExportFormat;
        String frameId = boardExportFrame;
        boardExportFormat = null;
        boardExportFrame = null;
        pendingBoardExportDestination = null;
        if (destination == null || format == null || board == null) return;
        BoardExport.Scene scene = board.exportScene();
        Map<String, Bitmap> documents = new HashMap<>();
        if (format != BoardExport.Format.CSV) {
            for (BoardExport.Element element : scene.elements) {
                BoardItem item = element.item;
                if (item.kind == BoardItem.Kind.MARKDOWN) {
                    Bitmap preview = thumbnails.get(item);
                    if (preview != null) documents.put(item.id, preview);
                }
            }
        }
        STORAGE.execute(() -> {
            boolean written = false;
            try (BoardExport.Content data = BoardExport.prepare(scene, format, frameId,
                    item -> item.isAttachment() ? attachments.load(item) : documents.get(item.id))) {
                try (OutputStream output = getContentResolver().openOutputStream(destination, "w")) {
                    if (output == null) throw new IOException("Missing export target");
                    data.write(output);
                }
                written = true;
            } catch (IOException | RuntimeException error) {
                android.util.Log.w("Inkboard", "Could not write board export", error);
            }
            boolean result = written;
            runOnUiThread(() -> boardExportMessage(result));
        });
    }

    private void boardExportMessage(boolean saved) {
        if (!isDestroyed()) Toast.makeText(this, saved ? R.string.board_export_ok : R.string.board_export_failed,
                saved ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG).show();
    }

    private void pickDocuments() {
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        picker.setType("*/*");
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        picker.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(picker, IMPORT_DOCUMENTS);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == IMPORT_DOCUMENTS && result == RESULT_OK && data != null) {
            List<Uri> files = uris(data.getClipData(), data.getData());
            if (board != null) importDocuments(files, null, null);
            else pendingMarkdown = files;
        } else if (request == EXPORT_BOARD) {
            Uri destination = result == RESULT_OK && data != null ? data.getData() : null;
            if (destination != null && board == null) pendingBoardExportDestination = destination;
            else finishBoardExport(destination);
        } else if (request == EXPORT_DOCUMENT) {
            String source = pendingExport;
            pendingExport = null;
            if (result == RESULT_OK && data != null && data.getData() != null && source != null) {
                exportDocument(data.getData(), source);
            }
        }
    }

    private boolean receiveDrop(DragEvent event) {
        if (board == null || savingOverlay != null) return false;
        if (event.getAction() == DragEvent.ACTION_DRAG_STARTED) {
            return event.getClipDescription() != null
                    && (event.getClipDescription().hasMimeType("text/*")
                    || event.getClipDescription().hasMimeType("application/*")
                    || event.getClipDescription().hasMimeType("image/*"));
        }
        if (event.getAction() == DragEvent.ACTION_DROP) {
            List<Uri> files = uris(event.getClipData(), null);
            if (files.isEmpty()) return false;
            PointF position = board.documentDropPosition(event.getX(), event.getY());
            importDocuments(files, requestDragAndDropPermissions(event), position);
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

    private void importDocuments(List<Uri> files, DragAndDropPermissions permissions, PointF position) {
        BoardView target = board;
        importsInProgress++;
        STORAGE.execute(() -> {
            try {
                for (Uri uri : files) {
                    try {
                        if (!"content".equals(uri.getScheme())) throw new IOException("Invalid source");
                        String name = fileName(uri);
                        String lower = name.toLowerCase(Locale.ROOT);
                        if (BoardItem.isMermaidFile(name) || lower.endsWith(".md")
                                || lower.endsWith(".markdown") || lower.endsWith(".mdown")) {
                            String content = readDocumentSource(uri);
                            runOnUiThread(() -> {
                                if (isDestroyed() || board != target) return;
                                chooseTool(BoardView.Tool.SELECT);
                                board.addDocument(name, content, position);
                            });
                        } else {
                            String mime = getContentResolver().getType(uri);
                            boolean pdf = "application/pdf".equals(mime) || lower.endsWith(".pdf");
                            boolean image = mime != null && mime.startsWith("image/")
                                    || lower.matches(".*\\.(png|jpe?g|gif|webp|bmp|heic|heif|avif)");
                            if (!pdf && !image) throw new IOException("Unsupported document extension");
                            BoardItem attachment = attachments.importFile(getContentResolver(), uri, name, pdf);
                            runOnUiThread(() -> {
                                if (isDestroyed() || board != target) return;
                                chooseTool(BoardView.Tool.SELECT);
                                board.addAttachment(attachment, position);
                            });
                        }
                    } catch (IOException | SecurityException failure) {
                        runOnUiThread(() -> {
                            if (!isDestroyed()) Toast.makeText(this, R.string.board_import_failed, Toast.LENGTH_LONG).show();
                        });
                    }
                }
            } finally {
                runOnUiThread(() -> {
                    importsInProgress--;
                    if (permissions != null) permissions.release();
                });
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

    private String readDocumentSource(Uri uri) throws IOException {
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
        screen.setClickable(true);
        LinearLayout header = row(4);
        header.addView(icon(R.drawable.ic_back, R.string.back_to_board, this::closeDocument));
        TextView title = label(item.title, 16);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(54), 1));
        String modeKey = "document_mode_" + item.id;
        DocumentMode initial = DocumentMode.fromKey(preferences().getString(modeKey, DocumentMode.PREVIEW.key));
        addDocumentModeButtons(header, initial, mode -> {
            preferences().edit().putString(modeKey, mode.key).apply();
            reader.mode(mode.key);
        });
        header.addView(icon(R.drawable.ic_edit_note, R.string.edit_document, () -> {
            closeDocument();
            openDocumentEditor(new DocumentDraft(item.id, item.title, item.text, null, Collections.emptySet()));
        }));
        FrameLayout headerSlot = new FrameLayout(this);
        headerSlot.addView(header, new FrameLayout.LayoutParams(-1, -2));
        header.addView(icon(R.drawable.ic_mermaid, R.string.select_document_diagrams,
                () -> beginDiagramSelection(headerSlot)));
        screen.addView(headerSlot);
        screen.addView(separator());
        reader = new MarkdownWebView(this, false);
        reader.mode(initial.key);
        reader.show(item.text, BoardItem.isMermaidFile(item.title));
        screen.addView(reader, new LinearLayout.LayoutParams(-1, 0, 1));
        documentScreen = screen;
        syncPen();
        // Keep the board viewport and undo history in place under the document.
        frame.addView(screen, new FrameLayout.LayoutParams(-1, -1));
    }

    private void beginDiagramSelection(FrameLayout headerSlot) {
        MarkdownWebView view = reader;
        view.beginDiagramSelection(getString(R.string.default_diagram_name), value -> {
            if (reader != view || diagramSelectionHeader != null) return;
            int count;
            try {
                count = Integer.parseInt(value);
            } catch (NumberFormatException notReady) {
                count = -1;
            }
            if (count <= 0) {
                Toast.makeText(this, count == 0 ? R.string.no_document_diagrams : R.string.diagram_preview_loading,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            LinearLayout controls = row(4);
            controls.addView(icon(R.drawable.ic_close, R.string.cancel, this::cancelDiagramSelection));
            TextView title = label(getString(R.string.select_document_diagrams), 16);
            title.setSingleLine();
            title.setEllipsize(TextUtils.TruncateAt.END);
            controls.addView(title, new LinearLayout.LayoutParams(0, dp(54), 1));
            controls.addView(icon(R.drawable.ic_select_rect, R.string.select_all_diagrams, view::selectAllDiagrams));
            controls.addView(icon(R.drawable.ic_change_shape, R.string.restore_native_diagrams,
                    () -> addSelectedDiagrams(true)));
            controls.addView(icon(R.drawable.ic_apply, R.string.add_selected_diagrams,
                    () -> addSelectedDiagrams(false)));
            diagramSelectionHeader = controls;
            headerSlot.getChildAt(0).setVisibility(View.GONE);
            headerSlot.addView(controls, new FrameLayout.LayoutParams(-1, -2));
        });
    }

    private void cancelDiagramSelection() {
        FrameLayout headerSlot = (FrameLayout) diagramSelectionHeader.getParent();
        headerSlot.removeView(diagramSelectionHeader);
        diagramSelectionHeader = null;
        headerSlot.getChildAt(0).setVisibility(View.VISIBLE);
        reader.endDiagramSelection();
    }

    private void addSelectedDiagrams(boolean nativeElements) {
        if (diagramConversion != null) return;
        if (nativeElements) {
            diagramConversion = new DiagramConversion();
            diagramConversion.start();
            return;
        }
        MarkdownWebView view = reader;
        View controls = diagramSelectionHeader;
        BoardItem document = openedDocument;
        view.selectedDiagrams(false, value -> {
            if (reader != view || diagramSelectionHeader != controls || openedDocument != document) return;
            List<BoardItem> cards = new ArrayList<>();
            try {
                if (value == null) throw new JSONException("No selection available");
                JSONArray selected = new JSONArray(value);
                int dot = document.title.lastIndexOf('.');
                String baseName = dot > 0 ? document.title.substring(0, dot) : document.title;
                int previousNumber = 0;
                long bytes = 0;
                for (int i = 0; i < selected.length(); i++) {
                    JSONObject diagram = selected.getJSONObject(i);
                    int number = diagram.getInt("number");
                    String source = diagram.getString("source");
                    bytes += source.getBytes(StandardCharsets.UTF_8).length;
                    if (number <= previousNumber || bytes > MAX_MARKDOWN_BYTES) {
                        throw new JSONException("Invalid diagram selection");
                    }
                    String title = getString(R.string.extracted_diagram_name, baseName, number) + ".mmd";
                    cards.add(BoardItem.markdown(0, 0, title, source));
                    previousNumber = number;
                }
            } catch (JSONException | IllegalArgumentException invalid) {
                Toast.makeText(this, R.string.add_diagrams_failed, Toast.LENGTH_LONG).show();
                return;
            }
            if (cards.isEmpty()) {
                Toast.makeText(this, R.string.select_diagrams_first, Toast.LENGTH_SHORT).show();
                return;
            }
            closeDocument();
            chooseTool(BoardView.Tool.SELECT);
            board.addDiagramCards(document, cards);
        });
    }

    private final class DiagramConversion {
        // Keep escaped chunks well below the WebView's IPC transaction size.
        private static final int CHUNK_LENGTH = 32 * 1024;
        private final MarkdownWebView view = reader;
        private final BoardView target = board;
        private final BoardItem document = openedDocument;
        private final List<BoardClipboard> diagrams = new ArrayList<>();
        private AlertDialog dialog;
        private TextView message;
        private int count;
        private int previousNumber;
        private long bytes;
        private java.util.concurrent.Future<?> work;

        void start() {
            LinearLayout status = row(12);
            status.setPadding(dp(24), dp(12), dp(24), dp(8));
            ProgressBar indicator = new ProgressBar(MainActivity.this);
            indicator.setIndeterminateTintList(ColorStateList.valueOf(DARK));
            status.addView(indicator, new LinearLayout.LayoutParams(dp(28), dp(28)));
            message = label(getString(R.string.diagram_converting), 16);
            status.addView(message, new LinearLayout.LayoutParams(0, -2, 1));
            dialog = new AlertDialog.Builder(MainActivity.this)
                    .setView(status)
                    .setNegativeButton(R.string.cancel, (button, which) -> stop())
                    .create();
            dialog.setCanceledOnTouchOutside(false);
            dialog.setOnCancelListener(cancelled -> stop());
            dialog.show();
            frame.postOnAnimation(() -> {
                if (active()) view.beginDiagramTransfer(this::started);
            });
        }

        private boolean active() {
            return diagramConversion == this && reader == view && board == target && !isDestroyed();
        }

        private int parseNumber(String value) {
            try {
                return Integer.parseInt(value);
            } catch (NumberFormatException invalid) {
                return -1;
            }
        }

        private void started(String value) {
            if (!active()) return;
            count = parseNumber(value);
            if (count < 1) {
                fail(count == 0 ? R.string.select_diagrams_first : R.string.add_diagrams_failed);
                return;
            }
            prepare(0);
        }

        private void prepare(int index) {
            if (count > 1) message.setText(getString(R.string.diagram_converting_number, index + 1, count));
            view.prepareDiagramTransfer(index, value -> {
                if (!active()) return;
                int length = parseNumber(value);
                if (length <= 0) fail(R.string.add_diagrams_failed);
                else read(index, length, new StringBuilder(Math.min(length, CHUNK_LENGTH)));
            });
        }

        private void read(int index, int total, StringBuilder data) {
            int length = Math.min(CHUNK_LENGTH, total - data.length());
            view.readDiagramTransfer(data.length(), length, chunk -> {
                if (!active()) return;
                if (chunk == null || chunk.length() != length) {
                    fail(R.string.add_diagrams_failed);
                    return;
                }
                data.append(chunk);
                if (data.length() < total) read(index, total, data);
                else work = DIAGRAMS.submit(() -> decode(index, data));
            });
        }

        private void decode(int index, StringBuilder data) {
            try {
                JSONObject diagram = new JSONObject(data.toString());
                int number = diagram.getInt("number");
                String source = diagram.getString("source");
                bytes += source.getBytes(StandardCharsets.UTF_8).length;
                if (number <= previousNumber || bytes > MAX_MARKDOWN_BYTES) {
                    throw new JSONException("Invalid diagram selection");
                }
                previousNumber = number;
                boolean inkboardExport = InkboardMermaid.snapshotLines(source).find();
                BoardClipboard restored = inkboardExport ? InkboardMermaid.decode(source) : null;
                if (restored == null) restored = MermaidNativeImport.flowchart(diagram.optJSONObject("flowchart"));
                if (restored == null) restored = MermaidNativeImport.drawing(diagram.optJSONObject("drawing"));
                if (restored == null) {
                    int error = inkboardExport ? R.string.native_diagram_unavailable
                            : R.string.native_diagram_features_unavailable;
                    runOnUiThread(() -> fail(error, number));
                    return;
                }
                diagrams.add(restored);
                runOnUiThread(() -> {
                    if (!active()) return;
                    if (index + 1 < count) prepare(index + 1);
                    else place();
                });
            } catch (JSONException | IllegalArgumentException invalid) {
                runOnUiThread(() -> fail(R.string.add_diagrams_failed));
            }
        }

        private void place() {
            message.setText(R.string.diagram_inserting);
            BoardView.DiagramPlacement placement = target.diagramPlacement(document);
            work = DIAGRAMS.submit(() -> {
                try {
                    placement.prepare(diagrams);
                } catch (RuntimeException failure) {
                    android.util.Log.e("Inkboard", "Could not place Mermaid diagrams", failure);
                    runOnUiThread(() -> fail(R.string.add_diagrams_failed));
                    return;
                }
                runOnUiThread(() -> {
                    if (!active()) return;
                    chooseTool(BoardView.Tool.SELECT);
                    target.addNativeDiagrams(placement);
                    stop();
                    closeDocument();
                    Toast.makeText(MainActivity.this, R.string.diagram_conversion_done, Toast.LENGTH_SHORT).show();
                });
            });
        }

        private void fail(int error, Object... args) {
            if (!active()) return;
            stop();
            Toast.makeText(MainActivity.this, getString(error, args), Toast.LENGTH_LONG).show();
        }

        void stop() {
            if (diagramConversion != this) return;
            diagramConversion = null;
            if (work != null) work.cancel(true);
            view.endDiagramTransfer();
            dialog.dismiss();
        }
    }

    private void addDocumentModeButtons(LinearLayout header, DocumentMode initial, Consumer<DocumentMode> changeMode) {
        EnumMap<DocumentMode, ImageButton> buttons = new EnumMap<>(DocumentMode.class);
        for (DocumentMode mode : DocumentMode.values()) {
            ImageButton button = icon(mode.icon, mode.label, () -> {
                if (buttons.get(mode).isSelected()) return;
                changeMode.accept(mode);
                buttons.forEach((key, control) -> setIconSelected(control, key == mode));
            });
            setIconSelected(button, mode == initial);
            buttons.put(mode, button);
            header.addView(button);
        }
    }

    private void chooseDiagramFormat(String selection, PointF position, Set<String> replacementTargets) {
        boolean converting = selection != null;
        new AlertDialog.Builder(this)
                .setTitle(converting ? R.string.selection_to_mermaid : R.string.new_diagram)
                .setItems(new String[]{getString(R.string.mermaid_file), getString(R.string.markdown_diagram_file)},
                        (dialog, which) -> {
                            String extension = which == 0 ? ".mmd" : ".md";
                            String title = getString(R.string.default_diagram_name) + extension;
                            Consumer<String> open = code -> {
                                String source = which == 0 ? code : "```mermaid\n" + code + "```\n";
                                openDocumentEditor(new DocumentDraft(null, title, source, position, replacementTargets));
                            };
                            if (converting) open.accept(selection);
                            else MermaidTemplates.choose(this, open);
                        })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void openDocumentEditor(DocumentDraft next) {
        draft = next;
        boolean sideBySide = getResources().getConfiguration().screenWidthDp >= 600;
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(sideBySide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        body.setBaselineAligned(false);
        FrameLayout previewPane = new FrameLayout(this);
        View divider = new View(this);
        divider.setBackgroundColor(BORDER);
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(Color.WHITE);
        screen.setClickable(true);
        LinearLayout header = row(4);
        header.addView(icon(R.drawable.ic_back, R.string.back_to_board, this::leaveDocumentEditor));
        boolean diagram = BoardItem.isMermaidFile(next.extension) || next.source.contains("```mermaid");
        TextView title = label(getString(diagram ? R.string.diagram_editor : R.string.board_doc_editor), 16);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(54), 1));
        addDocumentModeButtons(header, next.mode, mode -> setEditorMode(mode, previewPane, divider));
        header.addView(icon(R.drawable.ic_export, R.string.export_document, this::showDocumentExportOptions));
        int saveTitle = next.position == null ? R.string.save_to_board : R.string.save_diagram_copy;
        header.addView(icon(R.drawable.ic_save, saveTitle, () -> saveDocument(false)));
        screen.addView(header);
        screen.addView(separator());

        LinearLayout file = row(16);
        documentName = new EditText(this);
        documentName.setSingleLine();
        documentName.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        documentName.setHint(R.string.file_name);
        documentName.setContentDescription(getString(R.string.file_name));
        documentName.setText(next.name);
        file.addView(documentName, new LinearLayout.LayoutParams(0, -2, 1));
        file.addView(label(next.extension, 15));
        screen.addView(file);
        screen.addView(separator());

        documentSource = new SourceEditText(this);
        documentSource.setGravity(Gravity.TOP | Gravity.START);
        documentSource.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        documentSource.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        documentSource.setHorizontallyScrolling(false);
        documentSource.setTypeface(Typeface.MONOSPACE);
        documentSource.setTextSize(16);
        documentSource.setPadding(dp(16), dp(12), dp(16), dp(16));
        documentSource.setBackgroundColor(Color.WHITE);
        documentSource.setTextColor(DARK);
        documentSource.setContentDescription(getString(R.string.document_source));
        documentSource.setText(next.source);
        documentSource.collapseBoardData(getString(R.string.native_diagram_metadata_line));
        documentSource.setSelection(next.source.length());
        if (!diagram) {
            LinearLayout formatting = row(8);
            formatting.addView(action("H", R.string.board_doc_heading, () -> insertMarkdown("# ", "", true)));
            formatting.addView(action("B", R.string.text_bold, () -> insertMarkdown("**", "**", false)));
            formatting.addView(action("I", R.string.text_italic, () -> insertMarkdown("*", "*", false)));
            formatting.addView(action("•", R.string.board_bullets, () -> insertMarkdown("- ", "", true)));
            formatting.addView(action("1.", R.string.board_numbered, () -> insertMarkdown("1. ", "", true)));
            formatting.addView(icon(R.drawable.ic_line, R.string.board_card_link,
                    () -> insertMarkdown("[", "](https://)", false)));
            screen.addView(formatting);
            screen.addView(separator());
        }
        documentSource.onLineSelected(line -> {
            if (draft == next && draft.mode == DocumentMode.SPLIT
                    && reader != null && reader.shows(documentSource.getText())) {
                reader.highlightSourceLine(line);
            }
        });
        int paneWidth = sideBySide ? 0 : -1;
        int paneHeight = sideBySide ? -1 : 0;
        body.addView(documentSource, new LinearLayout.LayoutParams(paneWidth, paneHeight, 1));
        body.addView(divider, sideBySide ? new LinearLayout.LayoutParams(dp(1), -1)
                : new LinearLayout.LayoutParams(-1, dp(1)));
        body.addView(previewPane, new LinearLayout.LayoutParams(paneWidth, paneHeight, 1));
        documentSource.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}

            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {}

            @Override public void afterTextChanged(Editable text) {
                if (draft == next && next.mode != DocumentMode.SOURCE) {
                    documentSource.removeCallbacks(refreshEditorPreview);
                    documentSource.postDelayed(refreshEditorPreview, EDITOR_PREVIEW_DELAY_MS);
                }
            }
        });
        screen.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        screen.setFocusableInTouchMode(true);
        documentScreen = screen;
        previousEditorSoftInputMode = getWindow().getAttributes().softInputMode;
        getWindow().setSoftInputMode((previousEditorSoftInputMode & ~WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST)
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        syncPen();
        frame.addView(screen, new FrameLayout.LayoutParams(-1, -1));
        screen.requestFocus();
        setEditorMode(next.mode, previewPane, divider);
    }

    private void setEditorMode(DocumentMode mode, FrameLayout previewPane, View divider) {
        draft.mode = mode;
        documentSource.removeCallbacks(refreshEditorPreview);
        if (mode == DocumentMode.PREVIEW) hideDocumentKeyboard();
        boolean showPreview = mode != DocumentMode.SOURCE;
        documentSource.setVisibility(mode == DocumentMode.PREVIEW ? View.GONE : View.VISIBLE);
        previewPane.setVisibility(showPreview ? View.VISIBLE : View.GONE);
        divider.setVisibility(mode == DocumentMode.SPLIT ? View.VISIBLE : View.GONE);
        if (!showPreview) return;
        if (reader == null) {
            reader = new MarkdownWebView(this, false, line -> {
                if (draft != null && draft.mode == DocumentMode.SPLIT && reader.shows(documentSource.getText())) {
                    documentSource.jumpToLine(line);
                }
            });
            previewPane.addView(reader, new FrameLayout.LayoutParams(-1, -1));
        }
        renderEditorPreview();
    }

    private void insertMarkdown(String prefix, String suffix, boolean startOfLine) {
        if (documentSource.getVisibility() != View.VISIBLE) return;
        Editable source = documentSource.getText();
        int start = Math.max(0, Math.min(documentSource.getSelectionStart(), documentSource.getSelectionEnd()));
        int end = Math.max(start, Math.max(documentSource.getSelectionStart(), documentSource.getSelectionEnd()));
        if (startOfLine) while (start > 0 && source.charAt(start - 1) != '\n') start--;
        source.insert(end, suffix);
        source.insert(start, prefix);
        documentSource.requestFocus();
        documentSource.setSelection(end + prefix.length());
    }

    private void renderEditorPreview() {
        if (draft == null || draft.mode == DocumentMode.SOURCE || reader == null) return;
        String source = documentContent(false);
        if (source == null) {
            reader.show(getString(R.string.document_too_large), false);
        } else if (reader.shows(source)) {
            reader.highlightSourceLine(documentSource.activeLine());
        } else {
            reader.show(source, BoardItem.isMermaidFile(draft.extension), documentSource.activeLine());
        }
    }

    private void hideDocumentKeyboard() {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(documentScreen.getWindowToken(), 0);
        documentScreen.requestFocus();
    }

    private String documentFileName() {
        String name = documentName.getText().toString().trim();
        if (name.isEmpty() || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0) {
            documentName.setError(getString(R.string.invalid_file_name));
            documentName.requestFocus();
            return null;
        }
        return name.toLowerCase(Locale.ROOT).endsWith(draft.extension.toLowerCase(Locale.ROOT))
                ? name : name + draft.extension;
    }

    private String documentContent(boolean forStorage) {
        String content = documentSource.getText().toString();
        if (content.getBytes(StandardCharsets.UTF_8).length <= MAX_MARKDOWN_BYTES) return content;
        if (forStorage) Toast.makeText(this, R.string.document_too_large, Toast.LENGTH_LONG).show();
        return null;
    }

    private void saveDocument(boolean replaceSelection) {
        String name = documentFileName();
        String source = documentContent(true);
        if (name == null || source == null) return;
        String id = draft.id;
        PointF position = draft.position;
        if (replaceSelection) {
            if (!board.replaceWithMermaid(draft.replacementTargets, name, source)) {
                Toast.makeText(this, R.string.replace_selection_failed, Toast.LENGTH_LONG).show();
                return;
            }
            hideDocumentKeyboard();
            closeDocument();
            return;
        }
        hideDocumentKeyboard();
        closeDocument();
        if (id == null) {
            chooseTool(BoardView.Tool.SELECT);
            board.addDocument(name, source, position, position != null);
        } else {
            board.editDocument(id, name, source);
        }
    }

    private void showDocumentExportOptions() {
        if (draft.position == null) {
            pickDocumentDestination();
            return;
        }
        List<String> labels = new ArrayList<>();
        List<Runnable> commands = new ArrayList<>();
        labels.add(getString(R.string.save_diagram_copy));
        commands.add(() -> saveDocument(false));
        if (!draft.replacementTargets.isEmpty()) {
            labels.add(getString(R.string.replace_with_mermaid));
            commands.add(() -> saveDocument(true));
        }
        labels.add(getString(R.string.export_document));
        commands.add(this::pickDocumentDestination);
        new AlertDialog.Builder(this).setTitle(R.string.document_export_options)
                .setItems(labels.toArray(new String[0]), (dialog, which) -> commands.get(which).run())
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void pickDocumentDestination() {
        String name = documentFileName();
        String source = documentContent(true);
        if (name == null || source == null) return;
        pendingExport = source;
        Intent picker = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        picker.setType(BoardItem.isMermaidFile(name) ? "application/octet-stream" : "text/markdown");
        picker.putExtra(Intent.EXTRA_TITLE, name);
        hideDocumentKeyboard();
        startActivityForResult(picker, EXPORT_DOCUMENT);
    }

    private void exportDocument(Uri destination, String source) {
        STORAGE.execute(() -> {
            try (OutputStream output = getContentResolver().openOutputStream(destination, "wt")) {
                if (output == null) throw new IOException("No output stream");
                output.write(source.getBytes(StandardCharsets.UTF_8));
            } catch (IOException | SecurityException failure) {
                runOnUiThread(() -> Toast.makeText(this, R.string.document_export_failed, Toast.LENGTH_LONG).show());
                return;
            }
            runOnUiThread(() -> Toast.makeText(this, R.string.document_exported, Toast.LENGTH_SHORT).show());
        });
    }

    private void leaveDocumentEditor() {
        if (draft.initialName.contentEquals(documentName.getText())
                && draft.initialSource.contentEquals(documentSource.getText())) {
            hideDocumentKeyboard();
            closeDocument();
            return;
        }
        new AlertDialog.Builder(this).setTitle(R.string.discard_document_title)
                .setMessage(R.string.discard_document_message).setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.discard, (dialog, which) -> {
                    hideDocumentKeyboard();
                    closeDocument();
                }).show();
    }

    private void closeDocument() {
        if (documentScreen == null) return;
        if (diagramConversion != null) diagramConversion.stop();
        if (documentSource != null) documentSource.removeCallbacks(refreshEditorPreview);
        if (draft != null) getWindow().setSoftInputMode(previousEditorSoftInputMode);
        frame.removeView(documentScreen);
        if (reader != null) {
            ((ViewGroup) reader.getParent()).removeView(reader);
            reader.dispose();
        }
        documentScreen = null;
        diagramSelectionHeader = null;
        reader = null;
        openedDocument = null;
        draft = null;
        documentName = null;
        documentSource = null;
        syncPen();
    }

    @Override
    public void onBackPressed() {
        if (diagramSelectionHeader != null) cancelDiagramSelection();
        else if (draft != null && documentScreen != null) leaveDocumentEditor();
        else if (documentScreen != null) closeDocument();
        else if (board != null || openingProject != null) returnToProjectList();
        else if (!folderId.isEmpty() && projectEntries != null) showParentFolder();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        frame.removeCallbacks(autosave);
        if (sketchDialog != null) sketchDialog.dismiss();
        closeDocument();
        if (thumbnails != null) thumbnails.close();
        super.onDestroy();
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
