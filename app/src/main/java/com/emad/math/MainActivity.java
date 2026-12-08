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

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);

        web = new WebView(this);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(false);

        web.addJavascriptInterface(new AppBridge(), "AndroidGPS");
        web.setWebViewClient(new WebViewClient());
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

        super.onDestroy();
    }
}
