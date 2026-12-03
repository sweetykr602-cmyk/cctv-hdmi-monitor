package com.cctv.hdmimonitor;

import android.Manifest;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public class MainActivity extends AppCompatActivity implements SurfaceHolder.Callback {

    private static final int REQ_PERMISSIONS = 1001;
    private static final String ACTION_USB_PERMISSION = "com.cctv.hdmimonitor.USB_PERMISSION";
    private static final int USB_CLASS_VIDEO = 14;

    private TextView tvStatus;
    private LinearLayout topBar;
    private LinearLayout guideBox;
    private SurfaceView surfaceView;
    private SurfaceHolder surfaceHolder;
    private boolean isLandscape = true;
    private UsbManager usbManager;
    private UsbDeviceConnection activeConnection;
    private UsbInterface claimedInterface;
    private Thread streamThread;
    private final AtomicBoolean isStreaming = new AtomicBoolean(false);

    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(action)
                    || UsbManager.ACTION_USB_DEVICE_DETACHED.equals(action)
                    || ACTION_USB_PERMISSION.equals(action)) {
                checkConnectedUsbDevices();
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setFlags(
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN
        );

        setContentView(R.layout.activity_main);

        usbManager = (UsbManager) getSystemService(Context.USB_SERVICE);

        tvStatus = findViewById(R.id.tv_status);
        topBar = findViewById(R.id.top_bar);
        guideBox = findViewById(R.id.guide_box);
        surfaceView = findViewById(R.id.uvc_surface_view);
        surfaceHolder = surfaceView.getHolder();
        surfaceHolder.addCallback(this);

        Button btnRotate = findViewById(R.id.btn_rotate);
        Button btnFullscreen = findViewById(R.id.btn_fullscreen);
        FrameLayout container = findViewById(R.id.camera_container);

        btnRotate.setOnClickListener(v -> {
            if (isLandscape) {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
                isLandscape = false;
            } else {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
                isLandscape = true;
            }
        });

        btnFullscreen.setOnClickListener(v -> {
            topBar.setVisibility(View.GONE);
            Toast.makeText(this, "Screen par tap karke bar wapas layein", Toast.LENGTH_SHORT).show();
        });

        container.setOnClickListener(v -> {
            if (topBar.getVisibility() == View.GONE) {
                topBar.setVisibility(View.VISIBLE);
            }
        });

        checkAndRequestPermissions();
    }

    @Override
    protected void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter();
        filter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        filter.addAction(ACTION_USB_PERMISSION);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(usbReceiver, filter);
        }
        checkConnectedUsbDevices();
    }

    @Override
    protected void onStop() {
        super.onStop();
        stopUsbStream();
        try {
            unregisterReceiver(usbReceiver);
        } catch (IllegalArgumentException ignored) {
        }
    }

    private void checkConnectedUsbDevices() {
        if (usbManager == null) return;
        HashMap<String, UsbDevice> deviceList = usbManager.getDeviceList();
        if (deviceList == null || deviceList.isEmpty()) {
            stopUsbStream();
            tvStatus.setText("Waiting for HDMI Capture Card...");
            guideBox.setVisibility(View.VISIBLE);
            return;
        }

        for (UsbDevice device : deviceList.values()) {
            String name = device.getProductName() != null ? device.getProductName() : "USB Capture Device";
            if (usbManager.hasPermission(device)) {
                guideBox.setVisibility(View.GONE);
                openUsbVideoDevice(device, name);
                return;
            } else {
                int flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                        ? PendingIntent.FLAG_IMMUTABLE : 0;
                PendingIntent permissionIntent = PendingIntent.getBroadcast(
                        this, 0, new Intent(ACTION_USB_PERMISSION), flags
                );
                usbManager.requestPermission(device, permissionIntent);
                tvStatus.setText("Requesting USB Permission: " + name);
                return;
            }
        }
    }

    private void openUsbVideoDevice(UsbDevice device, String name) {
        stopUsbStream();

        UsbInterface videoInterface = null;
        UsbEndpoint bulkInEndpoint = null;

        for (int i = 0; i < device.getInterfaceCount(); i++) {
            UsbInterface intf = device.getInterface(i);
            if (intf.getInterfaceClass() == USB_CLASS_VIDEO) {
                for (int e = 0; e < intf.getEndpointCount(); e++) {
                    UsbEndpoint ep = intf.getEndpoint(e);
                    if (ep.getDirection() == UsbConstants.USB_DIR_IN
                            && ep.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                        videoInterface = intf;
                        bulkInEndpoint = ep;
                        break;
                    }
                }
            }
            if (bulkInEndpoint != null) break;
        }

        UsbDeviceConnection connection = usbManager.openDevice(device);
        if (connection == null) {
            tvStatus.setText("USB Open Failed: " + name);
            return;
        }

        activeConnection = connection;

        if (videoInterface != null && bulkInEndpoint != null) {
            boolean claimed = connection.claimInterface(videoInterface, true);
            if (claimed) {
                claimedInterface = videoInterface;
                tvStatus.setText("UVC Bulk Ready: " + name);
                startUsbBulkReader(connection, bulkInEndpoint, name);
                return;
            }
        }

        tvStatus.setText("USB Connected (No Bulk Endpoint): " + name);
        drawPlaceholderOnSurface("Connected: " + name + "\nWaiting for UVC stream frames...");
    }

    private void startUsbBulkReader(UsbDeviceConnection connection, UsbEndpoint endpoint, String name) {
        isStreaming.set(true);
        streamThread = new Thread(() -> {
            int packetSize = Math.max(endpoint.getMaxPacketSize(), 4096);
            byte[] buffer = new byte[packetSize * 4];
            long totalBytes = 0;

            while (isStreaming.get()) {
                int bytesRead = connection.bulkTransfer(endpoint, buffer, buffer.length, 200);
                if (bytesRead > 0) {
                    totalBytes += bytesRead;
                    final long kbRead = totalBytes / 1024;
                    runOnUiThread(() -> tvStatus.setText(name + " | Stream: " + kbRead + " KB"));
                }
            }
        });
        streamThread.start();
    }

    private void stopUsbStream() {
        isStreaming.set(false);
        if (streamThread != null) {
            try {
                streamThread.join(300);
            } catch (InterruptedException ignored) {
            }
            streamThread = null;
        }
        if (activeConnection != null && claimedInterface != null) {
            try {
                activeConnection.releaseInterface(claimedInterface);
            } catch (Exception ignored) {
            }
            claimedInterface = null;
        }
        if (activeConnection != null) {
            try {
                activeConnection.close();
            } catch (Exception ignored) {
            }
            activeConnection = null;
        }
    }

    private void drawPlaceholderOnSurface(String message) {
        if (surfaceHolder == null || !surfaceHolder.getSurface().isValid()) return;
        Canvas canvas = null;
        try {
            canvas = surfaceHolder.lockCanvas();
            if (canvas != null) {
                canvas.drawColor(Color.BLACK);
                Paint paint = new Paint();
                paint.setColor(Color.GREEN);
                paint.setTextSize(36f);
                paint.setAntiAlias(true);
                canvas.drawText(message, 40f, 120f, paint);
            }
        } finally {
            if (canvas != null) {
                surfaceHolder.unlockCanvasAndPost(canvas);
            }
        }
    }

    private void checkAndRequestPermissions() {
        List<String> needed = new ArrayList<>();

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.CAMERA);
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO);
        }

        if (!needed.isEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toArray(new String[0]), REQ_PERMISSIONS);
        }
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        drawPlaceholderOnSurface("Surface Ready - Connect HDMI Capture Card");
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        stopUsbStream();
    }
}
