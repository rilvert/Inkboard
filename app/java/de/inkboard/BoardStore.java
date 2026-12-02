package de.inkboard;

import android.graphics.Color;
import android.util.AtomicFile;
import android.util.JsonReader;
import android.util.JsonToken;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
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
        try (JsonReader reader = new JsonReader(new InputStreamReader(file.openRead(), StandardCharsets.UTF_8))) {
            return readState(reader);
        } catch (IllegalStateException | NumberFormatException invalid) {
            throw new JSONException("Invalid board: " + invalid.getMessage());
        } catch (FileNotFoundException missing) {
            if (file.getBaseFile().exists()) throw missing;
            return new State(new ArrayList<>(), 0, 0, 1);
        }
    }

    private static State readState(JsonReader reader) throws IOException, JSONException {
        List<BoardItem> items = null;
        List<Layer> layers = new ArrayList<>();
        float centerX = Float.NaN, centerY = Float.NaN, zoom = Float.NaN;
        int background = Color.WHITE;
        reader.beginObject();
        while (reader.hasNext()) {
            switch (reader.nextName()) {
                case "items":
                    items = new ArrayList<>();
                    reader.beginArray();
                    while (reader.hasNext()) items.add(BoardItem.fromJson(readObject(reader)));
                    reader.endArray();
                    break;
                case "layers":
                    layers.clear();
                    if (reader.peek() != JsonToken.BEGIN_ARRAY) {
                        reader.skipValue();
                        break;
                    }
                    reader.beginArray();
                    while (reader.hasNext()) {
                        JSONObject layer = readObject(reader);
                        layers.add(new Layer(layer.getString("id"), layer.getString("name"),
                                layer.optBoolean("visible", true), layer.optBoolean("locked")));
                    }
                    reader.endArray();
                    break;
                case "centerX": centerX = (float) reader.nextDouble(); break;
                case "centerY": centerY = (float) reader.nextDouble(); break;
                case "zoom": zoom = (float) reader.nextDouble(); break;
                case "backgroundColor":
                    if (reader.peek() == JsonToken.NUMBER || reader.peek() == JsonToken.STRING) {
                        background = reader.nextInt();
                    } else {
                        reader.skipValue();
                        background = Color.WHITE;
                    }
                    break;
                default: reader.skipValue();
            }
        }
        reader.endObject();
        if (items == null || !Float.isFinite(centerX) || !Float.isFinite(centerY) || !Float.isFinite(zoom)) {
            throw new JSONException("Invalid board");
        }
        return new State(items, centerX, centerY, zoom, layers, background);
    }

    private static JSONObject readObject(JsonReader reader) throws IOException, JSONException {
        JSONObject value = new JSONObject();
        reader.beginObject();
        while (reader.hasNext()) value.put(reader.nextName(), readValue(reader));
        reader.endObject();
        return value;
    }

    private static Object readValue(JsonReader reader) throws IOException, JSONException {
        switch (reader.peek()) {
            case BEGIN_OBJECT: return readObject(reader);
            case BEGIN_ARRAY:
                JSONArray values = new JSONArray();
                reader.beginArray();
                while (reader.hasNext()) values.put(readValue(reader));
                reader.endArray();
                return values;
            case STRING: return reader.nextString();
            case NUMBER: return reader.nextDouble();
            case BOOLEAN: return reader.nextBoolean();
            case NULL:
                reader.nextNull();
                return JSONObject.NULL;
            default: throw new JSONException("Invalid board value");
        }
    }

    boolean write(State state) {
        FileOutputStream output = null;
        try {
            JSONArray layers = new JSONArray();
            for (Layer layer : state.layers) {
                layers.put(new JSONObject().put("id", layer.id).put("name", layer.name)
                        .put("visible", layer.visible).put("locked", layer.locked));
            }
            JSONObject root = new JSONObject()
                    .put("centerX", state.centerX)
                    .put("centerY", state.centerY).put("zoom", state.zoom)
                    .put("layers", layers).put("backgroundColor", state.backgroundColor);
            output = file.startWrite();
            BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(output, StandardCharsets.UTF_8));
            writer.write("{\"items\":[");
            boolean first = true;
            for (BoardItem item : state.items) {
                if (!first) writer.write(',');
                first = false;
                writer.write(item.toJson().toString());
            }
            writer.write("],");
            writer.write(root.toString().substring(1));
            writer.flush();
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
