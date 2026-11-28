package de.inkboard;

import android.content.Context;
import android.net.Uri;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.Locale;

final class MarkdownWebView extends WebView {
    private static final String HOST = "appassets.androidplatform.net";
    private boolean loaded;
    private boolean disposed;
    private String document;
    private String mode = "preview";
    private final boolean thumbnail;

    MarkdownWebView(Context context, boolean thumbnail) {
        super(context);
        this.thumbnail = thumbnail;
        setBackgroundColor(android.graphics.Color.WHITE);
        getSettings().setJavaScriptEnabled(true);
        getSettings().setAllowFileAccess(false);
        getSettings().setAllowContentAccess(false);
        getSettings().setSupportMultipleWindows(false);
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

    void show(String source) {
        document = source;
        if (loaded) showDocument();
    }

    void mode(String next) {
        mode = next;
        if (loaded && !disposed) evaluateJavascript("window.inkboard?.mode(" + JSONObject.quote(mode) + ")", null);
    }

    private void showDocument() {
        if (document == null || disposed) return;
        Locale locale = getResources().getConfiguration().getLocales().get(0);
        String error = getContext().getString(R.string.diagram_error);
        evaluateJavascript("window.inkboard?.open(" + JSONObject.quote(document) + ","
                + JSONObject.quote(locale.getLanguage()) + "," + JSONObject.quote(error) + ","
                + thumbnail + "," + JSONObject.quote(mode) + ")", null);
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
