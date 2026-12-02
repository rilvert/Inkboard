package de.inkboard;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextUtils;

import org.json.JSONException;
import org.json.JSONObject;

abstract class BoardStructure {
    static final int INK = 0xff202020;
    static final int LINE = 0xff878787;
    static final int PALE = 0xffededed;

    static boolean supports(BoardItem.Kind kind) {
        return kind == BoardItem.Kind.TABLE || kind == BoardItem.Kind.MIND_MAP
                || kind == BoardItem.Kind.KANBAN || kind == BoardItem.Kind.TIMELINE;
    }

    static String defaultContent(BoardItem.Kind kind) {
        return parse(kind, "").encode();
    }

    static String defaultKanban(Context context) {
        BoardKanban kanban = new BoardKanban(new JSONObject());
        kanban.columns.get(0).name = context.getString(R.string.structure_to_do);
        kanban.columns.get(1).name = context.getString(R.string.structure_in_progress);
        kanban.columns.get(2).name = context.getString(R.string.structure_done);
        return kanban.encode();
    }

    static BoardStructure parse(BoardItem.Kind kind, String data) {
        JSONObject source;
        try {
            source = new JSONObject(data);
        } catch (JSONException invalid) {
            source = new JSONObject();
        }
        switch (kind) {
            case TABLE: return new BoardTable(source);
            case MIND_MAP: return new BoardMindMap(source);
            case KANBAN: return new BoardKanban(source);
            case TIMELINE: return new BoardTimeline(source);
            default: throw new IllegalArgumentException(kind.name());
        }
    }

    final String encode() {
        try {
            return toJson().toString();
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    abstract JSONObject toJson() throws JSONException;
    abstract float width();
    abstract float height();
    abstract void draw(Canvas canvas, Paint paint, RectF bounds);
    abstract String searchText();

    static void filled(Paint paint, int color) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
    }

    static void stroke(Paint paint, int color) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1);
        paint.setColor(color);
    }

    static void box(Canvas canvas, Paint paint, RectF box, float radius, int fill, int border) {
        if (fill != Color.TRANSPARENT) {
            filled(paint, fill);
            canvas.drawRoundRect(box, radius, radius, paint);
        }
        if (border != Color.TRANSPARENT) {
            stroke(paint, border);
            canvas.drawRoundRect(box, radius, radius, paint);
        }
    }

    static void line(Canvas canvas, Paint paint, String label, float x, float centerY,
                     float width, float size, int color, boolean bold) {
        if (width <= 0 || label.isEmpty()) return;
        filled(paint, color);
        paint.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        paint.setTextSize(size);
        final String text = label.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ');
        // BoardItem supplies a regular Paint, so trim against the same font used on the canvas.
        int length = paint.breakText(text, true, width, null);
        float baseline = centerY - (paint.ascent() + paint.descent()) / 2;
        if (length == text.length()) {
            canvas.drawText(text, x, baseline, paint);
        } else {
            float available = width - paint.measureText("…");
            if (available < 0) return;
            int prefix = paint.breakText(text, true, available, null);
            if (prefix > 0) {
                if (Character.isHighSurrogate(text.charAt(prefix - 1))) prefix--;
                canvas.drawText(text, 0, prefix, x, baseline, paint);
                x += paint.measureText(text, 0, prefix);
            }
            canvas.drawText("…", x, baseline, paint);
        }
    }

    static void append(StringBuilder output, String value) {
        if (TextUtils.isEmpty(value)) return;
        if (output.length() != 0) output.append('\n');
        output.append(value);
    }
}
