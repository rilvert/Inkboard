package de.inkboard;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.Editable;
import android.text.Spanned;
import android.text.style.LineBackgroundSpan;
import android.text.style.ReplacementSpan;
import android.widget.EditText;

import java.util.function.IntConsumer;
import java.util.regex.Matcher;

final class SourceEditText extends EditText {
    private final LineBackgroundSpan highlight = new LineBackgroundSpan.Standard(0xffdedede);
    private IntConsumer lineSelected;
    private boolean jumping;
    private int activeLine = -1;

    SourceEditText(Context context) {
        super(context);
    }

    void collapseBoardData(String label) {
        Editable source = getText();
        Matcher markers = InkboardMermaid.snapshotLines(source);
        while (markers.find()) {
            source.setSpan(new ReplacementSpan() {
                @Override public int getSize(Paint paint, CharSequence text, int start, int end,
                                             Paint.FontMetricsInt metrics) {
                    return (int) Math.ceil(paint.measureText(label));
                }

                @Override public void draw(Canvas canvas, CharSequence text, int start, int end,
                                           float x, int top, int y, int bottom, Paint paint) {
                    canvas.drawText(label, x, y, paint);
                }
            }, markers.start(), markers.end(1), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    void onLineSelected(IntConsumer listener) {
        lineSelected = listener;
        setOnClickListener(view -> reportLineSelection());
    }

    @Override
    protected void onSelectionChanged(int start, int end) {
        super.onSelectionChanged(start, end);
        reportLineSelection();
    }

    int activeLine() {
        return activeLine;
    }

    void jumpToLine(int line) {
        Editable source = getText();
        if (line < 0 || source == null) return;
        int start = 0;
        for (int found = 0; found < line; start++) {
            if (start == source.length()) return;
            if (endsLine(source, start)) found++;
        }
        int caret = start;
        while (caret < source.length() && (source.charAt(caret) == ' ' || source.charAt(caret) == '\t')) caret++;
        activeLine = line;
        highlight(source, start);
        jumping = true;
        setSelection(caret);
        jumping = false;
        bringPointIntoView(caret);
    }

    private void reportLineSelection() {
        if (lineSelected == null || jumping) return;
        Editable source = getText();
        int end = getSelectionEnd();
        if (source == null || end < 0 || end > source.length()) return;
        int start = 0;
        int line = 0;
        for (int i = 0; i < end; i++) {
            if (endsLine(source, i)) {
                start = i + 1;
                line++;
            }
        }
        activeLine = line;
        highlight(source, start);
        lineSelected.accept(line);
    }

    private void highlight(Editable source, int start) {
        int end = start;
        while (end < source.length() && source.charAt(end) != '\n' && source.charAt(end) != '\r') end++;
        if (end > start) source.setSpan(highlight, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        else source.removeSpan(highlight);
    }

    private static boolean endsLine(CharSequence source, int index) {
        char current = source.charAt(index);
        return current == '\n' || current == '\r'
                && (index + 1 == source.length() || source.charAt(index + 1) != '\n');
    }
}
