package de.inkboard;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.webkit.WebView;
import android.widget.FrameLayout;

import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

final class MarkdownThumbnails {
    private static final int PAGE_WIDTH = BoardItem.DOCUMENT_WIDTH - 2;
    private static final int PAGE_HEIGHT = BoardItem.DOCUMENT_HEIGHT - 39;
    private static final int LIMIT = 16;

    private final FrameLayout host;
    private final Runnable invalidate;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> cache = new LruCache<>(LIMIT);
    private final LinkedHashMap<String, BoardItem> queue = new LinkedHashMap<>();
    private final Set<String> failed = new HashSet<>();
    private MarkdownWebView web;
    private BoardItem current;
    private long deadline;
    private boolean closed;

    MarkdownThumbnails(FrameLayout host, Runnable invalidate) {
        this.host = host;
        this.invalidate = invalidate;
    }

    Bitmap get(BoardItem item) {
        Bitmap image = cache.get(item.id);
        if (image == null && !closed && !failed.contains(item.id)
                && (current == null || !current.id.equals(item.id)) && queue.size() < LIMIT) {
            queue.put(item.id, item);
            if (current == null) handler.post(this::prepare);
        }
        return image;
    }

    private void prepare() {
        if (closed || current != null || queue.isEmpty()) return;
        Iterator<BoardItem> pending = queue.values().iterator();
        current = pending.next();
        pending.remove();
        if (web == null) {
            web = new MarkdownWebView(host.getContext(), true);
            web.setLayerType(View.LAYER_TYPE_SOFTWARE, null);
            web.getSettings().setOffscreenPreRaster(true);
            web.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            float density = host.getResources().getDisplayMetrics().density;
            FrameLayout.LayoutParams size = new FrameLayout.LayoutParams(Math.round(PAGE_WIDTH * density),
                    Math.round(PAGE_HEIGHT * density), Gravity.TOP | Gravity.START);
            host.addView(web, 0, size);
        }
        deadline = android.os.SystemClock.uptimeMillis() + 12000;
        web.show(current.text);
        handler.postDelayed(this::check, 100);
    }

    private void check() {
        if (closed || current == null) return;
        if (android.os.SystemClock.uptimeMillis() >= deadline) {
            failed.add(current.id);
            current = null;
            host.removeView(web);
            web.dispose();
            web = null;
            prepare();
            return;
        }
        web.evaluateJavascript("window.inkboard?.ready === true", value -> {
            if (closed || current == null) return;
            if ("true".equals(value) && web.getWidth() > 0 && web.getHeight() > 0) {
                BoardItem ready = current;
                web.postVisualStateCallback(0, new WebView.VisualStateCallback() {
                    @Override public void onComplete(long id) { capture(ready); }
                });
                handler.postDelayed(() -> capture(ready), 500);
            } else {
                handler.postDelayed(this::check, 100);
            }
        });
    }

    private void capture(BoardItem ready) {
        if (closed || current != ready) return;
        Bitmap bitmap = Bitmap.createBitmap(PAGE_WIDTH * 2, PAGE_HEIGHT * 2, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.scale(bitmap.getWidth() / (float) web.getWidth(), bitmap.getHeight() / (float) web.getHeight());
        web.draw(canvas);
        cache.put(current.id, bitmap);
        current = null;
        invalidate.run();
        prepare();
    }

    void close() {
        closed = true;
        handler.removeCallbacksAndMessages(null);
        if (web != null) {
            host.removeView(web);
            web.dispose();
        }
        queue.clear();
        cache.evictAll();
    }
}
