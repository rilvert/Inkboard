package de.inkboard;

import android.util.AtomicFile;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

final class ProjectStore {
    static final String LEGACY_ID = "legacy";

    static final class Project {
        final String id, name, parent;
        final long modified;
        final boolean folder;

        Project(String id, String name, String parent, boolean folder, long modified) {
            this.id = id;
            this.name = name;
            this.parent = parent;
            this.folder = folder;
            this.modified = modified;
        }
    }

    private final File files;
    private final File directory;

    ProjectStore(File files) {
        this.files = files;
        directory = new File(files, "projects");
    }

    void registerLegacy(String name) throws IOException, JSONException {
        File legacy = new File(files, BoardStore.FILE_NAME);
        if (exists(legacy) && !exists(metadata(LEGACY_ID))) {
            write(LEGACY_ID, name, "", false, false);
        }
    }

    List<Project> list() throws IOException {
        List<Project> projects = new ArrayList<>();
        if (!directory.exists()) return projects;
        File[] children = directory.listFiles(File::isDirectory);
        if (children == null) throw new IOException("Could not list projects");
        for (File child : children) {
            try {
                Project project = find(child.getName());
                if (project != null) projects.add(project);
            } catch (IOException | JSONException error) {
                Log.e("Inkboard", "Could not read project " + child.getName(), error);
            }
        }
        projects.sort(Comparator.comparing((Project project) -> !project.folder)
                .thenComparingLong(project -> project.folder ? 0 : -project.modified)
                .thenComparing(project -> project.name, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(project -> project.id));
        return projects;
    }

    Project find(String id) throws IOException, JSONException {
        if (id == null || !validId(id)) return null;
        File metadata = metadata(id);
        if (!exists(metadata)) return null;
        JSONObject json = new JSONObject(new String(new AtomicFile(metadata).readFully(), StandardCharsets.UTF_8));
        if (json.optBoolean("deleted")) return null;
        File board = new File(boardDirectory(id), BoardStore.FILE_NAME);
        return new Project(id, json.getString("name"), json.optString("parent"),
                json.optBoolean("folder"), Math.max(metadata.lastModified(), board.lastModified()));
    }

    Project create(String name) throws IOException, JSONException {
        return create(name, "", false);
    }

    Project create(String name, String parent, boolean folder) throws IOException, JSONException {
        validateParent(null, parent);
        String id = UUID.randomUUID().toString();
        write(id, name, parent, folder, false);
        return find(id);
    }

    void rename(Project project, String name) throws IOException, JSONException {
        write(project.id, name, project.parent, project.folder, false);
    }

    void move(Project project, String parent) throws IOException, JSONException {
        validateParent(project.id, parent);
        write(project.id, project.name, parent, project.folder, false);
    }

    private void validateParent(String id, String parent) throws IOException, JSONException {
        java.util.Set<String> visited = new java.util.HashSet<>();
        while (!parent.isEmpty()) {
            if (parent.equals(id) || !visited.add(parent)) throw new IOException("Folder cycle");
            Project folder = find(parent);
            if (folder == null || !folder.folder) throw new IOException("Folder does not exist");
            parent = folder.parent;
        }
    }

    void delete(Project project) throws IOException, JSONException {
        if (project.folder && list().stream().anyMatch(entry -> entry.parent.equals(project.id))) {
            throw new IOException("Folder is not empty");
        }
        // Commit removal before cleaning up the board, including the legacy board at the storage root.
        write(project.id, "", "", false, true);
        File board = new File(boardDirectory(project.id), BoardStore.FILE_NAME);
        Files.deleteIfExists(new File(board.getPath() + ".bak").toPath());
        Files.deleteIfExists(new File(board.getPath() + ".new").toPath());
        Files.deleteIfExists(board.toPath());
        if (!LEGACY_ID.equals(project.id)) {
            new AtomicFile(metadata(project.id)).delete();
            Files.deleteIfExists(metadata(project.id).getParentFile().toPath());
        }
    }

    BoardStore board(Project project) {
        return new BoardStore(boardDirectory(project.id));
    }

    private File boardDirectory(String id) {
        return LEGACY_ID.equals(id) ? files : new File(directory, id);
    }

    private File metadata(String id) {
        return new File(new File(directory, id), "project.json");
    }

    private static boolean validId(String id) {
        if (LEGACY_ID.equals(id)) return true;
        try {
            return UUID.fromString(id).toString().equals(id);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static boolean exists(File file) {
        return file.exists() || new File(file.getPath() + ".bak").exists();
    }

    private void write(String id, String name, String parent, boolean folder, boolean deleted)
            throws IOException, JSONException {
        AtomicFile file = new AtomicFile(metadata(id));
        JSONObject json = new JSONObject().put("name", name).put("parent", parent).put("folder", folder);
        if (deleted) json.put("deleted", true);
        byte[] content = json.toString().getBytes(StandardCharsets.UTF_8);
        FileOutputStream output = file.startWrite();
        try {
            output.write(content);
            file.finishWrite(output);
        } catch (IOException error) {
            file.failWrite(output);
            throw error;
        }
    }
}
