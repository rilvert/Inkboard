package de.inkboard;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.PointF;
import android.graphics.RectF;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.os.SharedMemory;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

final class BooxHandwriting {
    // Wire format documented by AragoniteHWR: https://github.com/jdkruzr/AragoniteHWR
    private static final ComponentName COMPONENT = new ComponentName("com.onyx.android.ksync",
            "com.onyx.android.ksync.service.KHwrService");
    private static final String SERVICE = "com.onyx.android.sdk.hwr.service.IHWRService";
    private static final String CALLBACK = "com.onyx.android.sdk.hwr.service.HWROutputCallback";
    private static final String CONTENT_TYPE = "Text";
    private static final String RECOGNIZER = "MS_ON_SCREEN";
    private static final int INITIALIZE = IBinder.FIRST_CALL_TRANSACTION;
    private static final int RECOGNIZE = IBinder.FIRST_CALL_TRANSACTION + 2;
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;
    private static final float MARGIN = 24;

    static final class Result {
        final List<String> labels;
        boolean available;

        Result(int size) {
            labels = new ArrayList<>(Collections.nCopies(size, ""));
        }
    }

    private static final class Connection implements ServiceConnection {
        final CountDownLatch ready = new CountDownLatch(1);
        volatile IBinder remote;

        @Override public void onServiceConnected(ComponentName name, IBinder service) {
            remote = service;
            ready.countDown();
        }

        @Override public void onServiceDisconnected(ComponentName name) { remote = null; }
        @Override public void onBindingDied(ComponentName name) { onNullBinding(name); }
        @Override public void onNullBinding(ComponentName name) {
            remote = null;
            ready.countDown();
        }
    }

    private static final class Reply extends Binder {
        private final CountDownLatch done = new CountDownLatch(1);
        private final boolean readText;
        boolean activated;
        String text = "";

        Reply(boolean readText) {
            this.readText = readText;
            attachInterface(null, CALLBACK);
        }

        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            if (code != IBinder.FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags);
            data.enforceInterface(CALLBACK);
            try {
                if (data.readInt() != 0) read(data);
            } catch (IOException | RuntimeException invalid) {
                Log.w("Inkboard", "Invalid BOOX handwriting response", invalid);
            } finally {
                done.countDown();
            }
            if (reply != null) reply.writeNoException();
            return true;
        }

        private void read(Parcel data) throws IOException {
            ParcelFileDescriptor result = data.readParcelable(ParcelFileDescriptor.class.getClassLoader());
            try (ParcelFileDescriptor fd = result) {
                activated = data.readByte() != 0;
                data.readByte(); // compileSuccess
                String inline = data.readString();
                if (!readText) return;
                text = labelFromJson(inline);
                if (text.isEmpty() && fd != null) text = readLabel(fd);
            }
        }

