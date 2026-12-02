package de.inkboard;

import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Build;
import android.util.Log;
import android.view.MotionEvent;

import com.onyx.android.sdk.api.device.epd.EpdController;
import com.onyx.android.sdk.data.note.TouchPoint;
import com.onyx.android.sdk.device.BaseDevice;
import com.onyx.android.sdk.device.Device;
import com.onyx.android.sdk.device.SDMDevice;
import com.onyx.android.sdk.pen.RawInputCallback;
import com.onyx.android.sdk.pen.TouchHelper;
import com.onyx.android.sdk.pen.data.TouchPointList;
import com.onyx.android.sdk.rx.RxManager;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

final class BooxPen {
    private static final String TAG = "InkboardBoox";
    private static final long RAW_INPUT_TIMEOUT_MS = 300;
    private static final int PEN_UP_REFRESH_MS = 120;

    private final BoardView ink;
    private final Runnable onUnavailable;
    private final Rect limit = new Rect();
    private final Rect exclusion = new Rect();
    private TouchHelper helper;
    private StrokeCallbacks callbacks;
    private boolean initialized;
    private float previewWidth;
    private int previewColor;

    BooxPen(BoardView ink, Runnable onUnavailable) {
        this.ink = ink;
        this.onUnavailable = onUnavailable;
    }

    static boolean isBoox() {
        String device = (Build.MANUFACTURER + " " + Build.BRAND + " " + Build.MODEL)
                .toLowerCase(Locale.ROOT);
        return device.contains("onyx") || device.contains("boox");
    }

    boolean isActive() {
        return helper != null;
    }

    void sync() {
        Rect bounds = new Rect(0, 0, ink.getWidth(), ink.getHeight());
        if (!ink.isAttachedToWindow() || bounds.isEmpty()) {
            stop();
            return;
        }
        Rect outside = ink.penExclusion();
        List<Rect> excluded = outside.isEmpty() ? Collections.emptyList() : Collections.singletonList(outside);
        try {
            if (helper == null) {
                limit.set(bounds);
                exclusion.set(outside);
                start(bounds, excluded);
            } else {
                if (!bounds.equals(limit) || !outside.equals(exclusion)) {
                    helper.setLimitRect(bounds, excluded);
                    limit.set(bounds);
                    exclusion.set(outside);
                }
                float width = ink.getPenWidthPx();
                if (width != previewWidth) {
                    helper.setStrokeWidth(width);
                    previewWidth = width;
                }
                int color = ink.getPenColor();
                if (color != previewColor) {
                    helper.setStrokeColor(color);
                    previewColor = color;
                }
            }
        } catch (RuntimeException | LinkageError error) {
            Log.w(TAG, "Could not configure native pen input", error);
            onUnavailable.run();
        }
    }

    private void start(Rect bounds, List<Rect> excluded) {
        if (!initialized) {
            // Limit reflection access to the SDK's board detection and BOOX drawing methods.
            HiddenApiBypass.addHiddenApiExemptions(
                    "Landroid/os/Build;->getString(Ljava/lang/String;)",
                    "Landroid/onyx/ViewUpdateHelper;",
                    "Landroid/onyx/handwriting/",
                    "Landroid/view/View;->setScreenHandWritingPenState",
                    "Landroid/view/View;->setScreenHandWritingRegion",
                    "Landroid/view/View;->setStroke");
            BaseDevice device = Device.currentDevice();
            if (device instanceof SDMDevice && !((SDMDevice) device).supportScreenHandWriting()) {
                throw new IllegalStateException("Firmware does not expose the BOOX handwriting API");
            }
            RxManager.Builder.initAppContext(ink.getContext().getApplicationContext());
            initialized = true;
        }
        callbacks = new StrokeCallbacks();
        helper = TouchHelper.create(ink, TouchHelper.FEATURE_SF_TOUCH_RENDER, callbacks);
        helper.setLimitRect(bounds, excluded);
        helper.setPenUpRefreshTimeMs(PEN_UP_REFRESH_MS);
        helper.enableSideBtnErase(true);
        helper.openRawDrawing();
        helper.setStrokeStyle(TouchHelper.STROKE_STYLE_PENCIL);
        previewColor = ink.getPenColor();
        helper.setStrokeColor(previewColor);
        previewWidth = ink.getPenWidthPx();
        helper.setStrokeWidth(previewWidth);
        helper.setRawDrawingEnabled(true);
        StrokeCallbacks active = callbacks;
        ink.setNativeStylus(true);
        ink.setOnHoverListener((view, event) -> {
            if (event.getActionMasked() != MotionEvent.ACTION_HOVER_EXIT) {
                active.updateStylusTip(event.getToolType(0));
            }
            return false;
        });
        ink.setOnTouchListener((view, event) -> {
            active.captureAndroidStylus(event);
            return false;
        });
        Log.i(TAG, "BOOX pen session opened");
    }

