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

public class MainActivity extends Activity {
    private WebView web;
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
            stopNoiseMeasurement();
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

        try {
            audioRecord = new AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                Math.max(bufferSize, 4096)
            );

            if (audioRecord.getState() != AudioRecord.STATE_INITIALIZED) {
                audioRecord.release();
                audioRecord = null;
                sendNoiseError("الميكروفون غير متاح");
                return;
            }

            audioRecord.startRecording();
            noiseRunning = true;

            web.evaluateJavascript(
                "window.onNoiseStarted && window.onNoiseStarted();", null
            );

            noiseThread = new Thread(() -> {
                short[] buffer = new short[2048];
                long lastUpdate = 0;

                while (noiseRunning && audioRecord != null) {
                    int count = audioRecord.read(buffer, 0, buffer.length);

                    if (count > 0) {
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
                        if (now - lastUpdate >= 400) {
                            final double level = db;
                            web.post(() -> web.evaluateJavascript(
                                "window.onNoiseUpdate && window.onNoiseUpdate("
                                + level + ");", null
                            ));
                            lastUpdate = now;
                        }
                    }
                }
            });

            noiseThread.start();

        } catch (Exception e) {
            stopNoiseMeasurement();
            sendNoiseError("تعذر تشغيل مقياس الصوت");
        }
    }

    private synchronized void stopNoiseMeasurement() {
        noiseRunning = false;

        if (audioRecord != null) {
            try {
                if (audioRecord.getRecordingState()
                        == AudioRecord.RECORDSTATE_RECORDING) {
                    audioRecord.stop();
                }
            } catch (Exception ignored) {}

            try {
                audioRecord.release();
            } catch (Exception ignored) {}

            audioRecord = null;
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
}
