package com.n3joystick;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Typeface;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public final class MainActivity extends Activity implements AdbUsbClient.Listener, JoystickTouchView.Callback {

    private static final String ACTION_USB_PERMISSION = "com.n3joystick.USB_PERMISSION";

    private static final String DEV_STICK = "/dev/input/event3";
    private static final String DEV_BTN = "/dev/input/event0";
    private static final int KEY_UP = 103;
    private static final int KEY_DOWN = 108;
    private static final int KEY_LEFT = 105;
    private static final int KEY_RIGHT = 106;
    private static final int KEY_OK = 28;
    private static final int KEY_BACK = 158;

    private UsbManager usbManager;
    private Vibrator vibrator;
    private AdbUsbClient adb;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private TextView statusDot;
    private TextView statusText;
    private LinearLayout logPanel;
    private ScrollView logScroll;
    private TextView logView;
    private final StringBuilder logBuffer = new StringBuilder();
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
    private TextView backBar;
    private boolean volDownHeld = false;

    private final Runnable backHoldHaptic = () -> vibrate(75, 255);

    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (ACTION_USB_PERMISSION.equals(action)) {
                UsbDevice device = getUsbDeviceExtra(intent);
                boolean granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false);
                if (granted && device != null) {
                    adb.connect(usbManager, device);
                } else {
                    onStateChanged(false, "USB permission denied — tap Connect");
                }
            } else if (UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(action)) {
                if (!adb.isConnectingOrConnected()) {
                    tryConnect();
                }
            } else if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(action)) {
                adb.disconnect();
                onStateChanged(false, "Goggles disconnected");
            }
        }
    };

    @SuppressWarnings("deprecation")
    private static UsbDevice getUsbDeviceExtra(Intent intent) {
        if (Build.VERSION.SDK_INT >= 33) {
            return intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice.class);
        }
        return intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        usbManager = (UsbManager) getSystemService(Context.USB_SERVICE);
        vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        adb = new AdbUsbClient(this);

        buildUi();
        registerUsbReceiver();
        tryConnect();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (!adb.isConnectingOrConnected()) {
            tryConnect();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!adb.isConnectingOrConnected()) {
            tryConnect();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        ui.removeCallbacks(backHoldHaptic);
        try {
            unregisterReceiver(usbReceiver);
        } catch (Exception ignored) {
        }
        adb.disconnect();
    }

    private void registerUsbReceiver() {
        IntentFilter filter = new IntentFilter();
        filter.addAction(ACTION_USB_PERMISSION);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(usbReceiver, filter);
        }
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0E1014);

        // Top bar
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(0xFF1A1E26);
        top.setPadding(dp(16), dp(14), dp(14), dp(14));

        statusDot = new TextView(this);
        statusDot.setText("●");
        statusDot.setTextSize(16f);
        statusDot.setTextColor(0xFFE56B6F);
        top.addView(statusDot);

        statusText = new TextView(this);
        statusText.setText("Plug in N3 via USB-C");
        statusText.setTextSize(15f);
        statusText.setTextColor(0xFFEEF1F6);
        statusText.setTypeface(null, Typeface.BOLD);
        statusText.setPadding(dp(10), 0, dp(8), 0);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        top.addView(statusText, stLp);

        Button logToggleBtn = new Button(this);
        logToggleBtn.setText("Log");
        logToggleBtn.setAllCaps(false);
        logToggleBtn.setTextSize(13f);
        logToggleBtn.setTextColor(0xFFEEF1F6);
        GradientDrawable logBtnBg = new GradientDrawable();
        logBtnBg.setColor(0xFF2B3342);
        logBtnBg.setCornerRadius(dp(10));
        logToggleBtn.setBackground(logBtnBg);
        logToggleBtn.setPadding(dp(12), dp(8), dp(12), dp(8));
        logToggleBtn.setMinHeight(dp(44));
        logToggleBtn.setOnClickListener(v -> {
            if (logPanel != null) {
                logPanel.setVisibility(logPanel.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            }
        });
        LinearLayout.LayoutParams logBtnLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        logBtnLp.rightMargin = dp(8);
        top.addView(logToggleBtn, logBtnLp);

        Button connectBtn = new Button(this);
        connectBtn.setText("Connect");
        connectBtn.setAllCaps(false);
        connectBtn.setTextSize(14f);
        connectBtn.setTextColor(0xFFEEF1F6);
        GradientDrawable btnBg = new GradientDrawable();
        btnBg.setColor(0xFF2D6CDF);
        btnBg.setCornerRadius(dp(10));
        connectBtn.setBackground(btnBg);
        connectBtn.setPadding(dp(16), dp(8), dp(16), dp(8));
        connectBtn.setMinHeight(dp(44));
        connectBtn.setOnClickListener(v -> {
            vibrate(20, 160);
            tryConnect();
        });
        top.addView(connectBtn);

        root.addView(top, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Copyable debug terminal panel (collapsed by default; tap "Log" to toggle)
        logPanel = new LinearLayout(this);
        logPanel.setOrientation(LinearLayout.VERTICAL);
        logPanel.setBackgroundColor(0xFF0B0D12);
        logPanel.setPadding(dp(10), dp(6), dp(10), dp(6));
        logPanel.setVisibility(View.GONE);

        LinearLayout logHdr = new LinearLayout(this);
        logHdr.setOrientation(LinearLayout.HORIZONTAL);
        logHdr.setGravity(Gravity.CENTER_VERTICAL);

        TextView logTitle = new TextView(this);
        logTitle.setText("DEBUG LOG");
        logTitle.setTextSize(11f);
        logTitle.setTypeface(null, Typeface.BOLD);
        logTitle.setTextColor(0xFF7B8698);
        logHdr.addView(logTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button copyBtn = new Button(this);
        copyBtn.setText("Copy Log");
        copyBtn.setAllCaps(false);
        copyBtn.setTextSize(12f);
        copyBtn.setTextColor(0xFFEEF1F6);
        GradientDrawable copyBg = new GradientDrawable();
        copyBg.setColor(0xFF2B3342);
        copyBg.setCornerRadius(dp(8));
        copyBtn.setBackground(copyBg);
        copyBtn.setPadding(dp(12), dp(4), dp(12), dp(4));
        copyBtn.setMinHeight(dp(34));
        copyBtn.setOnClickListener(v -> copyLogToClipboard());
        logHdr.addView(copyBtn);

        logPanel.addView(logHdr, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        logScroll = new ScrollView(this);
        logView = new TextView(this);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(11f);
        logView.setTextColor(0xFF9AD0A8);
        logView.setTextIsSelectable(true);
        logView.setPadding(0, dp(4), 0, dp(4));
        logScroll.addView(logView);
        logPanel.addView(logScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(150)));

        root.addView(logPanel, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Main full-area touch joystick
        JoystickTouchView touchView = new JoystickTouchView(this, this);
        root.addView(touchView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // Giant bottom BACK strip (easy to find by feeling the bottom bezel of the phone)
        backBar = new TextView(this);
        backBar.setText("↩   BACK   (hold 1.2s to exit Analog)");
        backBar.setTextSize(17f);
        backBar.setTypeface(null, Typeface.BOLD);
        backBar.setTextColor(0xFFEEF1F6);
        backBar.setGravity(Gravity.CENTER);
        backBar.setBackgroundColor(0xFF4A252C);
        backBar.setOnTouchListener((v, ev) -> {
            int a = ev.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                backBar.setBackgroundColor(0xFF9C3546);
                vibrate(35, 220);
                sendKeyDown(DEV_BTN, KEY_BACK);
                ui.removeCallbacks(backHoldHaptic);
                ui.postDelayed(backHoldHaptic, 1200L);
                return true;
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                backBar.setBackgroundColor(0xFF4A252C);
                ui.removeCallbacks(backHoldHaptic);
                sendKeyUp(DEV_BTN, KEY_BACK);
                return true;
            }
            return false;
        });

        LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(104));
        root.addView(backBar, backLp);

        // Edge-to-edge safe insets (Pixel 10 Pro / Android 15+ status bar, cutout & nav bar)
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int insetTop, insetBottom, insetLeft, insetRight;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets sys = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                insetTop = sys.top;
                insetBottom = sys.bottom;
                insetLeft = sys.left;
                insetRight = sys.right;
            } else {
                insetTop = insets.getSystemWindowInsetTop();
                insetBottom = insets.getSystemWindowInsetBottom();
                insetLeft = insets.getSystemWindowInsetLeft();
                insetRight = insets.getSystemWindowInsetRight();
            }
            top.setPadding(insetLeft + dp(16), insetTop + dp(12), insetRight + dp(14), dp(12));
            backBar.setPadding(insetLeft, 0, insetRight, insetBottom);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) backBar.getLayoutParams();
            lp.height = dp(100) + insetBottom;
            backBar.setLayoutParams(lp);
            return insets;
        });

        setContentView(root);
        root.requestApplyInsets();

        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController ctrl = getWindow().getInsetsController();
            if (ctrl != null) {
                ctrl.setSystemBarsAppearance(0,
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
            }
        }
    }

    private void tryConnect() {
        if (usbManager == null) return;
        java.util.Collection<UsbDevice> devs = usbManager.getDeviceList().values();
        StringBuilder sb = new StringBuilder();
        sb.append("USB(").append(devs.size()).append("): ");
        UsbDevice target = null;
        for (UsbDevice d : devs) {
            boolean hasAdb = AdbUsbClient.findAdbInterface(d) != null;
            boolean hasPerm = usbManager.hasPermission(d);
            sb.append(String.format("%04x:%04x(if=%d,adb=%s,p=%s) ",
                    d.getVendorId(), d.getProductId(), d.getInterfaceCount(),
                    hasAdb ? "Y" : "N", hasPerm ? "Y" : "N"));
            if (hasAdb) {
                target = d;
                if (d.getVendorId() == 0x2CA3) {
                    break;
                }
            }
        }
        final String dbg = sb.toString().trim();
        onLog(dbg);

        if (target == null) {
            if (devs.isEmpty()) {
                onStateChanged(false, "No USB device seen — check cable / USB host");
            } else {
                onStateChanged(false, "N3 seen, but no ADB interface yet (wait ~10s)");
            }
            return;
        }
        if (usbManager.hasPermission(target)) {
            adb.connect(usbManager, target);
        } else {
            onStateChanged(false, "Requesting USB permission...");
            Intent permIntent = new Intent(ACTION_USB_PERMISSION);
            permIntent.setPackage(getPackageName());
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) {
                flags |= PendingIntent.FLAG_MUTABLE;
            }
            PendingIntent pi = PendingIntent.getBroadcast(this, 0, permIntent, flags);
            usbManager.requestPermission(target, pi);
        }
    }

    @Override
    public void onStateChanged(boolean connected, String message) {
        onLog("STATE(" + (connected ? "UP" : "DOWN") + "): " + message);
        ui.post(() -> {
            statusDot.setTextColor(connected ? 0xFF4CC38A : 0xFFE56B6F);
            statusText.setText(message);
            if (connected) {
                vibrate(45, 200);
            }
        });
    }

    @Override
    public void onLog(String line) {
        String entry = "[" + timeFmt.format(new Date()) + "] " + line + "\n";
        ui.post(() -> {
            synchronized (logBuffer) {
                if (logBuffer.length() > 16000) {
                    logBuffer.delete(0, 4000);
                }
                logBuffer.append(entry);
                if (logView != null) {
                    logView.setText(logBuffer.toString());
                    if (logScroll != null) {
                        logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
                    }
                }
            }
        });
    }

    private void copyLogToClipboard() {
        String text;
        synchronized (logBuffer) {
            text = logBuffer.toString();
        }
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("N3 Joystick Log", text));
            Toast.makeText(this, "Log copied (" + text.length() + " chars)", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onDirection(String dir, boolean isRepeat) {
        int code;
        switch (dir) {
            case "UP": code = KEY_DOWN; break;
            case "DOWN": code = KEY_UP; break;
            case "LEFT": code = KEY_RIGHT; break;
            case "RIGHT": code = KEY_LEFT; break;
            default: return;
        }
        vibrate(isRepeat ? 14 : 24, isRepeat ? 130 : 190);
        sendKeyTap(DEV_STICK, code);
    }

    @Override
    public void onOkTap() {
        vibrate(32, 230);
        sendKeyTap(DEV_BTN, KEY_OK);
    }

    @Override
    public void onBackTap() {
        vibrate(40, 220);
        sendKeyTap(DEV_BTN, KEY_BACK);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            if (event.getRepeatCount() == 0) {
                onOkTap();
            }
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event.getRepeatCount() == 0 && !volDownHeld) {
                volDownHeld = true;
                vibrate(35, 220);
                sendKeyDown(DEV_BTN, KEY_BACK);
                ui.removeCallbacks(backHoldHaptic);
                ui.postDelayed(backHoldHaptic, 1200L);
            }
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            volDownHeld = false;
            ui.removeCallbacks(backHoldHaptic);
            sendKeyUp(DEV_BTN, KEY_BACK);
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    private void sendKeyTap(String dev, int code) {
        adb.sendShell(
                "sendevent " + dev + " 1 " + code + " 1; sendevent " + dev + " 0 0 0; " +
                "usleep 55000; " +
                "sendevent " + dev + " 1 " + code + " 0; sendevent " + dev + " 0 0 0"
        );
    }

    private void sendKeyDown(String dev, int code) {
        adb.sendShell("sendevent " + dev + " 1 " + code + " 1; sendevent " + dev + " 0 0 0");
    }

    private void sendKeyUp(String dev, int code) {
        adb.sendShell("sendevent " + dev + " 1 " + code + " 0; sendevent " + dev + " 0 0 0");
    }

    private void vibrate(long ms, int amplitude) {
        if (vibrator == null || !vibrator.hasVibrator()) return;
        try {
            vibrator.vibrate(VibrationEffect.createOneShot(ms, amplitude));
        } catch (Exception ignored) {
        }
    }
}
