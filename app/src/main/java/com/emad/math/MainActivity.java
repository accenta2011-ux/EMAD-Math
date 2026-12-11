package com.emad.math;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebSettings;
import android.print.PrintAttributes;
import android.print.PrintManager;
import android.print.PrintJob;
import android.util.Base64;
import java.security.SecureRandom;
import javax.crypto.spec.SecretKeySpec;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;


public class MainActivity extends Activity {
    private WebView web;
    private WebView printWebView;
    private PrintJob activePrintJob;
    private LocationManager locationManager;
    private LocationListener locationListener;
    private static final int GPS_PERMISSION = 100;
    private static final int AUDIO_PERMISSION = 101;

    private volatile boolean noiseRunning = false;
    private Thread noiseThread;
    private AudioRecord audioRecord;
    private volatile byte[] notesMasterKey = null;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);

        web = new WebView(this);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setAllowContentAccess(false);

        web.addJavascriptInterface(new AppBridge(), "AndroidGPS");
        web.setWebViewClient(new WebViewClient() {

            private boolean isAllowedAppPage(String url) {
                return "file:///android_asset/index.html".equals(url);
            }

            private android.webkit.WebResourceResponse blockedResource() {
                return new android.webkit.WebResourceResponse(
                    "text/plain",
                    "UTF-8",
                    403,
                    "Blocked",
                    java.util.Collections.emptyMap(),
                    new java.io.ByteArrayInputStream(new byte[0])
                );
            }

            @Override
            public boolean shouldOverrideUrlLoading(
                    WebView view, String url) {
                return !isAllowedAppPage(url);
            }

            @Override
            public boolean shouldOverrideUrlLoading(
                    WebView view,
                    android.webkit.WebResourceRequest request) {
                String url = request == null || request.getUrl() == null
                    ? null : request.getUrl().toString();
                return !isAllowedAppPage(url);
            }

            @Override
            public android.webkit.WebResourceResponse shouldInterceptRequest(
                    WebView view, String url) {
                return isAllowedAppPage(url) ? null : blockedResource();
            }

            @Override
            public android.webkit.WebResourceResponse shouldInterceptRequest(
                    WebView view,
                    android.webkit.WebResourceRequest request) {
                String url = request == null || request.getUrl() == null
                    ? null : request.getUrl().toString();
                return isAllowedAppPage(url) ? null : blockedResource();
            }
        });
        web.setWebChromeClient(new android.webkit.WebChromeClient() {
            @Override
            public boolean onJsConfirm(WebView view, String url, String message,
                                       android.webkit.JsResult result) {
                new android.app.AlertDialog.Builder(MainActivity.this)
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok,
                        (dialog, which) -> result.confirm())
                    .setNegativeButton(android.R.string.cancel,
                        (dialog, which) -> result.cancel())
                    .setOnCancelListener(dialog -> result.cancel())
                    .show();
                return true;
            }
        });
        web.setBackgroundColor(0xFFF2F5FA);
        setContentView(web);
        web.loadUrl("file:///android_asset/index.html");
    }

    private class AppBridge {
        @JavascriptInterface
        public void startGps() {
            runOnUiThread(() -> {
                if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                        != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(
                        new String[]{Manifest.permission.ACCESS_FINE_LOCATION},
                        GPS_PERMISSION
                    );
                } else {
                    startGpsUpdates();
                }
            });
        }

        @JavascriptInterface
        public void stopGps() {
            runOnUiThread(() -> stopGpsUpdates());
        }

        @JavascriptInterface
        public void startNoise() {
            runOnUiThread(() -> {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                        != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(
                        new String[]{Manifest.permission.RECORD_AUDIO},
                        AUDIO_PERMISSION
                    );
                } else {
                    startNoiseMeasurement();
                }
            });
        }

        @JavascriptInterface
        public void stopNoise() {
            runOnUiThread(() -> stopNoiseMeasurement());
        }

    @JavascriptInterface
    public void exportPdf(String content) {
        runOnUiThread(() -> {
            if (activePrintJob != null
                    && !activePrintJob.isCompleted()
                    && !activePrintJob.isCancelled()
                    && !activePrintJob.isFailed()) {
                return;
            }

            if (printWebView != null) {
                printWebView.stopLoading();
                printWebView.destroy();
                printWebView = null;
            }

            activePrintJob = null;
            printWebView = new WebView(MainActivity.this);

            String safeText = android.text.Html.escapeHtml(
                content == null ? "" : content
            );

            String html =
                "<html dir='rtl' lang='ar'><head><meta charset='UTF-8'>" +
                "<style>body{font-family:sans-serif;padding:24px;" +
                "direction:rtl;text-align:right;font-size:16px;}" +
                "pre{white-space:pre-wrap;word-wrap:break-word;" +
                "font-family:sans-serif;}</style></head>" +
                "<body><h2>EMAD Math - سجل العمليات</h2><pre>" +
                safeText + "</pre></body></html>";

            printWebView.setWebViewClient(new WebViewClient() {
                @Override
                public void onPageFinished(WebView view, String url) {
                    if (view != printWebView || isFinishing() || isDestroyed()) {
                        return;
                    }

                    try {
                        PrintManager manager = (PrintManager)
                            getSystemService(PRINT_SERVICE);

                        activePrintJob = manager.print(
                            "EMAD_Math_History",
                            view.createPrintDocumentAdapter(
                                "EMAD Math History"
                            ),
                            new PrintAttributes.Builder()
                                .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                                .setResolution(new PrintAttributes.Resolution(
                                    "pdf", "PDF", 300, 300
                                ))
                                .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                                .build()
                        );
                    } catch (Exception e) {
                        if (printWebView != null) {
                            printWebView.destroy();
                            printWebView = null;
                        }
                        activePrintJob = null;
                    }
                }
            });

            printWebView.loadDataWithBaseURL(
                null, html, "text/html", "UTF-8", null
            );
        });
    }

    @JavascriptInterface
    public boolean setupNotesPin(String pin) {
        if (pin == null || pin.length() < 6 || pin.length() > 12
                || !pin.matches("[0-9]{6,12}")) {
            return false;
        }
        try {
            return MainActivity.this.setupNotesSecurity(pin.toCharArray());
        } catch (Exception e) {
            return false;
        }
    }

    @JavascriptInterface
    public boolean unlockNotes(String pin) {
        if (pin == null || pin.length() < 6 || pin.length() > 12
                || !pin.matches("[0-9]{6,12}")) {
            return false;
        }
        try {
            return MainActivity.this.unlockNotesSecurity(pin.toCharArray());
        } catch (Exception e) {
            return false;
        }
    }



    @JavascriptInterface
    public boolean isNotesPinConfigured() {
        android.content.SharedPreferences prefs =
            MainActivity.this.getNotesSecurityPrefs();

        return prefs.contains("notes_salt")
            && prefs.contains("wrapped_master_key");
    }

    @JavascriptInterface
    public boolean isNotesSessionUnlocked() {
        return MainActivity.this.notesMasterKey != null;
    }

    @JavascriptInterface
    public String encryptNote(String noteId, String plainText) {
        try {
            return MainActivity.this.encryptLockedNote(noteId, plainText);
        } catch (Exception e) {
            return null;
        }
    }

    @JavascriptInterface
    public String decryptNote(String noteId, String encryptedData) {
        try {
            return MainActivity.this.decryptLockedNote(noteId, encryptedData);
        } catch (Exception e) {
            return null;
        }
    }


    }

    private android.content.SharedPreferences getNotesSecurityPrefs() {
        return getSharedPreferences("emad_notes_security", MODE_PRIVATE);
    }

    private boolean setupNotesSecurity(char[] pin) throws Exception {
        byte[] salt = null;
        byte[] masterKey = null;
        byte[] wrappingKey = null;

        try {
            android.content.SharedPreferences prefs =
                getNotesSecurityPrefs();

            if (prefs.contains("notes_salt")
                    || prefs.contains("wrapped_master_key")) {
                return false;
            }

            salt = generateNotesSalt();
            masterKey = new byte[32];
            new SecureRandom().nextBytes(masterKey);

            wrappingKey = deriveNotesKey(pin, salt);

            String wrappedKey = encryptNotesData(
                wrappingKey,
                Base64.encodeToString(masterKey, Base64.NO_WRAP)
            );

            boolean saved = prefs.edit()
                .putString("notes_salt",
                    Base64.encodeToString(salt, Base64.NO_WRAP))
                .putString("wrapped_master_key", wrappedKey)
                .commit();

            if (!saved) {
                throw new Exception("تعذر حفظ إعدادات الحماية");
            }

            synchronized (this) {
                if (notesMasterKey != null) {
                    java.util.Arrays.fill(notesMasterKey, (byte) 0);
                }
                notesMasterKey = masterKey;
                masterKey = null;
            }
            return true;

        } finally {
            if (wrappingKey != null) {
                java.util.Arrays.fill(wrappingKey, (byte) 0);
            }
            if (masterKey != null) {
                java.util.Arrays.fill(masterKey, (byte) 0);
            }
            if (pin != null) {
                java.util.Arrays.fill(pin, (char) 0);
            }
            if (salt != null) {
                java.util.Arrays.fill(salt, (byte) 0);
            }
        }
    }

    private boolean unlockNotesSecurity(char[] pin) throws Exception {
        byte[] wrappingKey = null;
        byte[] masterKey = null;
        byte[] salt = null;
        String encodedMasterKey = null;

        try {
            android.content.SharedPreferences prefs =
                getNotesSecurityPrefs();

            String saltText = prefs.getString("notes_salt", null);
            String wrappedKey = prefs.getString("wrapped_master_key", null);

            if (saltText == null || wrappedKey == null) {
                return false;
            }

            salt = Base64.decode(saltText, Base64.NO_WRAP);
            if (salt.length != 16) {
                throw new IllegalArgumentException("بيانات الحماية غير صالحة");
            }

            wrappingKey = deriveNotesKey(pin, salt);
            encodedMasterKey =
                decryptNotesData(wrappingKey, wrappedKey);

            masterKey = Base64.decode(
                encodedMasterKey, Base64.NO_WRAP
            );
            encodedMasterKey = null;

            if (masterKey.length != 32) {
                throw new IllegalArgumentException("المفتاح الرئيسي غير صالح");
            }

            synchronized (this) {
                if (notesMasterKey != null) {
                    java.util.Arrays.fill(notesMasterKey, (byte) 0);
                }
                notesMasterKey = masterKey;
                masterKey = null;
            }
            return true;

        } finally {
            encodedMasterKey = null;
            if (wrappingKey != null) {
                java.util.Arrays.fill(wrappingKey, (byte) 0);
            }
            if (masterKey != null) {
                java.util.Arrays.fill(masterKey, (byte) 0);
            }
            if (pin != null) {
                java.util.Arrays.fill(pin, (char) 0);
            }
            if (salt != null) {
                java.util.Arrays.fill(salt, (byte) 0);
            }
        }
    }

    private byte[] generateNotesSalt() {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        return salt;
    }

    private byte[] deriveNotesKey(char[] pin, byte[] salt)
            throws Exception {
        if (pin == null || pin.length < 6 || pin.length > 12
                || salt == null || salt.length != 16) {
            throw new IllegalArgumentException("بيانات PIN أو Salt غير صالحة");
        }

        byte[] passwordBytes = new byte[pin.length];
        byte[] saltBlock = new byte[salt.length + 4];
        byte[] u = null;
        byte[] derivedKey = new byte[32];
        boolean success = false;

        try {
            for (int i = 0; i < pin.length; i++) {
                if (pin[i] < '0' || pin[i] > '9') {
                    throw new IllegalArgumentException("PIN يجب أن يتكون من أرقام فقط");
                }
                passwordBytes[i] = (byte) pin[i];
            }

            System.arraycopy(salt, 0, saltBlock, 0, salt.length);
            saltBlock[salt.length + 3] = 1;

            javax.crypto.Mac mac =
                javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(passwordBytes, "HmacSHA256"));

            u = mac.doFinal(saltBlock);
            System.arraycopy(u, 0, derivedKey, 0, derivedKey.length);

            for (int iteration = 1; iteration < 150000; iteration++) {
                byte[] next = mac.doFinal(u);
                java.util.Arrays.fill(u, (byte) 0);
                u = next;

                for (int i = 0; i < derivedKey.length; i++) {
                    derivedKey[i] ^= u[i];
                }
            }

            success = true;
            return derivedKey;

        } finally {
            java.util.Arrays.fill(passwordBytes, (byte) 0);
            java.util.Arrays.fill(saltBlock, (byte) 0);

            if (u != null) {
                java.util.Arrays.fill(u, (byte) 0);
            }
            if (!success) {
                java.util.Arrays.fill(derivedKey, (byte) 0);
            }
        }
    }

    private String encryptNotesData(byte[] key, String plainText)
            throws Exception {
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        SecretKeySpec secretKey = new SecretKeySpec(key, "AES");
        GCMParameterSpec parameters = new GCMParameterSpec(128, iv);

        cipher.init(Cipher.ENCRYPT_MODE, secretKey, parameters);

        byte[] plainBytes = null;
        byte[] encrypted = null;

        try {
            plainBytes = plainText.getBytes(
                java.nio.charset.StandardCharsets.UTF_8
            );
            encrypted = cipher.doFinal(plainBytes);

            return Base64.encodeToString(iv, Base64.NO_WRAP) + ":"
                + Base64.encodeToString(encrypted, Base64.NO_WRAP);
        } finally {
            if (plainBytes != null) {
                java.util.Arrays.fill(plainBytes, (byte) 0);
            }
            if (encrypted != null) {
                java.util.Arrays.fill(encrypted, (byte) 0);
            }
        }
    }

    private String decryptNotesData(byte[] key, String encryptedData)
            throws Exception {
        String[] parts = encryptedData.split(":", 2);
        if (parts.length != 2) {
            throw new IllegalArgumentException("بيانات التشفير غير صالحة");
        }

        byte[] iv = null;
        byte[] encrypted = null;
        byte[] plainText = null;

        try {
            iv = Base64.decode(parts[0], Base64.NO_WRAP);
            encrypted = Base64.decode(parts[1], Base64.NO_WRAP);

            if (iv.length != 12 || encrypted.length < 16) {
                throw new IllegalArgumentException("بيانات التشفير غير صالحة");
            }

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            SecretKeySpec secretKey = new SecretKeySpec(key, "AES");
            GCMParameterSpec parameters = new GCMParameterSpec(128, iv);

            cipher.init(Cipher.DECRYPT_MODE, secretKey, parameters);

            plainText = cipher.doFinal(encrypted);

            return new String(
                plainText,
                java.nio.charset.StandardCharsets.UTF_8
            );

        } finally {
            if (plainText != null) {
                java.util.Arrays.fill(plainText, (byte) 0);
            }
            if (encrypted != null) {
                java.util.Arrays.fill(encrypted, (byte) 0);
            }
            if (iv != null) {
                java.util.Arrays.fill(iv, (byte) 0);
            }
        }
    }

    private synchronized String encryptLockedNote(
            String noteId, String plainText) throws Exception {

        if (notesMasterKey == null || noteId == null
                || noteId.isEmpty() || plainText == null) {
            throw new IllegalStateException("الحماية غير مفعلة أو البيانات غير صالحة");
        }

        byte[] iv = null;
        byte[] aad = null;
        byte[] plainBytes = null;
        byte[] encrypted = null;

        try {
            iv = new byte[12];
            new SecureRandom().nextBytes(iv);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            SecretKeySpec secretKey =
                new SecretKeySpec(notesMasterKey, "AES");
            GCMParameterSpec parameters = new GCMParameterSpec(128, iv);

            cipher.init(Cipher.ENCRYPT_MODE, secretKey, parameters);

            aad = ("EMAD-NOTE-v1:" + noteId).getBytes(
                java.nio.charset.StandardCharsets.UTF_8
            );
            cipher.updateAAD(aad);

            plainBytes = plainText.getBytes(
                java.nio.charset.StandardCharsets.UTF_8
            );
            encrypted = cipher.doFinal(plainBytes);

            return Base64.encodeToString(iv, Base64.NO_WRAP) + ":"
                + Base64.encodeToString(encrypted, Base64.NO_WRAP);

        } finally {
            if (plainBytes != null) {
                java.util.Arrays.fill(plainBytes, (byte) 0);
            }
            if (encrypted != null) {
                java.util.Arrays.fill(encrypted, (byte) 0);
            }
            if (iv != null) {
                java.util.Arrays.fill(iv, (byte) 0);
            }
            if (aad != null) {
                java.util.Arrays.fill(aad, (byte) 0);
            }
        }
    }

    private synchronized String decryptLockedNote(
            String noteId, String encryptedData) throws Exception {

        if (notesMasterKey == null || noteId == null
                || noteId.isEmpty() || encryptedData == null) {
            throw new IllegalStateException("الحماية غير مفعلة أو البيانات غير صالحة");
        }

        byte[] iv = null;
        byte[] encrypted = null;
        byte[] plainText = null;
        byte[] aad = null;

        try {
            String[] parts = encryptedData.split(":", 2);
            if (parts.length != 2) {
                throw new IllegalArgumentException("بيانات الملاحظة غير صالحة");
            }

            iv = Base64.decode(parts[0], Base64.NO_WRAP);
            encrypted = Base64.decode(parts[1], Base64.NO_WRAP);

            if (iv.length != 12 || encrypted.length < 16) {
                throw new IllegalArgumentException("بيانات التشفير غير صالحة");
            }

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            SecretKeySpec secretKey =
                new SecretKeySpec(notesMasterKey, "AES");
            GCMParameterSpec parameters = new GCMParameterSpec(128, iv);

            cipher.init(Cipher.DECRYPT_MODE, secretKey, parameters);

            aad = ("EMAD-NOTE-v1:" + noteId).getBytes(
                java.nio.charset.StandardCharsets.UTF_8
            );
            cipher.updateAAD(aad);

            plainText = cipher.doFinal(encrypted);

            return new String(
                plainText,
                java.nio.charset.StandardCharsets.UTF_8
            );

        } finally {
            if (plainText != null) {
                java.util.Arrays.fill(plainText, (byte) 0);
            }
            if (encrypted != null) {
                java.util.Arrays.fill(encrypted, (byte) 0);
            }
            if (iv != null) {
                java.util.Arrays.fill(iv, (byte) 0);
            }
            if (aad != null) {
                java.util.Arrays.fill(aad, (byte) 0);
            }
        }
    }

    private void startGpsUpdates() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            sendGpsError("إذن الموقع غير متاح");
            return;
        }

        try {
            if (!locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                sendGpsError("يرجى تشغيل GPS في الهاتف");
                return;
            }

            stopGpsUpdates();

            locationListener = new LocationListener() {
                @Override
                public void onLocationChanged(Location location) {
                    double kmh = location.getSpeed() * 3.6;
                    double accuracy = location.hasAccuracy()
                            ? location.getAccuracy() : -1;

                    web.post(() -> web.evaluateJavascript(
                        "window.onGpsUpdate && window.onGpsUpdate("
                        + kmh + "," + accuracy + ");", null
                    ));
                }

                @Override
                public void onProviderEnabled(String provider) {}

                @Override
                public void onProviderDisabled(String provider) {
                    sendGpsError("إشارة GPS متوقفة");
                }
            };

            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER, 1000, 0, locationListener
            );

            web.evaluateJavascript(
                "window.onGpsStarted && window.onGpsStarted();", null
            );

        } catch (SecurityException e) {
            sendGpsError("تعذر الوصول إلى الموقع");
        } catch (Exception e) {
            sendGpsError("تعذر تشغيل GPS");
        }
    }

    private void stopGpsUpdates() {
        if (locationManager != null && locationListener != null) {
            try {
                locationManager.removeUpdates(locationListener);
            } catch (SecurityException ignored) {}

            locationListener = null;
        }

        if (web != null) {
            web.evaluateJavascript(
                "window.onGpsStopped && window.onGpsStopped();", null
            );
        }
    }

    private void startNoiseMeasurement() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            sendNoiseError("إذن الميكروفون غير متاح");
            return;
        }

        if (noiseThread != null && noiseThread.isAlive()) {
            return;
        }

        stopNoiseMeasurement();

        int sampleRate = 44100;
        int bufferSize = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        );

        if (bufferSize <= 0) {
            sendNoiseError("تعذر تهيئة الميكروفون");
            return;
        }

        AudioRecord recorder = null;

        try {
            recorder = new AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                Math.max(bufferSize, 4096)
            );

            if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
                recorder.release();
                sendNoiseError("الميكروفون غير متاح");
                return;
            }

            recorder.startRecording();

            if (recorder.getRecordingState()
                    != AudioRecord.RECORDSTATE_RECORDING) {
                recorder.release();
                sendNoiseError("تعذر بدء تسجيل الصوت");
                return;
            }

            final AudioRecord activeRecorder = recorder;
            audioRecord = activeRecorder;
            noiseRunning = true;

            web.evaluateJavascript(
                "window.onNoiseStarted && window.onNoiseStarted();", null
            );

            Thread worker = new Thread(() -> {
                short[] buffer = new short[2048];
                long lastUpdate = 0;

                try {
                    while (noiseRunning && audioRecord == activeRecorder) {
                        int count = activeRecorder.read(
                            buffer, 0, buffer.length
                        );

                        if (count <= 0) {
                            if (!noiseRunning
                                    || audioRecord != activeRecorder) {
                                break;
                            }
                            continue;
                        }

                        double sum = 0;
                        for (int i = 0; i < count; i++) {
                            double value = buffer[i];
                            sum += value * value;
                        }

                        double rms = Math.sqrt(sum / count);
                        double db = rms > 0
                            ? 90 + 20 * Math.log10(rms / 32768.0)
                            : 0;

                        db = Math.max(0, Math.min(120, db));

                        long now = System.currentTimeMillis();

                        if (now - lastUpdate >= 400 && web != null) {
                            final double level = db;
                            web.post(() -> {
                                if (web != null && noiseRunning
                                        && audioRecord == activeRecorder) {
                                    web.evaluateJavascript(
                                        "window.onNoiseUpdate && window.onNoiseUpdate("
                                        + level + ");", null
                                    );
                                }
                            });
                            lastUpdate = now;
                        }
                    }
                } catch (Exception ignored) {
                } finally {
                    try {
                        activeRecorder.release();
                    } catch (Exception ignored) {}

                    synchronized (MainActivity.this) {
                        if (audioRecord == activeRecorder) {
                            audioRecord = null;
                            noiseRunning = false;
                        }

                        if (noiseThread == Thread.currentThread()) {
                            noiseThread = null;
                        }
                    }
                }
            });

            noiseThread = worker;
            worker.start();

        } catch (Exception e) {
            noiseRunning = false;
            audioRecord = null;

            if (recorder != null) {
                try {
                    if (recorder.getRecordingState()
                            == AudioRecord.RECORDSTATE_RECORDING) {
                        recorder.stop();
                    }
                } catch (Exception ignored) {}

                try {
                    recorder.release();
                } catch (Exception ignored) {}
            }

            sendNoiseError("تعذر تشغيل مقياس الصوت");
        }
    }

    private void stopNoiseMeasurement() {
        AudioRecord recorder;
        Thread thread;

        synchronized (this) {
            noiseRunning = false;
            recorder = audioRecord;
            thread = noiseThread;
        }

        if (recorder != null) {
            try {
                if (recorder.getRecordingState()
                        == AudioRecord.RECORDSTATE_RECORDING) {
                    recorder.stop();
                }
            } catch (Exception ignored) {}
        }

        if (thread != null && thread != Thread.currentThread()) {
            try {
                thread.join(1500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        synchronized (this) {
            if (thread == null || !thread.isAlive()) {
                if (audioRecord == recorder) {
                    audioRecord = null;
                }
                if (noiseThread == thread) {
                    noiseThread = null;
                }
            }
        }

        if (web != null) {
            web.evaluateJavascript(
                "window.onNoiseStopped && window.onNoiseStopped();", null
            );
        }
    }

    private void sendGpsError(String message) {
        if (web != null) {
            web.post(() -> web.evaluateJavascript(
                "window.onGpsError && window.onGpsError('"
                + message + "');", null
            ));
        }
    }

    private void sendNoiseError(String message) {
        if (web != null) {
            web.post(() -> web.evaluateJavascript(
                "window.onNoiseError && window.onNoiseError('"
                + message + "');", null
            ));
        }
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            if (requestCode == GPS_PERMISSION) {
                startGpsUpdates();
            } else if (requestCode == AUDIO_PERMISSION) {
                startNoiseMeasurement();
            }
        } else if (requestCode == AUDIO_PERMISSION) {
            sendNoiseError("لم يتم منح إذن الميكروفون");
        } else if (requestCode == GPS_PERMISSION) {
            sendGpsError("لم يتم منح إذن الموقع");
        }
    }

    @Override
    protected void onPause() {
        stopGpsUpdates();
        stopNoiseMeasurement();

        synchronized (this) {
            if (notesMasterKey != null) {
                java.util.Arrays.fill(notesMasterKey, (byte) 0);
                notesMasterKey = null;
            }
        }

        super.onPause();
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) {
            web.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        stopGpsUpdates();
        stopNoiseMeasurement();

        if (printWebView != null) {
            printWebView.stopLoading();
            printWebView.destroy();
            printWebView = null;
        }

        if (web != null) {
            web.stopLoading();
            web.destroy();
            web = null;
        }

        synchronized (this) {
            if (notesMasterKey != null) {
                java.util.Arrays.fill(notesMasterKey, (byte) 0);
                notesMasterKey = null;
            }
        }

        super.onDestroy();
    }
}
