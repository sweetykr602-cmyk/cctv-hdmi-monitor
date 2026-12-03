package com.cctv.hdmimonitor;

import android.Manifest;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.jiangdg.ausbc.MultiCameraClient;
import com.jiangdg.ausbc.base.CameraFragment;
import com.jiangdg.ausbc.callback.ICameraStateCallBack;
import com.jiangdg.ausbc.callback.ICaptureCallBack;
import com.jiangdg.ausbc.widget.AspectRatioTextureView;
import com.jiangdg.ausbc.widget.IAspectRatio;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends AppCompatActivity {

    private static final int REQ_PERMISSIONS = 1001;

    private TextView tvStatus;
    private LinearLayout topBar;
    private LinearLayout guideBox;
    private boolean isLandscape = true;
    private boolean fragmentLoaded = false;
    private UvcMonitorFragment monitorFragment;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setFlags(
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN
        );

        setContentView(R.layout.activity_main);

        tvStatus = findViewById(R.id.tv_status);
        topBar = findViewById(R.id.top_bar);
        guideBox = findViewById(R.id.guide_box);

        Button btnRotate = findViewById(R.id.btn_rotate);
        Button btnSnapshot = findViewById(R.id.btn_snapshot);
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

        btnSnapshot.setOnClickListener(v -> {
            if (monitorFragment != null) {
                monitorFragment.captureSnapshot();
            } else {
                Toast.makeText(this, "Camera abhi connected nahi hai", Toast.LENGTH_SHORT).show();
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
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        }

        if (!needed.isEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toArray(new String[0]), REQ_PERMISSIONS);
        } else {
            initCameraMonitor();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMISSIONS) {
            initCameraMonitor();
        }
    }

    private void initCameraMonitor() {
        if (fragmentLoaded || isFinishing() || isDestroyed()) {
            return;
        }
        fragmentLoaded = true;

        monitorFragment = new UvcMonitorFragment();
        monitorFragment.setMonitorCallback(new UvcMonitorFragment.MonitorCallback() {
            @Override
            public void onDeviceConnected(String name) {
                runOnUiThread(() -> {
                    tvStatus.setText("LIVE HDMI: " + name);
                    guideBox.setVisibility(View.GONE);
                });
            }

            @Override
            public void onDeviceDisconnected() {
                runOnUiThread(() -> {
                    tvStatus.setText("Disconnected - Check Capture Card / OTG");
                    guideBox.setVisibility(View.VISIBLE);
                });
            }

            @Override
            public void onDeviceError(String error) {
                runOnUiThread(() -> tvStatus.setText("Error: " + error));
            }
        });

        getSupportFragmentManager()
                .beginTransaction()
                .replace(R.id.camera_container, monitorFragment)
                .commitAllowingStateLoss();
    }

    public static class UvcMonitorFragment extends CameraFragment {

        public interface MonitorCallback {
            void onDeviceConnected(String name);
            void onDeviceDisconnected();
            void onDeviceError(String error);
        }

        private MonitorCallback callback;

        public void setMonitorCallback(MonitorCallback callback) {
            this.callback = callback;
        }

        @Nullable
        @Override
        protected IAspectRatio getCameraView() {
            return new AspectRatioTextureView(requireContext());
        }

        @Nullable
        @Override
        protected ViewGroup getCameraViewContainer() {
            return (ViewGroup) getView();
        }

        @Nullable
        @Override
        protected View getRootView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container) {
            FrameLayout frameLayout = new FrameLayout(requireContext());
            frameLayout.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
            ));
            return frameLayout;
        }

        @Override
        public void onCameraState(@NonNull MultiCameraClient.ICamera self,
                                  @NonNull ICameraStateCallBack.State code,
                                  @Nullable String msg) {
            if (callback == null) return;

            if (code == ICameraStateCallBack.State.OPENED) {
                String deviceName = "HDMI Capture";
                if (self.getUsbDevice() != null && self.getUsbDevice().getProductName() != null) {
                    deviceName = self.getUsbDevice().getProductName();
                }
                callback.onDeviceConnected(deviceName);
            } else if (code == ICameraStateCallBack.State.CLOSED) {
                callback.onDeviceDisconnected();
            } else if (code == ICameraStateCallBack.State.ERROR) {
                callback.onDeviceError(msg != null ? msg : "Unknown USB Error");
            }
        }

        public void captureSnapshot() {
            captureImage(new ICaptureCallBack() {
                @Override
                public void onBegin() {}

                @Override
                public void onError(@Nullable String error) {
                    if (getActivity() != null) {
                        getActivity().runOnUiThread(() ->
                                Toast.makeText(getActivity(), "Photo save nahi hua: " + error, Toast.LENGTH_SHORT).show()
                        );
                    }
                }

                @Override
                public void onComplete(@Nullable String path) {
                    if (getActivity() != null) {
                        getActivity().runOnUiThread(() ->
                                Toast.makeText(getActivity(), "Photo Saved: " + path, Toast.LENGTH_LONG).show()
                        );
                    }
                }
            }, null);
        }
    }
}
