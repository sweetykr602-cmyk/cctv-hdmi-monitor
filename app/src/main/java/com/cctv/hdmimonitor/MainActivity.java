package com.cctv.hdmimonitor;

import android.Manifest;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

public class MainActivity extends AppCompatActivity {

    private static final int REQ_PERMISSIONS = 1001;
    private static final String ACTION_USB_PERMISSION = "com.cctv.hdmimonitor.USB_PERMISSION";

    private TextView tvStatus;
    private LinearLayout topBar;
    private LinearLayout guideBox;
    private boolean isLandscape = true;
    private UsbManager usbManager;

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
        try {
            unregisterReceiver(usbReceiver);
        } catch (IllegalArgumentException ignored) {
        }
    }

    private void checkConnectedUsbDevices() {
        if (usbManager == null) return;
        HashMap<String, UsbDevice> deviceList = usbManager.getDeviceList();
        if (deviceList == null || deviceList.isEmpty()) {
            tvStatus.setText("Waiting for HDMI Capture Card...");
            guideBox.setVisibility(View.VISIBLE);
            return;
        }

        for (UsbDevice device : deviceList.values()) {
            String name = device.getProductName() != null ? device.getProductName() : "USB Capture Device";
            if (usbManager.hasPermission(device)) {
                tvStatus.setText("USB Connected: " + name);
                guideBox.setVisibility(View.GONE);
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
}
