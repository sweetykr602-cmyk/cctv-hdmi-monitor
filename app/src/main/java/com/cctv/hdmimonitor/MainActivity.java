package com.cctv.hdmimonitor;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.animation.OvershootInterpolator;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

public class MainActivity extends AppCompatActivity implements SurfaceHolder.Callback {

    private static final String ACTION_USB_PERMISSION = "com.cctv.hdmimonitor.USB_PERMISSION";
    private static final long SPLASH_DURATION_MS = 1800L;

    private UsbManager usbManager;
    private UsbDevice connectedDevice;
    private UsbDeviceConnection usbConnection;
    private UsbInterface videoInterface;
    private UsbEndpoint bulkInEndpoint;

    private SurfaceView videoSurface;
    private LinearLayout guideOverlay;
    private LinearLayout topBar;
    private LinearLayout splashOverlay;
    private ImageView splashIcon;
    private TextView splashTitle;
    private View splashLine;
    private TextView splashSubtext;
    private TextView statusText;
    private Button btnRotate;
    private Button btnSnap;
    private Button btnHideBar;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean isReading = new AtomicBoolean(false);
    private Thread readerThread;
    private boolean isPortrait = false;
    private boolean isRequestingPermission = false;

    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) return;
            String action = intent.getAction();
            try {
                if (ACTION_USB_PERMISSION.equals(action)) {
                    isRequestingPermission = false;
                    UsbDevice device = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                    boolean granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false);
                    if (granted && device != null) {
                        setupUsbDevice(device);
                    } else {
                        String info = device != null
                                ? " [" + device.getVendorId() + ":" + device.getProductId() + "]"
                                : "";
                        updateStatus("Perm denied" + info + " (Tap to retry)");
                    }
                } else if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(action)) {
                    isRequestingPermission = false;
                    mainHandler.postDelayed(() -> scanAndConnectUsb(true), 400L);
                } else if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(action)) {
                    isRequestingPermission = false;
                    UsbDevice device = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                    if (device != null && connectedDevice != null
                            && device.getDeviceName().equals(connectedDevice.getDeviceName())) {
                        releaseUsb();
                        updateStatus("HDMI Capture Card disconnected");
                    }
                }
            } catch (Exception e) {
                isRequestingPermission = false;
                updateStatus("USB event error: " + e.getMessage());
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        usbManager = (UsbManager) getSystemService(Context.USB_SERVICE);

        videoSurface = findViewById(R.id.video_surface);
        guideOverlay = findViewById(R.id.guide_overlay);
        topBar = findViewById(R.id.top_bar);
        splashOverlay = findViewById(R.id.splash_overlay);
        splashIcon = findViewById(R.id.splash_icon);
        splashTitle = findViewById(R.id.splash_title);
        splashLine = findViewById(R.id.splash_line);
        splashSubtext = findViewById(R.id.splash_subtext);
        statusText = findViewById(R.id.status_text);
        btnRotate = findViewById(R.id.btn_rotate);
        btnSnap = findViewById(R.id.btn_snap);
        btnHideBar = findViewById(R.id.btn_hide_bar);

        videoSurface.getHolder().addCallback(this);

        btnRotate.setOnClickListener(v -> {
            isPortrait = !isPortrait;
            setRequestedOrientation(isPortrait
                    ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    : ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        });

        btnSnap.setOnClickListener(v -> captureSnapshot());

        btnHideBar.setOnClickListener(v -> topBar.setVisibility(View.GONE));

        View.OnClickListener retryScanListener = v -> {
            if (topBar.getVisibility() != View.VISIBLE) {
                topBar.setVisibility(View.VISIBLE);
            }
            isRequestingPermission = false;
            Toast.makeText(this, "USB scan kar raha hai...", Toast.LENGTH_SHORT).show();
            scanAndConnectUsb(true);
        };

        statusText.setOnClickListener(retryScanListener);
        guideOverlay.setOnClickListener(retryScanListener);

        IntentFilter filter = new IntentFilter();
        filter.addAction(ACTION_USB_PERMISSION);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(usbReceiver, filter);
        }

        playSplashAnimation();
        mainHandler.postDelayed(() -> scanAndConnectUsb(false), 300L);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        isRequestingPermission = false;
        mainHandler.postDelayed(() -> scanAndConnectUsb(false), 150L);
        mainHandler.postDelayed(() -> scanAndConnectUsb(false), 600L);
    }

    @Override
    protected void onResume() {
        super.onResume();
        isRequestingPermission = false;
        mainHandler.postDelayed(() -> scanAndConnectUsb(false), 150L);
        mainHandler.postDelayed(() -> scanAndConnectUsb(false), 600L);
    }

    private void playSplashAnimation() {
        if (splashOverlay == null) return;
        splashOverlay.setVisibility(View.VISIBLE);
        splashOverlay.setAlpha(1f);

        splashIcon.setScaleX(0.6f);
        splashIcon.setScaleY(0.6f);
        splashIcon.setAlpha(0f);
        splashIcon.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(600)
                .setInterpolator(new OvershootInterpolator())
                .start();

        splashTitle.setTranslationY(36f);
        splashTitle.setScaleX(0.8f);
        splashTitle.setScaleY(0.8f);
        splashTitle.setAlpha(0f);
        splashTitle.animate()
                .translationY(0f)
                .scaleX(1.05f)
                .scaleY(1.05f)
                .alpha(1f)
                .setStartDelay(200)
                .setDuration(650)
                .setInterpolator(new OvershootInterpolator())
                .start();

        splashLine.setScaleX(0f);
        splashLine.setAlpha(0f);
        splashLine.animate()
                .scaleX(1f)
                .alpha(1f)
                .setStartDelay(450)
                .setDuration(500)
                .start();

        splashSubtext.setAlpha(0f);
        splashSubtext.animate()
                .alpha(1f)
                .setStartDelay(550)
                .setDuration(450)
                .start();

        mainHandler.postDelayed(() -> {
            if (isFinishing() || isDestroyed()) return;
            splashOverlay.animate()
                    .alpha(0f)
                    .setDuration(400)
                    .withEndAction(() -> {
                        splashOverlay.setVisibility(View.GONE);
                        topBar.setVisibility(View.VISIBLE);
                    })
                    .start();
        }, SPLASH_DURATION_MS);
    }

    private void captureSnapshot() {
        View rootView = getWindow().getDecorView().getRootView();
        int width = rootView.getWidth();
        int height = rootView.getHeight();
        if (width <= 0 || height <= 0) {
            Toast.makeText(this, "Screen ready nahi hai", Toast.LENGTH_SHORT).show();
            return;
        }

        int previousBarVisibility = topBar.getVisibility();
        topBar.setVisibility(View.INVISIBLE);

        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        rootView.draw(canvas);

        topBar.setVisibility(previousBarVisibility);

        String timeStamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date());
        String fileName = "CamLink_" + timeStamp + ".png";

        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/CamLinkHDMI");
            values.put(MediaStore.Images.Media.IS_PENDING, 1);
        }

        ContentResolver resolver = getContentResolver();
        Uri uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);

        if (uri != null) {
            try (OutputStream out = resolver.openOutputStream(uri)) {
                if (out != null && bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        values.clear();
                        values.put(MediaStore.Images.Media.IS_PENDING, 0);
                        resolver.update(uri, values, null, null);
                    }
                    Toast.makeText(this, "Snap saved: " + fileName, Toast.LENGTH_SHORT).show();
                } else {
                    resolver.delete(uri, null, null);
                    Toast.makeText(this, "Snap save nahi ho paya", Toast.LENGTH_SHORT).show();
                }
            } catch (Exception e) {
                resolver.delete(uri, null, null);
                Toast.makeText(this, "Snap error: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        } else {
            Toast.makeText(this, "Storage URI nahi ban paya", Toast.LENGTH_SHORT).show();
        }

        bitmap.recycle();
    }

    private void scanAndConnectUsb(boolean forceRequest) {
        if (usbManager == null) {
            updateStatus("USB service unavailable");
            return;
        }
        try {
            HashMap<String, UsbDevice> deviceList = usbManager.getDeviceList();
            if (deviceList == null || deviceList.isEmpty()) {
                updateStatus("Waiting for HDMI Capture Card...");
                return;
            }

            for (UsbDevice device : deviceList.values()) {
                if (device != null && isLikelyVideoCaptureDevice(device)) {
                    String devId = device.getVendorId() + ":" + device.getProductId();
                    if (usbManager.hasPermission(device)) {
                        isRequestingPermission = false;
                        setupUsbDevice(device);
                        return;
                    }

                    // Fallback: check if system already allowed openDevice even if hasPermission() returned false
                    UsbDeviceConnection directConn = usbManager.openDevice(device);
                    if (directConn != null) {
                        directConn.close();
                        isRequestingPermission = false;
                        setupUsbDevice(device);
                        return;
                    }

                    if (forceRequest || !isRequestingPermission) {
                        isRequestingPermission = true;
                        updateStatus("Requesting USB permission (" + devId + ")...");
                        Intent permIntent = new Intent(ACTION_USB_PERMISSION);
                        permIntent.setPackage(getPackageName());
                        int flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                                ? PendingIntent.FLAG_IMMUTABLE
                                : 0;
                        PendingIntent permissionIntent = PendingIntent.getBroadcast(
                                this, 0, permIntent, flags);
                        usbManager.requestPermission(device, permissionIntent);
                    } else {
                        updateStatus("No USB perm (" + devId + ") - open=null");
                    }
                    return;
                }
            }
            updateStatus("No HDMI Capture Card found (Count: " + deviceList.size() + ")");
        } catch (Exception e) {
            isRequestingPermission = false;
            updateStatus("Scan error: " + e.getMessage());
        }
    }

    private boolean isLikelyVideoCaptureDevice(UsbDevice device) {
        if (device.getDeviceClass() == UsbConstants.USB_CLASS_VIDEO) {
            return true;
        }
        for (int i = 0; i < device.getInterfaceCount(); i++) {
            UsbInterface intf = device.getInterface(i);
            if (intf != null && intf.getInterfaceClass() == UsbConstants.USB_CLASS_VIDEO) {
                return true;
            }
        }
        return device.getInterfaceCount() > 0;
    }

    private void setupUsbDevice(UsbDevice device) {
        if (device == null) return;
        try {
            releaseUsb();
            connectedDevice = device;

            UsbDeviceConnection connection = usbManager.openDevice(device);
            if (connection == null) {
                updateStatus("Failed to open USB device");
                return;
            }
            usbConnection = connection;

            for (int i = 0; i < device.getInterfaceCount(); i++) {
                UsbInterface intf = device.getInterface(i);
                if (intf == null) continue;
                for (int e = 0; e < intf.getEndpointCount(); e++) {
                    UsbEndpoint ep = intf.getEndpoint(e);
                    if (ep != null
                            && ep.getDirection() == UsbConstants.USB_DIR_IN
                            && ep.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                        if (connection.claimInterface(intf, true)) {
                            videoInterface = intf;
                            bulkInEndpoint = ep;
                            startBulkReader();
                            return;
                        }
                    }
                }
            }

            String name = device.getProductName() != null ? device.getProductName() : "USB Capture Card";
            updateStatus("USB Connected (" + name + ")");
        } catch (Exception e) {
            updateStatus("USB setup error: " + e.getMessage());
        }
    }

    private void startBulkReader() {
        stopBulkReader();
        isReading.set(true);
        readerThread = new Thread(() -> {
            byte[] buffer = new byte[16384];
            long totalBytes = 0;
            try {
                while (isReading.get() && usbConnection != null && bulkInEndpoint != null) {
                    int read = usbConnection.bulkTransfer(bulkInEndpoint, buffer, buffer.length, 200);
                    if (read > 0) {
                        totalBytes += read;
                        final long kb = totalBytes / 1024;
                        updateStatus("UVC Bulk Ready... (" + kb + " KB)");
                    }
                }
            } catch (Exception e) {
                updateStatus("USB read stopped: " + e.getMessage());
            }
        });
        readerThread.start();
    }

    private void stopBulkReader() {
        isReading.set(false);
        if (readerThread != null) {
            try {
                readerThread.join(300);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            readerThread = null;
        }
    }

    private void releaseUsb() {
        stopBulkReader();
        try {
            if (usbConnection != null) {
                if (videoInterface != null) {
                    usbConnection.releaseInterface(videoInterface);
                    videoInterface = null;
                }
                usbConnection.close();
                usbConnection = null;
            }
        } catch (Exception ignored) {
        }
        bulkInEndpoint = null;
        connectedDevice = null;
    }

    private void updateStatus(String msg) {
        if (statusText == null) return;
        runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) {
                statusText.setText(msg);
            }
        });
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        if (guideOverlay != null) {
            guideOverlay.setVisibility(View.VISIBLE);
        }
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacksAndMessages(null);
        releaseUsb();
        try {
            unregisterReceiver(usbReceiver);
        } catch (IllegalArgumentException ignored) {
        }
    }
}
