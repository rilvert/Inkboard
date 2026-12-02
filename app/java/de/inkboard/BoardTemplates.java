package de.inkboard;

import android.util.AtomicFile;
import android.util.Log;

import org.json.JSONArray;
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

final class BoardTemplates {
    static final class Entry {
        final String name;
        final List<BoardItem> items;

        Entry(String name, List<BoardItem> items) {
            this.name = name;
            this.items = items;
        }
    }

    private final File directory;

    BoardTemplates(File filesDir) {
        directory = new File(filesDir, "board-templates");
    }

    List<Entry> list() {
        List<Entry> entries = new ArrayList<>();
        File[] files = directory.listFiles(file -> file.isFile() && file.getName().endsWith(".json"));
        if (files == null) return entries;
        for (File file : files) {
            try {
                JSONObject data = new JSONObject(new String(new AtomicFile(file).readFully(), StandardCharsets.UTF_8));
                JSONArray elements = data.getJSONArray("items");
                List<BoardItem> items = new ArrayList<>();
                for (int i = 0; i < elements.length(); i++) items.add(BoardItem.fromJson(elements.getJSONObject(i)));
                if (!items.isEmpty()) entries.add(new Entry(data.getString("name"), items));
            } catch (IOException | JSONException | IllegalArgumentException invalid) {
                Log.w("Inkboard", "Could not read the template", invalid);
            }
        }
        entries.sort(Comparator.comparing(entry -> entry.name, String.CASE_INSENSITIVE_ORDER));
        return entries;
    }

    void save(String name, List<BoardItem> items) throws IOException, JSONException {
        if (items.isEmpty()) throw new IOException("Empty template");
        JSONArray elements = new JSONArray();
        for (BoardItem item : items) elements.put(item.toJson());
        byte[] bytes = new JSONObject().put("name", name).put("items", elements).toString()
                .getBytes(StandardCharsets.UTF_8);
        AtomicFile file = new AtomicFile(new File(directory, UUID.randomUUID() + ".json"));
        FileOutputStream output = file.startWrite();
        try {
            output.write(bytes);
            file.finishWrite(output);
        } catch (IOException | RuntimeException error) {
            file.failWrite(output);
            throw error;
        }
    }
}
