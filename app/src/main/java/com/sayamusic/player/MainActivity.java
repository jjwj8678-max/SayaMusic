package com.sayamusic.player;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

public class MainActivity extends AppCompatActivity {
    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;

    private final ActivityResultLauncher<Intent> fileChooserLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (filePathCallback == null) return;
                Uri[] results = null;
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    Intent data = result.getData();
                    if (data.getClipData() != null) {
                        int count = data.getClipData().getItemCount();
                        results = new Uri[count];
                        for (int i = 0; i < count; i++) {
                            results[i] = data.getClipData().getItemAt(i).getUri();
                        }
                    } else if (data.getData() != null) {
                        results = new Uri[]{data.getData()};
                    }
                }
                filePathCallback.onReceiveValue(results);
                filePathCallback = null;
            });

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#1C150E"));
        setContentView(webView);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        settings.setUserAgentString(
                "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
        );

        webView.addJavascriptInterface(new SayaNativeBridge(), "SayaNative");
        webView.setWebViewClient(new WebViewClient());
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("audio/*");
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                fileChooserLauncher.launch(Intent.createChooser(intent, "اختر ملفاً صوتياً"));
                return true;
            }
        });

        String html = readAsset("index.html");
        webView.loadDataWithBaseURL("https://sayamusic.app/", html, "text/html", "UTF-8", null);
    }

    private String readAsset(String name) {
        try (InputStream is = getAssets().open(name);
             BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
            return sb.toString();
        } catch (Exception e) {
            return "<html><body style='background:#1C150E;color:#fff'>Error loading UI</body></html>";
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null) {
            webView.evaluateJavascript(
                    "(function(){ if(window.__sayaHandleBack && window.__sayaHandleBack()) return 'handled'; return 'exit'; })()",
                    val -> {
                        if (val == null || !val.contains("handled")) {
                            finish();
                        }
                    }
            );
        } else {
            super.onBackPressed();
        }
    }

    private static int parseDuration(String text) {
        if (text == null || text.isEmpty()) return 0;
        String[] parts = text.trim().split(":");
        try {
            if (parts.length == 2) {
                return Integer.parseInt(parts[0]) * 60 + Integer.parseInt(parts[1]);
            } else if (parts.length == 3) {
                return Integer.parseInt(parts[0]) * 3600 + Integer.parseInt(parts[1]) * 60 + Integer.parseInt(parts[2]);
            }
        } catch (Exception ignored) {}
        return 0;
    }

    private static class SayaNativeBridge {
        @JavascriptInterface
        public String searchYouTube(String query) {
            JSONArray out = new JSONArray();
            if (query == null || query.trim().isEmpty()) return out.toString();
            try {
                String urlStr = "https://www.youtube.com/results?search_query=" + URLEncoder.encode(query.trim(), "UTF-8");
                HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(12000);
                conn.setReadTimeout(12000);
                conn.setRequestProperty("User-Agent",
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36");
                conn.setRequestProperty("Accept-Language", "ar,en;q=0.9");

                StringBuilder html = new StringBuilder();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        html.append(line);
                    }
                }
                String page = html.toString();
                String marker = "var ytInitialData = ";
                int start = page.indexOf(marker);
                if (start == -1) {
                    marker = "ytInitialData = ";
                    start = page.indexOf(marker);
                }
                if (start == -1) return out.toString();
                start += marker.length();
                int end = page.indexOf(";</script>", start);
                if (end == -1) return out.toString();

                JSONObject rootObj = new JSONObject(page.substring(start, end));
                Set<String> seen = new HashSet<>();
                collectVideos(rootObj, out, seen);
            } catch (Exception ignored) {}
            return out.toString();
        }

        private void collectVideos(Object node, JSONArray out, Set<String> seen) {
            if (out.length() >= 18 || node == null) return;
            if (node instanceof JSONObject) {
                JSONObject obj = (JSONObject) node;
                if (obj.has("videoRenderer")) {
                    try {
                        JSONObject vr = obj.getJSONObject("videoRenderer");
                        String vid = vr.optString("videoId", "");
                        if (!vid.isEmpty() && !seen.contains(vid)) {
                            seen.add(vid);
                            String title = extractText(vr.optJSONObject("title"));
                            String artist = extractText(vr.optJSONObject("ownerText"));
                            if (artist.isEmpty()) artist = extractText(vr.optJSONObject("longBylineText"));
                            String durText = extractText(vr.optJSONObject("lengthText"));
                            int dur = parseDuration(durText);
                            if (!title.isEmpty()) {
                                JSONObject item = new JSONObject();
                                item.put("id", vid);
                                item.put("ytId", vid);
                                item.put("engine", "youtube");
                                item.put("title", title);
                                item.put("artist", artist.isEmpty() ? "Saya Music" : artist);
                                item.put("duration", dur);
                                item.put("artwork", "https://i.ytimg.com/vi/" + vid + "/hqdefault.jpg");
                                item.put("sourceUrl", "https://www.youtube.com/watch?v=" + vid);
                                out.put(item);
                            }
                        }
                    } catch (Exception ignored) {}
                }
                JSONArray names = obj.names();
                if (names != null) {
                    for (int i = 0; i < names.length(); i++) {
                        String k = names.optString(i);
                        collectVideos(obj.opt(k), out, seen);
                    }
                }
            } else if (node instanceof JSONArray) {
                JSONArray arr = (JSONArray) node;
                for (int i = 0; i < arr.length(); i++) {
                    collectVideos(arr.opt(i), out, seen);
                }
            }
        }

        private String extractText(JSONObject textObj) {
            if (textObj == null) return "";
            if (textObj.has("simpleText")) return textObj.optString("simpleText", "");
            JSONArray runs = textObj.optJSONArray("runs");
            if (runs != null && runs.length() > 0) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < runs.length(); i++) {
                    JSONObject r = runs.optJSONObject(i);
                    if (r != null) sb.append(r.optString("text", ""));
                }
                return sb.toString();
            }
            return "";
        }
    }
}
