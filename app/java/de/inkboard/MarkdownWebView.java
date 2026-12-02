package de.inkboard;

import android.content.Context;
import android.net.Uri;
import android.text.TextUtils;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.ValueCallback;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.Locale;
import java.util.function.IntConsumer;

final class MarkdownWebView extends WebView {
    private static final String HOST = "appassets.androidplatform.net";
    private boolean loaded;
    private boolean disposed;
    private String document;
    private boolean mermaid;
    private String mode = "preview";
    private final boolean thumbnail;
    private int revision;
    private int sourceLine = -1;

    MarkdownWebView(Context context, boolean thumbnail) {
        this(context, thumbnail, null);
    }

    MarkdownWebView(Context context, boolean thumbnail, IntConsumer previewSelection) {
        super(context);
        this.thumbnail = thumbnail;
        setBackgroundColor(android.graphics.Color.WHITE);
        getSettings().setJavaScriptEnabled(true);
        getSettings().setBuiltInZoomControls(!thumbnail);
        getSettings().setDisplayZoomControls(false);
        getSettings().setAllowFileAccess(false);
        getSettings().setAllowContentAccess(false);
        getSettings().setSupportMultipleWindows(false);
        if (previewSelection != null) {
            // This editor WebView only loads the packaged Markdown page. The bridge accepts line numbers.
            addJavascriptInterface(new Object() {
                @JavascriptInterface
                public void selectSourceLine(int renderedRevision, int line) {
                    post(() -> {
                        if (!disposed && renderedRevision == revision && line >= 0) {
                            sourceLine = line;
                            previewSelection.accept(line);
                        }
                    });
                }
            }, "InkboardEditor");
        }
        setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return true;
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String path = uri.getPath();
                if ("https".equals(uri.getScheme()) && HOST.equals(uri.getHost())
                        && path != null && path.matches("/markdown/[a-zA-Z0-9_./-]+") && !path.contains("..")) {
                    String type = path.endsWith(".js") ? "text/javascript"
                            : path.endsWith(".css") ? "text/css" : "text/html";
                    try {
                        return new WebResourceResponse(type, "UTF-8",
                                getContext().getAssets().open(path.substring(1)));
                    } catch (IOException missing) {
                        return blocked();
                    }
                }
                // WebView handles data: images itself. All fetched resources are local assets.
                return blocked();
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (!disposed && url.equals("https://" + HOST + "/markdown/index.html")) {
                    loaded = true;
                    showDocument();
                }
            }
        });
        loadUrl("https://" + HOST + "/markdown/index.html");
    }

    void show(String source, boolean mermaid) {
        show(source, mermaid, -1);
    }

    void show(String source, boolean mermaid, int line) {
        if (source.equals(document) && mermaid == this.mermaid) return;
        document = source;
        this.mermaid = mermaid;
        sourceLine = line;
        revision++;
        if (loaded) showDocument();
    }

    boolean shows(CharSequence source) {
        return TextUtils.equals(document, source);
    }

    void highlightSourceLine(int line) {
        sourceLine = line;
        if (loaded && !disposed) {
            evaluateJavascript("window.inkboard?.highlightSourceLine(" + revision + "," + line + ")", null);
        }
    }

    void mode(String next) {
        mode = next;
        if (loaded && !disposed) evaluateJavascript("window.inkboard?.mode(" + JSONObject.quote(mode) + ")", null);
    }

    void beginDiagramSelection(String label, ValueCallback<String> result) {
        if (!loaded || disposed) {
            result.onReceiveValue(null);
            return;
        }
        evaluateJavascript("window.inkboard?.beginDiagramSelection(" + JSONObject.quote(label) + ")", result);
    }

    void selectAllDiagrams() {
        evaluateJavascript("window.inkboard?.selectAllDiagrams()", null);
    }

    void selectedDiagrams(boolean nativeElements, ValueCallback<String> result) {
        evaluateJavascript("window.inkboard?.selectedDiagrams(" + nativeElements + ")", result);
    }

    void beginDiagramTransfer(ValueCallback<String> result) {
        evaluateJavascript("window.inkboard?.beginDiagramTransfer()", result);
    }

    void prepareDiagramTransfer(int index, ValueCallback<String> result) {
        evaluateJavascript("window.inkboard?.prepareDiagramTransfer(" + index + ")", result);
    }

    void readDiagramTransfer(int offset, int length, ValueCallback<String> result) {
        evaluateJavascript("window.inkboard?.readDiagramTransfer(" + offset + "," + length + ")", value -> {
            String chunk = null;
            if (value != null) {
                try {
                    Object decoded = new JSONTokener(value).nextValue();
                    if (decoded instanceof String) chunk = (String) decoded;
                } catch (JSONException invalid) {
                    android.util.Log.w("Inkboard", "Invalid Mermaid transfer chunk", invalid);
                }
            }
            result.onReceiveValue(chunk);
        });
    }

    void endDiagramTransfer() {
        if (!disposed) evaluateJavascript("window.inkboard?.endDiagramTransfer()", null);
    }

    void endDiagramSelection() {
        evaluateJavascript("window.inkboard?.endDiagramSelection()", null);
    }

    private void showDocument() {
        if (document == null || disposed) return;
        Locale locale = getResources().getConfiguration().getLocales().get(0);
        String error = getContext().getString(R.string.diagram_error);
        evaluateJavascript("window.inkboard?.open(" + JSONObject.quote(document) + ","
                + JSONObject.quote(locale.getLanguage()) + "," + JSONObject.quote(error) + ","
                + thumbnail + "," + JSONObject.quote(mode) + "," + mermaid + ","
                + revision + "," + sourceLine + ",{actualSize:"
                + JSONObject.quote(getContext().getString(R.string.diagram_actual_size)) + ",fit:"
                + JSONObject.quote(getContext().getString(R.string.diagram_fit_width)) + ",in:"
                + JSONObject.quote(getContext().getString(R.string.diagram_zoom_in)) + ",out:"
                + JSONObject.quote(getContext().getString(R.string.diagram_zoom_out)) + "})", null);
    }

    void dispose() {
        disposed = true;
        stopLoading();
        destroy();
    }

    private static WebResourceResponse blocked() {
        return new WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden",
                Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
    }
}
