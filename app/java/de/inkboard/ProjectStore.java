package de.inkboard;

import android.util.AtomicFile;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

final class ProjectStore {
    static final String LEGACY_ID = "legacy";

    static final class Project {
        final String id, name;
        final long modified;

        Project(String id, String name, long modified) {
            this.id = id;
            this.name = name;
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
            writeName(LEGACY_ID, name);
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
        projects.sort(Comparator.comparingLong((Project project) -> project.modified).reversed()
                .thenComparing(project -> project.name, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(project -> project.id));
        return projects;
    }

    Project find(String id) throws IOException, JSONException {
        if (id == null || !validId(id)) return null;
        File metadata = metadata(id);
        if (!exists(metadata)) return null;
        JSONObject json = new JSONObject(new String(new AtomicFile(metadata).readFully(), StandardCharsets.UTF_8));
        File board = new File(boardDirectory(id), BoardStore.FILE_NAME);
        return new Project(id, json.getString("name"), Math.max(metadata.lastModified(), board.lastModified()));
    }

    Project create(String name) throws IOException, JSONException {
        String id = UUID.randomUUID().toString();
        writeName(id, name);
        return find(id);
    }

    void rename(Project project, String name) throws IOException, JSONException {
        writeName(project.id, name);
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

    private void writeName(String id, String name) throws IOException, JSONException {
        AtomicFile file = new AtomicFile(metadata(id));
        byte[] content = new JSONObject().put("name", name).toString().getBytes(StandardCharsets.UTF_8);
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
