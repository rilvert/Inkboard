package de.inkboard;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.util.LruCache;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;

final class BoardAttachments {
    private static final long MAX_BYTES = 30L * 1024 * 1024;
    private static final int PREVIEW_SIZE = 1600;
    private final File directory;
    private final LruCache<String, Bitmap> previews = new LruCache<String, Bitmap>(36 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) {
            return value.getAllocationByteCount();
        }
    };

    BoardAttachments(File filesDir) {
        directory = new File(filesDir, "board-attachments");
    }

    BoardItem importFile(ContentResolver resolver, Uri source, String name, boolean pdf) throws IOException {
        String reference = UUID.randomUUID().toString();
        File stored = file(reference);
        boolean imported = false;
        try {
            if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Missing attachment directory");
            try (InputStream input = resolver.openInputStream(source); FileOutputStream output = new FileOutputStream(stored)) {
                if (input == null) throw new IOException("Missing attachment");
                byte[] buffer = new byte[16384];
                long total = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    total += count;
                    if (total > MAX_BYTES) throw new IOException("Attachment too large");
                    output.write(buffer, 0, count);
                }
            }
            Bitmap preview = decode(stored, pdf, 0);
            previews.put(key(reference, 0), preview);
            float scale = 340f / Math.max(preview.getWidth(), preview.getHeight());
            BoardItem result = BoardItem.attachment(pdf ? BoardItem.Kind.PDF : BoardItem.Kind.IMAGE, 0, 0,
                    preview.getWidth() * scale, preview.getHeight() * scale, name, reference);
            imported = true;
            return result;
        } finally {
            if (!imported && stored.isFile()) stored.delete();
        }
    }

    Bitmap peek(BoardItem item) {
        return previews.get(key(item.text, item.attachmentPage));
    }

    Bitmap load(BoardItem item) throws IOException {
        Bitmap present = peek(item);
        if (present != null) return present;
        Bitmap image = decode(file(item.text), item.kind == BoardItem.Kind.PDF, item.attachmentPage);
        previews.put(key(item.text, item.attachmentPage), image);
        return image;
    }

    int pages(BoardItem item) throws IOException {
        try (ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(file(item.text), ParcelFileDescriptor.MODE_READ_ONLY);
             PdfRenderer pdf = new PdfRenderer(descriptor)) {
            return pdf.getPageCount();
        }
    }

    String crop(BoardItem item, int left, int top, int right, int bottom) throws IOException {
        Bitmap source = load(item);
        int x = source.getWidth() * left / 100;
        int y = source.getHeight() * top / 100;
        int width = Math.max(1, source.getWidth() - x - source.getWidth() * right / 100);
        int height = Math.max(1, source.getHeight() - y - source.getHeight() * bottom / 100);
        Bitmap cropped = Bitmap.createBitmap(source, x, y, width, height);
        String reference = UUID.randomUUID().toString();
        File stored = file(reference);
        boolean saved = false;
        try {
            try (FileOutputStream output = new FileOutputStream(stored)) {
                if (!cropped.compress(Bitmap.CompressFormat.PNG, 100, output)) throw new IOException("Cannot encode image");
            }
            previews.put(key(reference, 0), cropped);
            saved = true;
            return reference;
        } finally {
            if (!saved && stored.isFile()) stored.delete();
        }
    }

    private File file(String reference) throws IOException {
        if (reference == null || !reference.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")) {
            throw new IOException("Invalid attachment reference");
        }
        return new File(directory, reference);
    }

    private static String key(String reference, int page) {
        return reference + ":" + page;
    }

    private static Bitmap decode(File file, boolean pdf, int page) throws IOException {
        if (pdf) {
            try (ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
                 PdfRenderer renderer = new PdfRenderer(descriptor);
                 PdfRenderer.Page sheet = renderer.openPage(page)) {
                float scale = Math.min(2f, PREVIEW_SIZE / (float) Math.max(sheet.getWidth(), sheet.getHeight()));
                Bitmap image = Bitmap.createBitmap(Math.max(1, Math.round(sheet.getWidth() * scale)),
                        Math.max(1, Math.round(sheet.getHeight() * scale)), Bitmap.Config.ARGB_8888);
                image.eraseColor(Color.WHITE);
                sheet.render(image, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                return image;
            } catch (IllegalArgumentException | IllegalStateException | SecurityException error) {
                throw new IOException("Cannot open PDF page", error);
            }
        }
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(file), (decoder, info, source) -> {
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            int width = info.getSize().getWidth();
            int height = info.getSize().getHeight();
            int size = Math.max(width, height);
            if (size > PREVIEW_SIZE) {
                float scale = PREVIEW_SIZE / (float) size;
                decoder.setTargetSize(Math.max(1, Math.round(width * scale)), Math.max(1, Math.round(height * scale)));
            }
        });
    }
}
