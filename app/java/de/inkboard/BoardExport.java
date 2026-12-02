package de.inkboard;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.pdf.PdfDocument;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class BoardExport {
    private static final int PNG_SIZE = 2560;
    private static final int PDF_SIZE = 864;
    private static final int MAX_PDF_PAGES = 100;

    enum Format {
        PNG("image/png", ".png"), PDF("application/pdf", ".pdf"), CSV("text/csv", ".csv");

        final String mime, extension;

        Format(String mime, String extension) {
            this.mime = mime;
            this.extension = extension;
        }
    }

    interface Content extends AutoCloseable {
        void write(OutputStream output) throws IOException;
        @Override default void close() {}
    }

    static final class Element {
        final BoardItem item;
        final List<ConnectorPath.Jump> jumps;

        Element(BoardItem item, List<ConnectorPath.Jump> jumps) {
            this.item = item;
            this.jumps = Collections.unmodifiableList(new ArrayList<>(jumps));
        }
    }

    static final class Scene {
        final int background;
        final List<Element> elements;
        final List<BoardItem> frames;

        Scene(int background, List<Element> elements, List<BoardItem> frames) {
            this.background = background;
            this.elements = Collections.unmodifiableList(new ArrayList<>(elements));
            this.frames = Collections.unmodifiableList(new ArrayList<>(frames));
        }
    }

    interface Thumbnail {
        Bitmap get(BoardItem item) throws IOException;
    }

    static Content prepare(Scene scene, Format format, String frameId, Thumbnail thumbnails) throws IOException {
        if (scene.elements.isEmpty()) throw new IOException("Empty board");
        RectF frame = null;
        if (frameId != null) {
            for (BoardItem item : scene.frames) if (frameId.equals(item.id)) frame = bounds(item);
            if (frame == null) throw new IOException("Missing frame");
        }
        if (format == Format.CSV) {
            StringBuilder result = new StringBuilder("Type,Title,Text\r\n");
            for (Element element : scene.elements) {
                BoardItem item = element.item;
                if (frame != null && !item.id.equals(frameId) && !RectF.intersects(frame, bounds(item))) continue;
                String value = text(item);
                if (item.title.isEmpty() && value.isEmpty()) continue;
                cell(result, item.kind.name());
                result.append(',');
                cell(result, item.title);
                result.append(',');
                cell(result, value);
                result.append("\r\n");
            }
            byte[] data = result.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            return output -> output.write(data);
        }

        RectF all = new RectF();
        for (Element element : scene.elements) {
            RectF next = bounds(element.item);
            if (next.isEmpty()) next.inset(-2, -2);
            all.union(next);
        }
        all.inset(-20, -20);
        if (format == Format.PNG) {
            RectF area = frame == null ? all : frame;
            float scale = scale(area, PNG_SIZE);
            Bitmap bitmap = Bitmap.createBitmap(dimension(area.width(), scale),
                    dimension(area.height(), scale), Bitmap.Config.ARGB_8888);
            try {
                render(scene, new Canvas(bitmap), area, scale, thumbnails);
            } catch (IOException | RuntimeException error) {
                bitmap.recycle();
                throw error;
            }
            return new Content() {
                @Override public void write(OutputStream output) throws IOException {
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                        throw new IOException("Cannot encode PNG");
                    }
                }
                @Override public void close() { bitmap.recycle(); }
            };
        }

        List<RectF> pages = new ArrayList<>();
        if (frame != null) {
            pages.add(frame);
        } else {
            for (BoardItem item : scene.frames) pages.add(bounds(item));
        }
        if (pages.isEmpty()) pages.add(all);
        if (pages.size() > MAX_PDF_PAGES) throw new IOException("Too many PDF pages");
        PdfDocument pdf = new PdfDocument();
        boolean prepared = false;
        try {
            for (int i = 0; i < pages.size(); i++) {
                RectF area = pages.get(i);
                float scale = scale(area, PDF_SIZE);
                PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(dimension(area.width(), scale),
                        dimension(area.height(), scale), i + 1).create();
                PdfDocument.Page page = pdf.startPage(info);
                try {
                    render(scene, page.getCanvas(), area, scale, thumbnails);
                } finally {
                    pdf.finishPage(page);
                }
            }
            prepared = true;
            return new Content() {
                @Override public void write(OutputStream output) throws IOException { pdf.writeTo(output); }
                @Override public void close() { pdf.close(); }
            };
        } finally {
            if (!prepared) pdf.close();
        }
    }

    private static RectF bounds(BoardItem item) {
        RectF bounds = new RectF();
        item.bounds(bounds);
        return bounds;
    }

    private static float scale(RectF area, int maxSize) {
        return Math.min(2f, maxSize / Math.max(1f, Math.max(area.width(), area.height())));
    }

    private static int dimension(float size, float scale) {
        return Math.max(1, (int) Math.ceil(size * scale));
    }

    private static void render(Scene scene, Canvas canvas, RectF area, float scale, Thumbnail thumbnails)
            throws IOException {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        canvas.save();
        try {
            canvas.scale(scale, scale);
            canvas.translate(-area.left, -area.top);
            canvas.clipRect(area);
            canvas.drawColor(scene.background);
            RectF renderedBounds = new RectF();
            for (Element element : scene.elements) {
                BoardItem item = element.item;
                item.bounds(renderedBounds);
                if (!RectF.intersects(area, renderedBounds)) continue;
                Bitmap thumbnail = item.isAttachment() || item.kind == BoardItem.Kind.MARKDOWN
                        ? thumbnails.get(item) : null;
                item.draw(canvas, paint, thumbnail, element.jumps);
            }
        } finally {
            canvas.restore();
        }
    }

    private static String text(BoardItem item) {
        if (item.kind == BoardItem.Kind.IMAGE || item.kind == BoardItem.Kind.PDF) return "";
        if (BoardStructure.supports(item.kind)) return item.searchText();
        if (item.kind == BoardItem.Kind.CARD) {
            BoardCardDetails details = item.cardDetails;
            return (item.text + "\n" + details.tags + "\n" + details.link + "\n"
                    + details.startDate + "\n" + details.dueDate).trim();
        }
        if (item.connector == null) return item.text;
        StringBuilder text = new StringBuilder();
        for (Connector.Label label : item.connector.labels) {
            if (text.length() != 0) text.append('\n');
            text.append(label.text);
        }
        return text.toString();
    }

    private static void cell(StringBuilder result, String value) {
        result.append('"');
        String scanned = value.trim();
        // Spreadsheet apps may execute formula-like data even in quoted CSV fields.
        if (!scanned.isEmpty() && "=+-@".indexOf(scanned.charAt(0)) >= 0) result.append('\'');
        result.append(value.replace("\"", "\"\"")).append('"');
    }

    private BoardExport() {}
}