        boolean await(long millis) throws InterruptedException {
            return done.await(millis, TimeUnit.MILLISECONDS);
        }
    }

    private BooxHandwriting() {}

    static Result recognize(Context context, List<SketchDiagram.Label> labels, String language)
            throws InterruptedException {
        Result result = new Result(labels.size());
        Connection connection = new Connection();
        boolean bound = false;
        try {
            bound = context.bindService(new Intent().setComponent(COMPONENT), connection, Context.BIND_AUTO_CREATE);
            if (!bound || !connection.ready.await(8, TimeUnit.SECONDS)) return result;
            IBinder service = connection.remote;
            if (service == null || !SERVICE.equals(service.getInterfaceDescriptor())) return result;
            float width = 80, height = 60;
            for (SketchDiagram.Label label : labels) {
                width = Math.max(width, label.bounds.width() + 2 * MARGIN);
                height = Math.max(height, label.bounds.height() + 2 * MARGIN);
            }
            if (!initialize(service, language, width, height)) return result;
            result.available = true;
            long deadline = SystemClock.elapsedRealtime() + 32000;
            for (int i = 0; i < labels.size(); i++) {
                long remaining = deadline - SystemClock.elapsedRealtime();
                if (remaining <= 0 || connection.remote == null) break;
                SketchDiagram.Label label = labels.get(i);
                byte[] ink = encode(label.ink, label.bounds, language, width, height);
                try (ParcelFileDescriptor shared = share(ink)) {
                    Reply reply = call(service, RECOGNIZE, true, data -> data.writeTypedObject(shared, 0));
                    if (!reply.await(Math.min(remaining, 6000))) break;
                    result.labels.set(i, reply.text);
                }
            }
        } catch (Exception failure) {
            if (failure instanceof InterruptedException) throw (InterruptedException) failure;
            Log.w("Inkboard", "BOOX handwriting service unavailable", failure);
        } finally {
            if (bound) context.unbindService(connection);
        }
        return result;
    }

    private static boolean initialize(IBinder service, String language, float width, float height)
            throws RemoteException, InterruptedException {
        Reply reply = call(service, INITIALIZE, false, data -> {
            data.writeInt(1); // Non-null input arguments
            data.writeString("com.onyx.android.sdk.hwr.bean.HWRInputData");
            data.writeString(language);
            data.writeString(CONTENT_TYPE);
            data.writeString(RECOGNIZER);
            data.writeFloat(width);
            data.writeFloat(height);
            data.writeFloat(0); // x and y offsets
            data.writeFloat(0);
            data.writeByte((byte) 0); // gestures
            data.writeByte((byte) 1); // text
            data.writeByte((byte) 0); // shapes
            data.writeByte((byte) 0); // incremental
            data.writeString(null); // Input file descriptor
            data.writeString(null); // Initial content
            data.writeBoolean(true); // Reinitialize for this conversion's language
        });
        return reply.await(8_000) && reply.activated;
    }

    private static Reply call(IBinder service, int transaction, boolean text, Consumer<Parcel> write)
            throws RemoteException {
        Reply callback = new Reply(text);
        Parcel data = Parcel.obtain();
        try {
            data.writeInterfaceToken(SERVICE);
            write.accept(data);
            data.writeStrongBinder(callback);
            if (!service.transact(transaction, data, null, IBinder.FLAG_ONEWAY)) {
                throw new RemoteException("BOOX handwriting operation unsupported");
            }
            return callback;
        } finally {
            data.recycle();
        }
    }

    private static ParcelFileDescriptor share(byte[] bytes) throws Exception {
        try (SharedMemory shared = SharedMemory.create("Inkboard handwriting", bytes.length)) {
            ByteBuffer data = shared.mapReadWrite();
            try {
                data.put(bytes);
            } finally {
                SharedMemory.unmap(data);
            }
            // SharedMemory's parcel contains its file descriptor. The service accepts a PFD.
            Parcel parcel = Parcel.obtain();
            try {
                shared.writeToParcel(parcel, 0);
                parcel.setDataPosition(0);
                return parcel.readFileDescriptor();
            } finally {
                parcel.recycle();
            }
        }
    }

    private static String readLabel(ParcelFileDescriptor fd) throws IOException {
        try (ParcelFileDescriptor.AutoCloseInputStream input = new ParcelFileDescriptor.AutoCloseInputStream(fd.dup())) {
            byte[] buffer = new byte[4096];
            ByteArrayOutputStream json = new ByteArrayOutputStream();
            int size;
            while ((size = input.read(buffer)) != -1) {
                if (json.size() + size > MAX_RESPONSE_BYTES) return "";
                json.write(buffer, 0, size);
            }
            return labelFromJson(json.toString(StandardCharsets.UTF_8.name()));
        }
    }

    static String labelFromJson(String json) {
        if (json == null || json.trim().isEmpty()) return "";
        try {
            JSONObject response = new JSONObject(json.trim());
            if (response.has("exception") && !response.isNull("exception")) return "";
            JSONObject result = response.optJSONObject("result");
            JSONObject field = result == null ? response : result;
            return field.isNull("label") ? "" : field.optString("label").trim();
        } catch (JSONException invalid) {
            return "";
        }
    }

    static byte[] encode(List<BoardItem> ink, RectF bounds, String language, float width, float height) {
        ByteArrayOutputStream packet = new ByteArrayOutputStream();
        string(packet, 1, language);
        string(packet, 2, CONTENT_TYPE);
        string(packet, 4, RECOGNIZER);
        decimal(packet, 5, width);
        decimal(packet, 6, height);
        integer(packet, 10, 1); // Recognize text
        long time = System.currentTimeMillis();
        ByteArrayOutputStream pointData = new ByteArrayOutputStream();
        for (BoardItem stroke : ink) {
            List<PointF> points = stroke.inkPoints();
            int count = Math.max(2, points.size()); // A tap still has both a press and a release.
            for (int i = 0; i < count; i++) {
                PointF point = points.get(Math.min(i, points.size() - 1));
                pointData.reset();
                decimal(pointData, 1, point.x - bounds.left + MARGIN);
                decimal(pointData, 2, point.y - bounds.top + MARGIN);
                integer(pointData, 3, time << 1); // Protobuf sint64 uses zigzag encoding.
                decimal(pointData, 4, 0.5f);
                integer(pointData, 5, 0); // Pointer ID
                integer(pointData, 6, i == 0 ? 0 : i == count - 1 ? 2 : 1);
                integer(pointData, 7, 0); // Pen
                bytes(packet, 15, pointData);
                time += 10;
            }
            time += 20;
        }
        return packet.toByteArray();
    }

    private static void bytes(ByteArrayOutputStream out, int field, ByteArrayOutputStream value) {
        varint(out, (field << 3) | 2);
        varint(out, value.size());
        try {
            value.writeTo(out);
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static void string(ByteArrayOutputStream out, int field, String value) {
        byte[] data = value.getBytes(StandardCharsets.UTF_8);
        varint(out, (field << 3) | 2);
        varint(out, data.length);
        out.write(data, 0, data.length);
    }

    private static void decimal(ByteArrayOutputStream out, int field, float value) {
        varint(out, (field << 3) | 5);
        int bits = Float.floatToIntBits(value);
        for (int shift = 0; shift < 32; shift += 8) out.write(bits >>> shift);
    }

    private static void integer(ByteArrayOutputStream out, int field, long value) {
        varint(out, field << 3);
        varint(out, value);
    }

    private static void varint(ByteArrayOutputStream out, long value) {
        while ((value & ~0x7fL) != 0) {
            out.write((int) ((value & 0x7f) | 0x80));
            value >>>= 7;
        }
        out.write((int) value);
    }
}
