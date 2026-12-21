package net.sharkpp.android.scootback;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.PixelFormat;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.media.FaceDetector;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.util.Size;
import android.view.Gravity;
import android.view.Surface;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.Set;

/**
 * Foreground service that watches the front camera (face size) and the
 * proximity sensor, and shows a warning banner / black overlay when the
 * face is closer than the configured threshold.
 *
 * Distance is estimated from the eye distance reported by the built-in
 * android.media.FaceDetector, relative to a user calibration point:
 *   estimatedCm = calibDistCm * calibRatio / currentRatio
 * No image is stored or sent anywhere; frames are processed in memory.
 */
public class GuardService extends Service implements SensorEventListener {

    public static final String ACTION_STOP = "net.sharkpp.android.scootback.STOP";
    public static final String ACTION_HIDE_OVERLAY =
            "net.sharkpp.android.scootback.HIDE_OVERLAY";
    public static final String PREFS = "scootback";

    /**
     * Whether the user left monitoring on. Persisted so a reboot or an
     * app update (which kill the service) can be told apart from an
     * explicit stop; BootReceiver uses it to offer resuming. Defaults
     * to false: versions before this flag existed recorded nothing, so
     * monitoring must be started once after updating for it to apply.
     */
    public static boolean monitoringDesired(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean("monitoringDesired", false);
    }