    void stop() {
        StrokeCallbacks previous = callbacks;
        callbacks = null;
        if (previous != null) {
            ink.setNativeStylus(false);
            ink.setOnHoverListener(null);
            ink.setOnTouchListener(null);
            previous.clearAndroidEvents();
            ink.removeCallbacks(previous.eraseRepaint);
        }
        TouchHelper previousHelper = helper;
        helper = null;
        if (previousHelper != null) {
            try {
                try {
                    previousHelper.setRawDrawingEnabled(false);
                } finally {
                    previousHelper.closeRawDrawing();
                }
            } catch (RuntimeException | LinkageError error) {
                Log.w(TAG, "Could not close native pen input", error);
            }
        }
    }

    // TouchHelper's SurfaceFlinger renderer delivers callbacks on the host View's UI thread.
    private final class StrokeCallbacks extends RawInputCallback {
        private final List<PointF> points = new ArrayList<>();
        private final List<MotionEvent> androidEvents = new ArrayList<>();
        private final Runnable androidFallback = this::fallBackToAndroid;
        private final Rect erasedRegion = new Rect();
        private final Runnable eraseRepaint = this::repaintErasedRegion;
        private boolean strokeInProgress;
        private boolean receivedNativeInput;
        private boolean eraserTip;
        private boolean androidEraser;
        private boolean rawErasing;

        void updateStylusTip(int tool) {
            if (callbacks != this || (tool != MotionEvent.TOOL_TYPE_STYLUS
                    && tool != MotionEvent.TOOL_TYPE_ERASER)) {
                return;
            }
            boolean inverted = tool == MotionEvent.TOOL_TYPE_ERASER;
            if (eraserTip == inverted) {
                return;
            }
            eraserTip = inverted;
            androidEraser = false;
            try {
                // Keep the raw reader active for firmware that only sends SDK contact events.
                helper.setRawDrawingRenderEnabled(!inverted);
            } catch (RuntimeException | LinkageError error) {
                Log.w(TAG, "Could not switch the BOOX pen preview", error);
                onUnavailable.run();
            }
        }

        void captureAndroidStylus(MotionEvent event) {
            int action = event.getActionMasked();
            boolean down = action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN;
            int tool = down ? event.getToolType(event.getActionIndex()) : MotionEvent.TOOL_TYPE_UNKNOWN;
            if (down) {
                int index = event.getActionIndex();
                if (ink.isMinimapHit(event.getX(index), event.getY(index))) return;
                updateStylusTip(tool);
                if (tool == MotionEvent.TOOL_TYPE_ERASER) {
                    // Android already supplies this eraser gesture, so ignore its raw copy.
                    androidEraser = true;
                    strokeInProgress = false;
                    ink.setNativeStrokeActive(false);
                    points.clear();
                    clearAndroidEvents();
                    return;
                }
            }
            if (callbacks != this || receivedNativeInput || eraserTip) {
                return;
            }
            if (!androidEvents.isEmpty()) {
                androidEvents.add(MotionEvent.obtain(event));
            } else if (tool == MotionEvent.TOOL_TYPE_STYLUS) {
                ink.postDelayed(androidFallback, RAW_INPUT_TIMEOUT_MS);
                androidEvents.add(MotionEvent.obtain(event));
            }
        }

