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
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import android.content.SharedPreferences;

public class MainActivity extends Activity {
    private WebView web;
    private ValueCallback<Uri[]> picker;
    private Uri shot;
    private PermissionRequest waiting;
    private TextRecognizer reader;
    private SharedPreferences prefs;
    private String recoveredB64;   /* camera result that arrived after Android recreated the app */
    private int recoveredIdx = -1;
    private boolean pageReady;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("cam", MODE_PRIVATE);
        reader = TextRecognition.getClient(new DevanagariTextRecognizerOptions.Builder().build());
        web = new WebView(this);
                web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.addJavascriptInterface(new Bridge(), "AndroidOCR");
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView v, String url) {
                pageReady = true;
                deliverRecovered();
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (picker != null) picker.onReceiveValue(null);
                picker = cb;
                /* CAMERA is declared in the manifest, so the camera intent also needs it granted */
                if (hasCamera()) openChooser();
                else requestPermissions(new String[]{android.Manifest.permission.CAMERA}, 3);
                return true;
            }

            @Override public void onPermissionRequest(PermissionRequest r) {
                runOnUiThread(() -> {
                    boolean video = java.util.Arrays.asList(r.getResources()).contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE);
                    if (!video) { r.deny(); return; }
                    if (hasCamera()) r.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
                    else {
                        if (waiting != null) waiting.deny();
                        waiting = r;
                        requestPermissions(new String[]{android.Manifest.permission.CAMERA}, 2);
                    }
                });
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

    private boolean hasCamera() {
        return checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    private void openChooser() {
        Intent gallery = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*");
        Intent chooser = Intent.createChooser(gallery, "नागरिकता");
        if (hasCamera()) {
            File f = new File(getCacheDir(), "shot" + System.currentTimeMillis() + ".jpg");
            shot = FileProvider.getUriForFile(this, getPackageName() + ".files", f);
            prefs.edit().putString("file", f.getAbsolutePath()).apply();
            Intent camera = new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, shot)
                    .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, new Intent[]{camera});
        }
        startActivityForResult(chooser, 1);
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        if (req == 3 && picker != null) openChooser();
        if (req == 2 && waiting != null) {
            if (hasCamera()) waiting.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
            else waiting.deny();
            waiting = null;
        }
    }

    @Override protected void onActivityResult(int req, int result, Intent data) {
        if (req == 4) {
            if (result != RESULT_OK || data == null || data.getData() == null) return;
            try (InputStream in = new java.io.FileInputStream(prefs.getString("export", ""));
                 java.io.OutputStream out = getContentResolver().openOutputStream(data.getData())) {
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                toast("सेभ भयो");
            } catch (Exception e) { toast("सेभ हुन सकेन"); }
            return;
        }
        if (req != 1) return;
        if (picker == null) {
            /* the app was killed and rebuilt while the camera was open: hand the photo to the field that asked for it */
            if (result == RESULT_OK) {
                try {
                    Bitmap bmp = null;
                    if (data != null && data.getData() != null) {
                        try (InputStream in = getContentResolver().openInputStream(data.getData())) { bmp = decodeSmall(in, null); }
                    } else {
                        String path = prefs.getString("file", null);
                        if (path != null) bmp = decodeSmall(null, path);
                    }
                    if (bmp != null) {
                        ByteArrayOutputStream o = new ByteArrayOutputStream();
                        bmp.compress(Bitmap.CompressFormat.JPEG, 92, o);
                        recoveredB64 = Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP);
                        recoveredIdx = prefs.getInt("idx", -1);
                        deliverRecovered();
                    }
                } catch (Exception ignored) {}
            }
            return;
        }
        Uri[] picked = null;
        if (result == RESULT_OK)
            picked = new Uri[]{ data != null && data.getData() != null ? data.getData() : shot };
        picker.onReceiveValue(picked);
        picker = null;
    }

    private Bitmap decodeSmall(InputStream in, String path) throws java.io.IOException {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        byte[] bytes = null;
        if (in != null) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            bytes = bo.toByteArray();
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
        } else BitmapFactory.decodeFile(path, o);
        int s = 1;
        while (Math.max(o.outWidth, o.outHeight) / s > 3072) s *= 2;
        o.inJustDecodeBounds = false; o.inSampleSize = s;
        Bitmap b = bytes != null ? BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o) : BitmapFactory.decodeFile(path, o);
        if (b == null) return null;
        try {   /* camera photos are often stored sideways with an EXIF flag */
            android.media.ExifInterface ex = bytes != null ? new android.media.ExifInterface(new java.io.ByteArrayInputStream(bytes)) : new android.media.ExifInterface(path);
            int r = ex.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1), deg = r == 6 ? 90 : r == 3 ? 180 : r == 8 ? 270 : 0;
            if (deg != 0) { Matrix m = new Matrix(); m.postRotate(deg); b = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true); }
        } catch (Exception ignored) {}
        return b;
    }

    private void deliverRecovered() {
        if (!pageReady || recoveredB64 == null) return;
        final String b64 = recoveredB64; final int idx = recoveredIdx;
        recoveredB64 = null;
        /* give the page a moment to restore its saved form first */
        web.postDelayed(() -> web.evaluateJavascript("window.__deliverShot&&window.__deliverShot(" + idx + ",'" + b64 + "')", null), 1200);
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

    private void toast(String text) {
        runOnUiThread(() -> android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_LONG).show());
    }

    private class Bridge {
        @JavascriptInterface public void recognize(int id, String base64) {
            byte[] b = Base64.decode(base64, Base64.DEFAULT);
            Bitmap bmp = BitmapFactory.decodeByteArray(b, 0, b.length);
            if (bmp == null) reply(id, null, "photo", 0);
            else turn(id, bmp, 0, null, 0, 0);
        }
        @JavascriptInterface public void rememberInput(int idx) { prefs.edit().putInt("idx", idx).apply(); }
        @JavascriptInterface public void clearShots() {
            File[] files = getCacheDir().listFiles();
            if (files != null) for (File f : files) if (f.getName().startsWith("shot")) f.delete();
        }
        @JavascriptInterface public void exportFile(String name, String base64, boolean share) {
            try {
                String safe = name.replaceAll("[^A-Za-z0-9._ -]", "_");
                File f = new File(getCacheDir(), safe);
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(f)) { out.write(Base64.decode(base64, Base64.DEFAULT)); }
                String type = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
                runOnUiThread(() -> {
                    if (share) {
                        Uri uri = FileProvider.getUriForFile(MainActivity.this, getPackageName() + ".files", f);
                        Intent send = new Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        send.setClipData(android.content.ClipData.newRawUri(safe, uri));
                        startActivity(Intent.createChooser(send, safe).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
                    } else {
                        prefs.edit().putString("export", f.getAbsolutePath()).apply();
                        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                                .setType(type).putExtra(Intent.EXTRA_TITLE, safe), 4);
                    }
                });
            } catch (Exception e) { toast("फाइल बनाउन सकिएन"); }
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