    public static void setMonitoringDesired(Context context, boolean desired) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean("monitoringDesired", desired).apply();
    }

    // Live state read by MainActivity (same process).
    public static volatile boolean running = false;
    public static volatile String status = "停止中";
    public static volatile float currentRatio = 0f;      // eye distance / image width
    public static volatile float estimatedCm = -1f;
    public static volatile float faceConfidence = 0f;
    public static volatile float proximityCm = -1f;
    public static volatile float lightLux = -1f;
    public static volatile boolean tooClose = false;
    public static volatile String foregroundPackage = "";
    public static volatile String matchedTarget = "";
    public static volatile String foregroundClass = "";
    public static volatile boolean monitoringActive = false;
    /** True while MainActivity is visible: distance measurement always runs
     *  then (overlay suppressed), regardless of target-app settings. */
    public static volatile boolean uiVisible = false;

    private static final int NOTIF_ID = 1;
    private static final String CHANNEL_ID = "scootback";
    private static final long FRAME_INTERVAL_MS = 250;
    private static final long TRIGGER_SUSTAIN_MS = 800;
    private static final long CLEAR_SUSTAIN_MS = 500;
    private static final long NO_FACE_CLEAR_MS = 3000;
    private static final long ESCALATE_MS = 3000;

    private SharedPreferences prefs;
    private Handler mainHandler;
    private HandlerThread cameraThread;
    private Handler cameraHandler;
    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private ImageReader imageReader;
    private int sensorOrientation = 270;

    private SensorManager sensorManager;
    private WindowManager windowManager;
    private View overlayView;
    private TextView debugOverlayView;
    private boolean overlayBlack = false;

    private long lastFrameAt = 0;
    private long lastFaceAt = 0;
    private long closeSince = 0;
    private long farSince = 0;
    private long tooCloseSince = 0;
    private float smoothedRatio = 0f;
    private boolean proximityNear = false;
    private boolean cameraActive = false;
    private long lastCameraFailAt = 0;
    private long lastUsageQueryAt = 0;
    private long lastUsageCheckAt = 0;
    private long proximityNearSince = 0;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            updateMonitoringGate();
            if (monitoringActive) evaluate();
            if (running) mainHandler.postDelayed(this, 500);
        }
    };

    /** Camera runs only while a selected target app is in the foreground
     *  (or always, when target-only mode is off). */
    private Boolean lastGateShould = null;

    private void updateMonitoringGate() {
        try {
            updateMonitoringGateInner();
        } catch (Exception e) {
            DiagLog.log("gate error: " + e);
            status = "監視判定エラー: " + e.getMessage();
        }
    }

    private void updateMonitoringGateInner() {
        boolean targetOnly = prefs.getBoolean("targetOnly", true);
        boolean should;
        if (uiVisible) {
            // Own UI on screen: always measure distance, never overlay,
            // so settings stay usable. Status is shown in the UI instead.
            if (hasUsageAccess()) updateForegroundPackage();
            should = true;
            hideOverlay();
            if (cameraActive) status = "監視中（この画面では測定のみ）";
        } else if (!targetOnly) {
            should = true;
        } else {
            Set<String> targets = prefs.getStringSet("targetPackages", null);
            if (targets == null || targets.isEmpty()) {
                should = false;
                status = "対象アプリが未選択です";
            } else if (!hasUsageAccess()) {
                should = false;
                status = "使用状況アクセスが必要です";
            } else {
                updateForegroundPackage();
                // Own app counts as monitored so calibration/live view work;
                // the overlay itself is suppressed while our UI is foreground.
                matchedTarget = matchTarget(targets, foregroundPackage);
                should = !matchedTarget.isEmpty()
                        || getPackageName().equals(foregroundPackage);
                if (!should) status = "待機中（対象アプリ外）";
            }
        }
        if (should && !cameraActive
                && System.currentTimeMillis() - lastCameraFailAt > 5000) {
            startCamera();
        } else if (!should && cameraActive) {
            closeCamera();
            hideOverlay();
            tooClose = false;
            currentRatio = 0f;
            smoothedRatio = 0f;
            estimatedCm = -1f;
            faceConfidence = 0f;
        }
        if (should && cameraActive && !uiVisible
                && status.contains("測定のみ")) {
            status = "監視中";
        }
        monitoringActive = should && cameraActive;
        updateDebugOverlay();
        if (lastGateShould == null || lastGateShould != should) {
            lastGateShould = should;
            DiagLog.log("gate should=" + should + " fg=" + foregroundPackage
                    + " cameraActive=" + cameraActive + " status=" + status);
        }
    }


    /** Returns the selected target that the foreground package matches,
     *  or "". WebAPKs (org.chromium.webapk.*) run inside Chrome, so
     *  usage events report com.android.chrome as the foreground package
     *  while one is open. Plain Chrome must not match, so the WebAPK
     *  case additionally requires the foreground activity class to be
     *  Chrome's WebApkActivity/WebappActivity (usage events carry the
     *  class name). Which WebAPK it is cannot be told apart, so any
     *  selected WebAPK matches while any WebAPK is in front. */
    private String matchTarget(Set<String> targets, String fg) {
        if (fg == null || fg.isEmpty()) return "";
        if (targets.contains(fg)) return fg;
        if ("com.android.chrome".equals(fg)
                && (foregroundClass.contains("WebApkActivity")
                        || foregroundClass.contains("WebappActivity"))) {
            for (String t : targets) {
                if (t.startsWith("org.chromium.webapk.")) return t;
            }
        }
        return "";
    }

    private boolean hasUsageAccess() {
        try {
            AppOpsManager aom = (AppOpsManager) getSystemService(Context.APP_OPS_SERVICE);
            int mode = aom.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(), getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) {
            return false;
        }
    }

    private void updateForegroundPackage() {
        long now = System.currentTimeMillis();
        if (now - lastUsageCheckAt < 1000) return;
        lastUsageCheckAt = now;
        try {
            UsageStatsManager usm = (UsageStatsManager)
                    getSystemService(Context.USAGE_STATS_SERVICE);
            long begin = lastUsageQueryAt == 0 ? now - 5 * 60 * 1000 : lastUsageQueryAt;
            UsageEvents events = usm.queryEvents(begin, now);
            UsageEvents.Event event = new UsageEvents.Event();
            while (events.hasNextEvent()) {
                events.getNextEvent(event);
                int type = event.getEventType();
                if (type == UsageEvents.Event.ACTIVITY_RESUMED) {
                    foregroundPackage = event.getPackageName();
                    foregroundClass = event.getClassName() == null
                            ? "" : event.getClassName();
                } else if (type == UsageEvents.Event.ACTIVITY_PAUSED
                        && event.getPackageName().equals(foregroundPackage)) {
                    foregroundPackage = "";
                    foregroundClass = "";
                }
            }
            lastUsageQueryAt = now;
        } catch (Exception e) {
            status = "前面アプリ取得エラー: " + e.getMessage();
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        DiagLog.init(this);
        DiagLog.log("GuardService onCreate");
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        mainHandler = new Handler(Looper.getMainLooper());
        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_HIDE_OVERLAY.equals(intent.getAction())) {
            hideOverlay();
            return START_STICKY;
        }
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            setMonitoringDesired(this, false);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (running) return START_STICKY;
        DiagLog.log("GuardService onStartCommand");
        running = true;
        status = "起動中";
        startForegroundWithNotification();
        registerSensors();
        lastUsageQueryAt = 0;
        foregroundPackage = "";
        mainHandler.post(tick);
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        DiagLog.log("GuardService onTaskRemoved");
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        DiagLog.log("GuardService onDestroy");
        running = false;
        status = "停止中";
        tooClose = false;
        monitoringActive = false;
        mainHandler.removeCallbacks(tick);
        hideOverlay();
        hideDebugOverlay();
        if (sensorManager != null) sensorManager.unregisterListener(this);
        closeCamera();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ---------- notification ----------

    private void startForegroundWithNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "ちょこっとさがって！", NotificationManager.IMPORTANCE_LOW);
            nm.createNotificationChannel(ch);
        }
        Intent stopIntent = new Intent(this, GuardService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 0, stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(this, 1, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("ちょこっとさがって！ 監視中")
                .setContentText("対象アプリの使用中だけ前面カメラで距離を見ます（画像は保存されません）")
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentIntent(openPi)
                .addAction(new Notification.Action.Builder(
                        android.graphics.drawable.Icon.createWithResource(
                                this, android.R.drawable.ic_menu_close_clear_cancel),
                        "停止", stopPi).build())
                .setOngoing(true)
                .build();
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                // FOREGROUND_SERVICE_TYPE_CAMERA = 64
                startForeground(NOTIF_ID, n, 64);
            } else {
                startForeground(NOTIF_ID, n);
            }
            DiagLog.log("startForeground ok");
        } catch (Exception e) {
            DiagLog.log("startForeground(camera) failed: " + e);
            try {
                startForeground(NOTIF_ID, n);
                DiagLog.log("startForeground fallback ok");
            } catch (Exception e2) {
                DiagLog.log("startForeground fallback failed: " + e2);
                status = "フォアグラウンド開始エラー: " + e2.getMessage();
            }
        }
    }

    // ---------- sensors ----------

    private void registerSensors() {
        Sensor prox = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY);
        if (prox != null) {
            sensorManager.registerListener(this, prox, SensorManager.SENSOR_DELAY_NORMAL);
        }
        Sensor light = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT);
        if (light != null) {
            sensorManager.registerListener(this, light, SensorManager.SENSOR_DELAY_NORMAL);
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.sensor.getType() == Sensor.TYPE_PROXIMITY) {
            proximityCm = event.values[0];
            boolean near = proximityCm <= 2.0f;
            if (near && !proximityNear) proximityNearSince = System.currentTimeMillis();
            proximityNear = near;
        } else if (event.sensor.getType() == Sensor.TYPE_LIGHT) {
            lightLux = event.values[0];
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    // ---------- camera ----------

    private void startCamera() {
        cameraActive = true;
        if (checkSelfPermission(android.Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            status = "カメラ権限がありません";
            cameraActive = false;
            lastCameraFailAt = System.currentTimeMillis();
            return;
        }
        cameraThread = new HandlerThread("scootback-camera");
        cameraThread.start();
        cameraHandler = new Handler(cameraThread.getLooper());
        CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
        try {
            String frontId = null;
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics cc = cm.getCameraCharacteristics(id);
                Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_FRONT) {
                    frontId = id;
                    Integer so = cc.get(CameraCharacteristics.SENSOR_ORIENTATION);
                    if (so != null) sensorOrientation = so;
                    Size size = chooseSize(cc);
                    imageReader = ImageReader.newInstance(
                            size.getWidth(), size.getHeight(), ImageFormat.YUV_420_888, 2);
                    break;
                }
            }
            if (frontId == null) {
                status = "前面カメラが見つかりません";
                cameraActive = false;
                lastCameraFailAt = System.currentTimeMillis();
                return;
            }
            imageReader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
                @Override public void onImageAvailable(ImageReader reader) {
                    Image image = null;
                    try {
                        image = reader.acquireLatestImage();
                        if (image == null) return;
                        long now = System.currentTimeMillis();
                        if (now - lastFrameAt < FRAME_INTERVAL_MS) return;
                        lastFrameAt = now;
                        processFrame(image);
                    } catch (Exception e) {
                        status = "フレーム処理エラー: " + e.getMessage();
                    } finally {
                        if (image != null) image.close();
                    }
                }
            }, cameraHandler);
            cm.openCamera(frontId, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice camera) {
                    DiagLog.log("camera onOpened");
                    cameraDevice = camera;
                    createSession();
                }
                @Override public void onDisconnected(CameraDevice camera) {
                    DiagLog.log("camera onDisconnected");
                    status = "カメラ切断（他アプリが使用中？）";
                    camera.close();
                    cameraDevice = null;
                    cameraActive = false;
                    lastCameraFailAt = System.currentTimeMillis();
                }
                @Override public void onError(CameraDevice camera, int error) {
                    DiagLog.log("camera onError " + error);
                    status = "カメラエラー: " + error;
                    camera.close();
                    cameraDevice = null;
                    cameraActive = false;
                    lastCameraFailAt = System.currentTimeMillis();
                }
            }, cameraHandler);
            status = "カメラ起動中";
        } catch (CameraAccessException | SecurityException e) {
            status = "カメラを開けません: " + e.getMessage();
            cameraActive = false;
            lastCameraFailAt = System.currentTimeMillis();
        }
    }

    private Size chooseSize(CameraCharacteristics cc) {
        android.hardware.camera2.params.StreamConfigurationMap map =
                cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        if (map != null) {
            Size[] sizes = map.getOutputSizes(ImageFormat.YUV_420_888);
            if (sizes != null) {
                Size best = null;
                for (Size s : sizes) {
                    if (s.getWidth() == 640 && s.getHeight() == 480) return s;
                    if (s.getWidth() >= 320 && s.getWidth() <= 800) {
                        if (best == null || s.getWidth() < best.getWidth()) best = s;
                    }
                }
                if (best != null) return best;
            }
        }
        return new Size(640, 480);
    }

    private void createSession() {
        try {
            Surface surface = imageReader.getSurface();
            cameraDevice.createCaptureSession(
                    Collections.singletonList(surface),
                    new CameraCaptureSession.StateCallback() {
                        @Override public void onConfigured(CameraCaptureSession session) {
                            captureSession = session;
                            try {
                                CaptureRequest.Builder b = cameraDevice.createCaptureRequest(
                                        CameraDevice.TEMPLATE_PREVIEW);
                                b.addTarget(surface);
                                session.setRepeatingRequest(b.build(), null, cameraHandler);
                                DiagLog.log("camera session configured, streaming");
                                status = "監視中";
                            } catch (CameraAccessException e) {
                                status = "撮影開始エラー: " + e.getMessage();
                            }
                        }
                        @Override public void onConfigureFailed(CameraCaptureSession session) {
                            DiagLog.log("camera onConfigureFailed");
                            status = "カメラセッション設定失敗";
                        }
                    }, cameraHandler);
        } catch (CameraAccessException e) {
            status = "カメラセッションエラー: " + e.getMessage();
        }
    }

    private void closeCamera() {
        cameraActive = false;
        try {
            if (captureSession != null) captureSession.close();
        } catch (Exception ignored) {
        }
        captureSession = null;
        try {
            if (cameraDevice != null) cameraDevice.close();
        } catch (Exception ignored) {
        }
        cameraDevice = null;
        try {
            if (imageReader != null) imageReader.close();
        } catch (Exception ignored) {
        }
        imageReader = null;
        if (cameraThread != null) cameraThread.quitSafely();
        cameraThread = null;
    }

    /** Y plane -> grayscale bitmap -> rotate upright -> FaceDetector. */
    private void processFrame(Image image) {
        int w = image.getWidth();
        int h = image.getHeight();
        Image.Plane yPlane = image.getPlanes()[0];
        ByteBuffer buf = yPlane.getBuffer();
        int rowStride = yPlane.getRowStride();
        int pixelStride = yPlane.getPixelStride();
        int[] pixels = new int[w * h];
        byte[] row = new byte[rowStride];
        for (int y = 0; y < h; y++) {
            buf.position(y * rowStride);
            int len = Math.min(rowStride, buf.remaining());
            buf.get(row, 0, len);
            for (int x = 0; x < w; x++) {
                int v = row[x * pixelStride] & 0xff;
                pixels[y * w + x] = 0xff000000 | (v << 16) | (v << 8) | v;
            }
        }
        Bitmap bmp = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.RGB_565);

        int rotation = 0;
        try {
            int r = windowManager.getDefaultDisplay().getRotation();
            rotation = r * 90;
        } catch (Exception ignored) {
        }
        int degrees = (sensorOrientation + rotation) % 360;
        if (degrees != 0) {
            Matrix m = new Matrix();
            m.postRotate(degrees);
            Bitmap rotated = Bitmap.createBitmap(bmp, 0, 0, w, h, m, false);
            if (rotated != bmp) bmp.recycle();
            bmp = rotated;
        }
        // Downscale to width 240 for speed (keep even width for FaceDetector).
        if (bmp.getWidth() > 240) {
            int nw = 240;
            int nh = Math.max(2, bmp.getHeight() * nw / bmp.getWidth());
            Bitmap scaled = Bitmap.createScaledBitmap(bmp, nw, nh, false);
            if (scaled != bmp) bmp.recycle();
            bmp = scaled;
        }

        int bmpWidth = bmp.getWidth();
        // FaceDetector only finds upright frontal faces, so when the upright
        // pass fails, retry with the frame rotated (diagonal / sideways face).
        // Eye distance is in pixels, so normalising by the unrotated width
        // keeps the calibration valid at any angle.
        float[] detection = detectFace(bmp);
        bmp.recycle();

        long now = System.currentTimeMillis();
        if (detection != null) {
            float ratio = detection[0] / bmpWidth;
            faceConfidence = detection[1];
            if (smoothedRatio == 0f) smoothedRatio = ratio;
            else smoothedRatio = smoothedRatio * 0.6f + ratio * 0.4f;
            currentRatio = smoothedRatio;
            lastFaceAt = now;
            float calibRatio = prefs.getFloat("calibRatio", 0.15f);
            float calibDist = prefs.getFloat("calibDistCm", 30f);
            estimatedCm = (currentRatio > 0)
                    ? calibDist * calibRatio / currentRatio : -1f;
        } else {
            faceConfidence = 0f;
            if (now - lastFaceAt > NO_FACE_CLEAR_MS) {
                currentRatio = 0f;
                smoothedRatio = 0f;
                estimatedCm = -1f;
            }
        }
        mainHandler.post(new Runnable() {
            @Override public void run() {
                evaluate();
            }
        });
    }


    /** Returns {eyesDistancePx, confidence} or null. Tries upright first,
     *  then rotated frames for diagonal/sideways faces. */
    private float[] detectFace(Bitmap bmp) {
        float[] result = detectFaceAtAngle(bmp, 0);
        if (result != null) return result;
        int[] angles = {35, -35, 90, -90};
        for (int angle : angles) {
            Matrix m = new Matrix();
            m.postRotate(angle);
            Bitmap rotated = Bitmap.createBitmap(
                    bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, false);
            result = detectFaceAtAngle(rotated, angle);
            if (rotated != bmp) rotated.recycle();
            if (result != null) return result;
        }
        return null;
    }

    private float[] detectFaceAtAngle(Bitmap bmp, int angle) {
        int w = bmp.getWidth();
        if (w % 2 != 0) w -= 1;
        if (w < 2) return null;
        FaceDetector detector = new FaceDetector(w, bmp.getHeight(), 1);
        FaceDetector.Face[] faces = new FaceDetector.Face[1];
        int found = detector.findFaces(bmp, faces);
        float minConfidence = angle == 0 ? 0.3f : 0.4f;
        if (found > 0 && faces[0] != null
                && faces[0].confidence() > minConfidence) {
            return new float[]{faces[0].eyesDistance(), faces[0].confidence()};
        }
        return null;
    }

    // ---------- decision + overlay ----------

    private void evaluate() {
        updateDebugOverlay();
        if (!running || !monitoringActive) return;
        long now = System.currentTimeMillis();
        float thresholdCm = prefs.getFloat("thresholdCm", 25f);
        boolean proximityAssist = prefs.getBoolean("proximityAssist", true);

        boolean closeNow = false;
        if (estimatedCm > 0 && estimatedCm < thresholdCm) closeNow = true;
        if (proximityAssist && proximityNear && now - proximityNearSince > 500) closeNow = true;
        // Hysteresis on the way out: require clearly-far before clearing.
        boolean farNow = !closeNow
                && (estimatedCm < 0 || estimatedCm > thresholdCm * 1.1f)
                && !proximityNear;

        if (closeNow) {
            if (closeSince == 0) closeSince = now;
            farSince = 0;
        } else if (farNow) {
            if (farSince == 0) farSince = now;
            closeSince = 0;
        }

        if (!tooClose && closeSince != 0 && now - closeSince >= TRIGGER_SUSTAIN_MS) {
            tooClose = true;
            tooCloseSince = now;
            if (!uiVisible && prefs.getBoolean("vibrate", true)) vibrate();
        }
        if (tooClose && farSince != 0 && now - farSince >= CLEAR_SUSTAIN_MS) {
            tooClose = false;
            tooCloseSince = 0;
        }

        boolean show = tooClose && !uiVisible;
        if (!show) {
            hideOverlay();
            return;
        }
        int mode = prefs.getInt("mode", 2); // 0 banner, 1 black, 2 banner->black
        boolean wantBlack = mode == 1 || (mode == 2 && now - tooCloseSince >= ESCALATE_MS);
        if (overlayView == null || overlayBlack != wantBlack) {
            showOverlay(wantBlack);
        }
    }


    /** Debug-only overlay showing live face-recognition state.
     *  Enabled from the debug page; small, translucent, touch-through. */
    private void updateDebugOverlay() {
        // Shown whenever the service runs (not only while monitoring)
        // so a target-app mismatch can be diagnosed on the spot.
        boolean want = running && prefs.getBoolean("debugOverlay", false);
        if (!want) {
            hideDebugOverlay();
            return;
        }
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            hideDebugOverlay();
            return;
        }
        if (debugOverlayView == null) {
            TextView tv = new TextView(this);
            tv.setTextColor(Color.WHITE);
            tv.setTextSize(13);
            tv.setPadding(24, 16, 24, 16);
            tv.setBackgroundColor(0xAA000000);
            int type = Build.VERSION.SDK_INT >= 26
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = 16;
            lp.y = 96;
            try {
                windowManager.addView(tv, lp);
                debugOverlayView = tv;
            } catch (Exception e) {
                DiagLog.log("debug overlay error: " + e.getMessage());
                return;
            }
        }
        boolean faceFound = faceConfidence > 0 && currentRatio > 0;
        debugOverlayView.setText(String.format(java.util.Locale.JAPAN,
                "顔: %s 信頼度 %.2f\nratio %.3f 推定 %s\n近すぎ: %s / 前面: %s\nクラス: %s\n対象判定: %s",
                faceFound ? "検出中" : "なし",
                faceConfidence,
                currentRatio,
                estimatedCm > 0
                        ? String.format(java.util.Locale.JAPAN, "%.0fcm", estimatedCm)
                        : "—",
                tooClose ? "はい" : "いいえ",
                foregroundPackage.isEmpty() ? "—" : foregroundPackage,
                foregroundClass.isEmpty() ? "—" : foregroundClass,
                matchedTarget.isEmpty() ? "不一致" : "一致 (" + matchedTarget + ")"));
    }

    private void hideDebugOverlay() {
        if (debugOverlayView != null) {
            try {
                windowManager.removeView(debugOverlayView);
            } catch (Exception ignored) {
            }
            debugOverlayView = null;
        }
    }

    private void vibrate() {
        try {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null && v.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= 26) {
                    v.vibrate(VibrationEffect.createOneShot(200, VibrationEffect.DEFAULT_AMPLITUDE));
                } else {
                    v.vibrate(200);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void showOverlay(boolean black) {
        hideOverlay();
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            status = "オーバーレイ権限がありません";
            return;
        }
        TextView tv = new TextView(this);
        WindowManager.LayoutParams lp;
        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        if (black) {
            tv.setText("ちかすぎるよ\nすこし はなれて みてね");
            tv.setTextColor(Color.WHITE);
            tv.setTextSize(36);
            tv.setGravity(Gravity.CENTER);
            tv.setBackgroundColor(Color.BLACK);
            // Taps are consumed but do nothing: the only way out is moving away.
            tv.setClickable(true);
            tv.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    // intentionally empty
                }
            });
            lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.OPAQUE);
        } else {
            tv.setText("ちかすぎるよ！ すこし はなれてね");
            tv.setTextColor(Color.WHITE);
            tv.setTextSize(24);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(24, 32, 24, 32);
            tv.setBackgroundColor(0xddc62828);
            lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP;
        }
        try {
            windowManager.addView(tv, lp);
            overlayView = tv;
            overlayBlack = black;
        } catch (Exception e) {
            status = "オーバーレイ表示エラー: " + e.getMessage();
        }
    }

    private void hideOverlay() {
        if (overlayView != null) {
            try {
                windowManager.removeView(overlayView);
            } catch (Exception ignored) {
            }
            overlayView = null;
        }
    }
}