        private void fallBackToAndroid() {
            if (callbacks != this || androidEvents.isEmpty()) {
                return;
            }
            List<MotionEvent> pending = new ArrayList<>(androidEvents);
            androidEvents.clear();
            Log.w(TAG, "Android stylus input arrived without a native pen callback");
            onUnavailable.run();
            try {
                ink.replayStylus(pending);
            } finally {
                for (MotionEvent event : pending) {
                    event.recycle();
                }
            }
        }

        private void clearAndroidEvents() {
            ink.removeCallbacks(androidFallback);
            for (MotionEvent event : androidEvents) {
                event.recycle();
            }
            androidEvents.clear();
        }

        private void append(TouchPoint point) {
            if (point != null && Float.isFinite(point.x) && Float.isFinite(point.y)) {
                points.add(new PointF(point.x, point.y));
            }
        }

        private void begin(TouchPoint point, boolean erasing) {
            if (callbacks != this || androidEraser || point == null
                    || !limit.contains((int) point.x, (int) point.y)
                    || exclusion.contains((int) point.x, (int) point.y)) {
                return;
            }
            if (!receivedNativeInput) {
                Log.i(TAG, "First native pen stroke received");
            }
            receivedNativeInput = true;
            clearAndroidEvents();
            if (!strokeInProgress) {
                points.clear();
                rawErasing = false;
            }
            rawErasing |= erasing || eraserTip;
            strokeInProgress = true;
            ink.setNativeStrokeActive(true);
            append(point);
        }

        private void move(TouchPoint point) {
            if (callbacks == this && strokeInProgress) {
                append(point);
            }
        }

        private void replacePoints(TouchPointList complete) {
            if (callbacks == this && strokeInProgress && complete != null && !complete.isEmpty()) {
                points.clear();
                for (TouchPoint point : complete.getPoints()) {
                    append(point);
                }
            }
        }

        private void end(TouchPoint point, boolean erasing) {
            if (callbacks != this || !strokeInProgress) {
                return;
            }
            strokeInProgress = false;
            ink.setNativeStrokeActive(false);
            append(point);
            Rect dirty = ink.commitBooxStroke(points, erasing || rawErasing);
            points.clear();
            // The SDK only schedules its pen-up repaint for drawing gestures.
            if (dirty != null) {
                erasedRegion.union(dirty);
            }
            if (!erasedRegion.isEmpty()) {
                ink.removeCallbacks(eraseRepaint);
                ink.postDelayed(eraseRepaint, PEN_UP_REFRESH_MS);
            }
        }

        @Override
        public void onBeginRawDrawing(boolean inRegion, TouchPoint point) { begin(point, false); }

        @Override
        public void onEndRawDrawing(boolean inRegion, TouchPoint point) { end(point, false); }

        @Override
        public void onRawDrawingTouchPointMoveReceived(TouchPoint point) { move(point); }

        @Override
        public void onRawDrawingTouchPointListReceived(TouchPointList complete) { replacePoints(complete); }

        @Override
        public void onBeginRawErasing(boolean inRegion, TouchPoint point) { begin(point, true); }

        @Override
        public void onEndRawErasing(boolean inRegion, TouchPoint point) { end(point, true); }

        @Override
        public void onRawErasingTouchPointMoveReceived(TouchPoint point) { move(point); }

        @Override
        public void onRawErasingTouchPointListReceived(TouchPointList complete) { replacePoints(complete); }

        @Override
        public void onPenUpRefresh(RectF bounds) {
            if (bounds != null) {
                Rect region = new Rect();
                bounds.roundOut(region);
                repaint(region);
            }
        }

        private void repaintErasedRegion() {
            if (!strokeInProgress && !erasedRegion.isEmpty()) {
                Rect region = new Rect(erasedRegion);
                erasedRegion.setEmpty();
                repaint(region);
            }
        }

        private void repaint(Rect region) {
            if (callbacks == this && !strokeInProgress && region.intersect(limit)) {
                try {
                    EpdController.handwritingRepaint(ink, region);
                } catch (RuntimeException | LinkageError error) {
                    Log.w(TAG, "Could not refresh the native ink region", error);
                    onUnavailable.run();
                }
            }
        }
    }
}
