package de.inkboard;

import android.graphics.Color;
import android.util.AtomicFile;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

final class BoardStore {
    static final String FILE_NAME = "board.json";

    static final class Layer {
        final String id, name;
        final boolean visible, locked;

        Layer(String id, String name, boolean visible, boolean locked) {
            this.id = id;
            this.name = name;
            this.visible = visible;
            this.locked = locked;
        }
    }

    static final class State {
        final List<BoardItem> items;
        final float centerX, centerY, zoom;
        final List<Layer> layers;
        final int backgroundColor;

        State(List<BoardItem> items, float centerX, float centerY, float zoom) {
            this(items, centerX, centerY, zoom, java.util.Collections.emptyList(), Color.WHITE);
        }

        State(List<BoardItem> items, float centerX, float centerY, float zoom, List<Layer> layers) {
            this(items, centerX, centerY, zoom, layers, Color.WHITE);
        }

        State(List<BoardItem> items, float centerX, float centerY, float zoom, List<Layer> layers,
              int backgroundColor) {
            this.items = new ArrayList<>(items);
            this.centerX = centerX;
            this.centerY = centerY;
            this.zoom = zoom;
            this.layers = new ArrayList<>(layers);
            this.backgroundColor = backgroundColor;
        }
    }

    private final AtomicFile file;

    BoardStore(File directory) {
        file = new AtomicFile(new File(directory, FILE_NAME));
    }

    State read() throws IOException, JSONException {
        byte[] bytes;
        try {
            bytes = file.readFully();
        } catch (FileNotFoundException missing) {
            if (file.getBaseFile().exists()) {
                throw missing;
            }
            return new State(new ArrayList<>(), 0, 0, 1);
        }
        JSONObject root = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        JSONArray values = root.getJSONArray("items");
        List<BoardItem> items = new ArrayList<>();
        for (int i = 0; i < values.length(); i++) {
            items.add(BoardItem.fromJson(values.getJSONObject(i)));
        }
        List<Layer> layers = new ArrayList<>();
        JSONArray layerValues = root.optJSONArray("layers");
        if (layerValues != null) {
            for (int i = 0; i < layerValues.length(); i++) {
                JSONObject value = layerValues.getJSONObject(i);
                layers.add(new Layer(value.getString("id"), value.getString("name"),
                        value.optBoolean("visible", true), value.optBoolean("locked", false)));
            }
        }
        return new State(items, (float) root.getDouble("centerX"),
                (float) root.getDouble("centerY"), (float) root.getDouble("zoom"),
                layers, root.optInt("backgroundColor", Color.WHITE));
    }

    boolean write(State state) {
        FileOutputStream output = null;
        try {
            JSONArray items = new JSONArray();
            for (BoardItem item : state.items) {
                items.put(item.toJson());
            }
            JSONArray layers = new JSONArray();
            for (Layer layer : state.layers) {
                layers.put(new JSONObject().put("id", layer.id).put("name", layer.name)
                        .put("visible", layer.visible).put("locked", layer.locked));
            }
            JSONObject root = new JSONObject()
                    .put("items", items).put("centerX", state.centerX)
                    .put("centerY", state.centerY).put("zoom", state.zoom)
                    .put("layers", layers).put("backgroundColor", state.backgroundColor);
            output = file.startWrite();
            output.write(root.toString().getBytes(StandardCharsets.UTF_8));
            file.finishWrite(output);
            return true;
        } catch (IOException | JSONException error) {
            if (output != null) {
                file.failWrite(output);
            }
            Log.e("Inkboard", "Could not save the board", error);
            return false;
        }
    }
}
