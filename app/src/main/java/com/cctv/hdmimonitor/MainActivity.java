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
    private UsbInterface claimedInterface;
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

    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) return;
            String action = intent.getAction();
            if (ACTION_USB_PERMISSION.equals(action)) {
                UsbDevice device = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                if (device == null) {
                    device = getFirstUsbDevice();
                }
                if (device != null && usbManager != null && usbManager.hasPermission(device)) {
                    setupUsbDevice(device);
                } else {
                    String id = (device != null) ? (device.getVendorId() + ":" + device.getProductId()) : "unknown";
                    updateStatus("Permission not granted (" + id + ") - Tap to retry");
                }
            } else if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(action)) {
                mainHandler.postDelayed(() -> checkOrConnectUsb(false), 400L);
            } else if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(action)) {
                UsbDevice device = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                if (device != null && connectedDevice != null
                        && device.getDeviceName().equals(connectedDevice.getDeviceName())) {
                    releaseUsb();
                    updateStatus("HDMI Capture Card disconnected");
                }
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

        View.OnClickListener tapConnectListener = v -> {
            if (topBar.getVisibility() != View.VISIBLE) {
                topBar.setVisibility(View.VISIBLE);
            }
            Toast.makeText(this, "USB scan kar raha hai...", Toast.LENGTH_SHORT).show();
            checkOrConnectUsb(true);
        };

        statusText.setOnClickListener(tapConnectListener);
        guideOverlay.setOnClickListener(tapConnectListener);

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
        mainHandler.postDelayed(() -> checkOrConnectUsb(false), 600L);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (connectedDevice == null) {
            mainHandler.postDelayed(() -> checkOrConnectUsb(false), 400L);
        }
    }

    private UsbDevice getFirstUsbDevice() {
        if (usbManager == null) return null;
        HashMap<String, UsbDevice> map = usbManager.getDeviceList();
        if (map == null || map.isEmpty()) return null;
        for (UsbDevice d : map.values()) {
            if (d != null && d.getInterfaceCount() > 0) {
                return d;
            }
        }
        return null;
    }

    private void checkOrConnectUsb(boolean askPermission) {
        if (usbManager == null) {
            updateStatus("USB service unavailable");
            return;
        }
        UsbDevice device = getFirstUsbDevice();
        if (device == null) {
            updateStatus("Waiting for HDMI Capture Card...");
            return;
        }

        String id = device.getVendorId() + ":" + device.getProductId();
        if (usbManager.hasPermission(device)) {
            setupUsbDevice(device);
        } else if (askPermission) {
            updateStatus("Asking USB permission (" + id + ")...");
            Intent intent = new Intent(ACTION_USB_PERMISSION);
            intent.setPackage(getPackageName());
            int flags = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                    ? PendingIntent.FLAG_MUTABLE
                    : 0;
            PendingIntent pi = PendingIntent.getBroadcast(this, 0, intent, flags);
            usbManager.requestPermission(device, pi);
        } else {
            updateStatus("Capture Card found (" + id + ") - Tap to connect");
        }
    }

    private void setupUsbDevice(UsbDevice device) {
        releaseUsb();
        connectedDevice = device;

        UsbDeviceConnection conn = usbManager.openDevice(device);
        if (conn == null) {
            connectedDevice = null;
            updateStatus("openDevice failed (" + device.getVendorId() + ":" + device.getProductId() + ") - Tap to retry");
            return;
        }
        usbConnection = conn;

        for (int i = 0; i < device.getInterfaceCount(); i++) {
            UsbInterface intf = device.getInterface(i);
            if (intf == null) continue;
            for (int e = 0; e < intf.getEndpointCount(); e++) {
                UsbEndpoint ep = intf.getEndpoint(e);
                if (ep != null
                        && ep.getDirection() == UsbConstants.USB_DIR_IN
                        && ep.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (conn.claimInterface(intf, true)) {
                        claimedInterface = intf;
                        bulkInEndpoint = ep;
                        updateStatus("USB Opened (" + device.getVendorId() + ":" + device.getProductId() + ")");
                        startReader();
                        return;
                    }
                }
            }
        }

        updateStatus("USB Opened (No Bulk IN endpoint)");
    }

    private void startReader() {
        stopReader();
        isReading.set(true);
        readerThread = new Thread(() -> {
            byte[] buf = new byte[16384];
            long bytes = 0;
            while (isReading.get() && usbConnection != null && bulkInEndpoint != null) {
                int r = usbConnection.bulkTransfer(bulkInEndpoint, buf, buf.length, 200);
                if (r > 0) {
                    bytes += r;
                    final long kb = bytes / 1024;
                    updateStatus("Reading USB (" + kb + " KB)");
                }
            }
        });
        readerThread.start();
    }

    private void stopReader() {
        isReading.set(false);
        if (readerThread != null) {
            try {
                readerThread.join(250);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            readerThread = null;
        }
    }

    private void releaseUsb() {
        stopReader();
        try {
            if (usbConnection != null) {
                if (claimedInterface != null) {
                    usbConnection.releaseInterface(claimedInterface);
                    claimedInterface = null;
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

    private void playSplashAnimation() {
        if (splashOverlay == null) return;
        splashOverlay.setVisibility(View.VISIBLE);
        splashOverlay.setAlpha(1f);

        splashIcon.setScaleX(0.6f);
        splashIcon.setScaleY(0.6f);
        splashIcon.setAlpha(0f);
        splashIcon.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(600)
                .setInterpolator(new OvershootInterpolator()).start();

        splashTitle.setTranslationY(36f);
        splashTitle.setScaleX(0.8f);
        splashTitle.setScaleY(0.8f);
        splashTitle.setAlpha(0f);
        splashTitle.animate().translationY(0f).scaleX(1.05f).scaleY(1.05f).alpha(1f)
                .setStartDelay(200).setDuration(650).setInterpolator(new OvershootInterpolator()).start();

        splashLine.setScaleX(0f);
        splashLine.setAlpha(0f);
        splashLine.animate().scaleX(1f).alpha(1f).setStartDelay(450).setDuration(500).start();

        splashSubtext.setAlpha(0f);
        splashSubtext.animate().alpha(1f).setStartDelay(550).setDuration(450).start();

        mainHandler.postDelayed(() -> {
            if (isFinishing() || isDestroyed()) return;
            splashOverlay.animate().alpha(0f).setDuration(400).withEndAction(() -> {
                splashOverlay.setVisibility(View.GONE);
                topBar.setVisibility(View.VISIBLE);
            }).start();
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

        int prevVis = topBar.getVisibility();
        topBar.setVisibility(View.INVISIBLE);

        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        rootView.draw(canvas);

        topBar.setVisibility(prevVis);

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
        }
        bitmap.recycle();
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
