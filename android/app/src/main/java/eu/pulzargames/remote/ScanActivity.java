package eu.pulzargames.remote;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.hardware.camera2.*;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.*;
import android.util.Size;
import android.view.*;
import android.widget.*;

import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;

/** Private, foreground-only camera view. No frames are saved or passed to other apps. */
public final class ScanActivity extends Activity {
    public static final String RESULT_TEXT = "eu.pulzargames.remote.PAIRING_QR";
    private static final int CAMERA = 70;
    private static final int MINT = 0xff93e7d6;
    private static final String UNAVAILABLE = "Camera unavailable. Close other camera apps or pair by PIN.";
    private static final String DENIED = "Camera access is off. You can still pair by PIN.";
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean foreground, requested;
    private TextView message;
    private Finder finder;
    private Capture active;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setResult(RESULT_CANCELED);
        requested = state != null && state.getBoolean("requested");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setBackgroundColor(0xff0c1117);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return insets;
            });
        }
        TextView title = label(22, Color.WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setText("Pair with Windows");
        root.addView(title);
        finder = new Finder();
        root.addView(finder, new LinearLayout.LayoutParams(-1, 0, 1));
        message = label(16, 0xffd1dde7);
        message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        message.setText("Allow camera access to scan the code on your PC.");
        root.addView(message);
        Button cancel = new Button(this);
        cancel.setText("Cancel");
        cancel.setAllCaps(false);
        cancel.setTextColor(MINT);
        cancel.setBackgroundColor(0xff1c2833);
        cancel.setMinHeight(dp(48));
        cancel.setOnClickListener(v -> finish());
        var params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(dp(22), 0, dp(22), dp(12));
        root.addView(cancel, params);
        setContentView(root);
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private TextView label(int size, int color) {
        var label = new TextView(this);
        label.setTextSize(size);
        label.setTextColor(color);
        label.setPadding(dp(20), dp(12), dp(20), dp(12));
        label.setGravity(Gravity.CENTER);
        return label;
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putBoolean("requested", requested);
        super.onSaveInstanceState(out);
    }

    @Override protected void onResume() {
        super.onResume();
        foreground = true;
        startIfAllowed();
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] grants) {
        super.onRequestPermissionsResult(code, names, grants);
        if (code == CAMERA) startIfAllowed();
    }

    private void startIfAllowed() {
        if (!foreground || active != null || isFinishing()) return;
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            if (requested) message.setText(DENIED);
            else {
                requested = true;
                requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA);
            }
            return;
        }
        message.setText("Starting camera…");
        active = new Capture();
        active.open();
    }

    @Override protected void onPause() {
        foreground = false;
        stopCapture();
        super.onPause();
    }

    private void stopCapture() {
        Capture previous = active;
        active = null;
        if (previous != null) previous.close();
        finder.clear();
    }

    // Camera state callbacks run on the UI looper. A new capture instance on each
    // resume keeps stale open, frame and disconnect callbacks from affecting it.
    private final class Capture extends CameraDevice.StateCallback {
        private final Runnable timeout = this::fail;
        private final HandlerThread worker = new HandlerThread("Local QR decoder");
        private final AtomicBoolean previewPending = new AtomicBoolean();
        private final int[] pixels = new int[QrImageDecoder.PREVIEW * QrImageDecoder.PREVIEW];
        private CameraDevice device;
        private CameraCaptureSession session;
        private ImageReader images;
        private Handler decode;
        private QrImageDecoder decoder;
        private int autofocus = -1;
        private boolean first = true;
        private volatile boolean closed;
        private long previousFrame;

        void open() {
            try {
                CameraManager cameras = getSystemService(CameraManager.class);
                String selected = null;
                Size size = null;
                CameraCharacteristics info = null;
                for (String id : cameras.getCameraIdList()) {
                    CameraCharacteristics candidate = cameras.getCameraCharacteristics(id);
                    StreamConfigurationMap streams = candidate.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                    if (streams == null) continue;
                    Size option = choose(streams.getOutputSizes(ImageFormat.YUV_420_888));
                    if (option == null) continue;
                    selected = id;
                    info = candidate;
                    size = option;
                    if (Integer.valueOf(CameraCharacteristics.LENS_FACING_BACK)
                            .equals(info.get(CameraCharacteristics.LENS_FACING))) break;
                }
                if (selected == null) { fail(); return; }
                finder.front = Integer.valueOf(CameraCharacteristics.LENS_FACING_FRONT)
                        .equals(info.get(CameraCharacteristics.LENS_FACING));
                Integer angle = info.get(CameraCharacteristics.SENSOR_ORIENTATION);
                finder.angle = angle == null ? 0 : angle;
                int[] modes = info.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
                if (modes != null) for (int mode : modes) {
                    if (mode == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO) autofocus = mode;
                    if (mode == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) { autofocus = mode; break; }
                }
                images = ImageReader.newInstance(size.getWidth(), size.getHeight(), ImageFormat.YUV_420_888, 3);
                decoder = new QrImageDecoder(size.getWidth(), size.getHeight());
                worker.start();
                decode = new Handler(worker.getLooper());
                images.setOnImageAvailableListener(this::frame, decode);
                ui.postDelayed(timeout, 10000);
                cameras.openCamera(selected, this, ui);
            } catch (CameraAccessException | RuntimeException e) { fail(); }
        }

        private Size choose(Size[] sizes) {
            Size best = null;
            int cost = Integer.MAX_VALUE;
            if (sizes != null) for (Size s : sizes) {
                int edge = Math.min(s.getWidth(), s.getHeight());
                if (edge < 240) continue;
                int score = Math.abs(edge - 720) * 10 + Math.max(s.getWidth(), s.getHeight()) / 10;
                if (score < cost) { cost = score; best = s; }
            }
            return best;
        }

        @Override public void onOpened(CameraDevice camera) {
            if (active != this) { camera.close(); return; }
            device = camera;
            try {
                Surface surface = images.getSurface();
                CaptureRequest.Builder request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                request.addTarget(surface);
                if (autofocus >= 0) request.set(CaptureRequest.CONTROL_AF_MODE, autofocus);
                CaptureRequest preview = request.build();
                var callback = new CameraCaptureSession.StateCallback() {
                    @Override public void onConfigured(CameraCaptureSession ready) {
                        if (active != Capture.this) { ready.close(); return; }
                        session = ready;
                        try { ready.setRepeatingRequest(preview, null, ui); }
                        catch (CameraAccessException | RuntimeException e) { fail(); }
                    }
                    @Override public void onConfigureFailed(CameraCaptureSession failed) { fail(); }
                };
                camera.createCaptureSession(new SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                        Collections.singletonList(new OutputConfiguration(surface)), getMainExecutor(), callback));
            } catch (CameraAccessException | RuntimeException e) { fail(); }
        }

        @Override public void onDisconnected(CameraDevice camera) { camera.close(); fail(); }
        @Override public void onError(CameraDevice camera, int error) { camera.close(); fail(); }

        void fail() {
            if (active != this) return;
            stopCapture();
            message.setText(UNAVAILABLE);
        }

        void close() {
            closed = true;
            ui.removeCallbacks(timeout);
            if (session != null) session.close();
            if (device != null) device.close();
            if (images != null) images.setOnImageAvailableListener(null, null);
            // Close the reader on the same thread that owns every acquired image.
            if (decode != null) {
                decode.post(() -> {
                    images.close();
                    decoder.clear();
                    java.util.Arrays.fill(pixels, 0);
                });
                worker.quitSafely();
            } else if (images != null) images.close();
        }

        private void frame(ImageReader reader) {
            if (closed) return;
            try (Image image = reader.acquireLatestImage()) {
                long time = SystemClock.uptimeMillis();
                if (image == null || time - previousFrame < 75) return;
                previousFrame = time;
                Image.Plane y = image.getPlanes()[0];
                decoder.load(y.getBuffer(), image.getWidth(), image.getHeight(), y.getRowStride(), y.getPixelStride());
            } catch (RuntimeException e) { ui.post(this::fail); return; }
            if (closed) return;
            if (previewPending.compareAndSet(false, true)) {
                decoder.preview(pixels);
                ui.post(() -> {
                    if (active != this) return;
                    if (first) {
                        first = false;
                        ui.removeCallbacks(timeout);
                        message.setText("Center the pairing QR code from your PC in the frame.");
                    }
                    finder.show(pixels);
                    previewPending.set(false);
                });
            }
            String text;
            try { text = decoder.read(); }
            catch (RuntimeException badFrame) { return; }
            if (text == null || closed) return;
            ui.post(() -> {
                if (active != this || !foreground || isFinishing()) return;
                stopCapture();
                setResult(RESULT_OK, new Intent().putExtra(RESULT_TEXT, text));
                finish();
            });
        }
    }

    private final class Finder extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Bitmap bitmap = Bitmap.createBitmap(QrImageDecoder.PREVIEW, QrImageDecoder.PREVIEW, Bitmap.Config.ARGB_8888);
        private final RectF square = new RectF();
        private int angle;
        private boolean front, visible;

        Finder() { super(ScanActivity.this); }
        void show(int[] pixels) {
            bitmap.setPixels(pixels, 0, bitmap.getWidth(), 0, 0, bitmap.getWidth(), bitmap.getHeight());
            visible = true;
            invalidate();
        }
        void clear() { visible = false; bitmap.eraseColor(Color.BLACK); invalidate(); }

        @Override protected void onDraw(Canvas c) {
            float side = Math.max(0, Math.min(getWidth() - dp(36), getHeight() - dp(8)));
            if (side == 0) return;
            c.translate(getWidth() / 2f, getHeight() / 2f);
            float edge = side / 2;
            square.set(-edge, -edge, edge, edge);
            if (visible && getDisplay() != null) {
                c.save();
                int degrees = getDisplay().getRotation() * 90;
                if (front) c.scale(-1, 1);
                c.rotate(angle + (front ? degrees : -degrees));
                c.drawBitmap(bitmap, null, square, p);
                c.restore();
            }
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x650c1117);
            float inner = edge * .84f;
            c.drawRect(-edge, -edge, edge, -inner, p);
            c.drawRect(-edge, inner, edge, edge, p);
            c.drawRect(-edge, -inner, -inner, inner, p);
            c.drawRect(inner, -inner, edge, inner, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(3));
            p.setColor(MINT);
            p.setStrokeCap(Paint.Cap.ROUND);
            for (int i = 0; i < 4; i++) {
                c.drawLine(-inner, -inner, -inner * .79f, -inner, p);
                c.drawLine(-inner, -inner, -inner, -inner * .79f, p);
                c.rotate(90);
            }
        }
    }
}
