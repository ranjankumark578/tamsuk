package com.shreeram.tamsuk;

import android.app.Activity;
import android.content.Intent;
import android.graphics.*;
import android.net.Uri;
import android.os.Bundle;
import android.print.*;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.*;
import androidx.core.content.FileProvider;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.*;
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions;
import org.json.*;
import java.io.File;

public class MainActivity extends Activity {
    private WebView web;
    private ValueCallback<Uri[]> picker;
    private Uri shot;
    private TextRecognizer reader;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        reader = TextRecognition.getClient(new DevanagariTextRecognizerOptions.Builder().build());
        web = new WebView(this);
                web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.addJavascriptInterface(new Bridge(), "AndroidOCR");
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (picker != null) picker.onReceiveValue(null);
                picker = cb;
                File f = new File(getCacheDir(), "shot" + System.currentTimeMillis() + ".jpg");
                shot = FileProvider.getUriForFile(MainActivity.this, getPackageName() + ".files", f);
                Intent camera = new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, shot)
                        .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                Intent gallery = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*");
                Intent chooser = Intent.createChooser(gallery, "नागरिकता")
                        .putExtra(Intent.EXTRA_INITIAL_INTENTS, new Intent[]{camera});
                startActivityForResult(chooser, 1);
                return true;
            }
        });
        /* keep the page clear of the status and navigation bars (Android 15 draws behind them) */
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.setFitsSystemWindows(true);
        root.setBackgroundColor(Color.rgb(15, 23, 42));
        root.addView(web);
        setContentView(root);
        web.loadUrl("file:///android_asset/index.html");
    }

    @Override protected void onActivityResult(int req, int result, Intent data) {
        if (req != 1 || picker == null) return;
        Uri[] picked = null;
        if (result == RESULT_OK)
            picked = new Uri[]{ data != null && data.getData() != null ? data.getData() : shot };
        picker.onReceiveValue(picked);
        picker = null;
    }

    /* back button: let the page close its own screen (photo crop) first, otherwise leave as usual */
    @Override public void onBackPressed() {
        web.evaluateJavascript("(window.__back && window.__back()) === true", v -> {
            if (!"true".equals(v)) MainActivity.super.onBackPressed();
        });
    }

    @Override protected void onDestroy() {
        if (reader != null) reader.close();
        super.onDestroy();
    }

    private class Bridge {
        @JavascriptInterface public void recognize(int id, String base64) {
            byte[] b = Base64.decode(base64, Base64.DEFAULT);
            Bitmap bmp = BitmapFactory.decodeByteArray(b, 0, b.length);
            if (bmp == null) reply(id, null, "photo", 0);
            else turn(id, bmp, 0, null, 0, 0);
        }
        @JavascriptInterface public void clearShots() {
            File[] files = getCacheDir().listFiles();
            if (files != null) for (File f : files) if (f.getName().startsWith("shot")) f.delete();
        }
        @JavascriptInterface public void print(String title) {
            runOnUiThread(() -> ((PrintManager) getSystemService(PRINT_SERVICE)).print(
                    title, web.createPrintDocumentAdapter(title),
                    new PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).build()));
        }
    }

    /* try each angle and keep the one with the most confident Nepali letters */
    private void turn(int id, Bitmap bmp, int i, JSONArray best, double bestScore, int bestAngle) {
        int[] angles = {0, 90, 270, 180};
        reader.process(InputImage.fromBitmap(bmp, angles[i])).addOnSuccessListener(text -> {
            JSONArray words = new JSONArray();
            double score = 0;
            try {
                for (Text.TextBlock block : text.getTextBlocks())
                    for (Text.Line line : block.getLines())
                        for (Text.Element e : line.getElements()) {
                            Point[] c = e.getCornerPoints();
                            if (c == null) continue;
                            JSONArray v = new JSONArray(), symbols = new JSONArray();
                            for (Point p : c) v.put(new JSONObject().put("x", p.x).put("y", p.y));
                            String t = e.getText();
                            for (int k = 0; k < t.length(); k++) {
                                symbols.put(new JSONObject().put("text", t.substring(k, k + 1)));
                                if (t.charAt(k) >= 0x0900 && t.charAt(k) <= 0x097F) score += e.getConfidence();
                            }
                            words.put(new JSONObject().put("confidence", e.getConfidence()).put("symbols", symbols)
                                    .put("boundingBox", new JSONObject().put("vertices", v)));
                        }
            } catch (JSONException ex) { reply(id, null, ex.getMessage(), 0); return; }
            boolean better = best == null || score > bestScore;
            JSONArray keep = better ? words : best;
            double top = better ? score : bestScore;
            int turned = better ? angles[i] : bestAngle;
            if (i < angles.length - 1 && top < 60) turn(id, bmp, i + 1, keep, top, turned);
            else reply(id, keep, null, turned);
        }).addOnFailureListener(e -> reply(id, null, e.getMessage(), 0));
    }

    private void reply(int id, JSONArray words, String error, int angle) {
        String js = "onOcr(" + id + "," + (words == null ? "null" : words.toString()) + ","
                + (error == null ? "null" : JSONObject.quote(error)) + "," + angle + ")";
        runOnUiThread(() -> web.evaluateJavascript(js, null));
    }
}
