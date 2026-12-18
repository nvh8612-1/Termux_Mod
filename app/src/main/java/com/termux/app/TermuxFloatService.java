package com.termux.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;

import com.termux.R;
import com.termux.terminal.TerminalSession;
import com.termux.view.TerminalView;
import com.termux.view.TerminalViewClient;

/**
 * Cửa sổ nổi hiển thị phiên terminal của Termux.
 * - Phóng to / thu nhỏ khung cửa sổ, chỉnh cỡ chữ, kéo thả.
 * - Ẩn: cửa sổ thu vào một thanh trắng mỏng dính ở mép phải màn hình, chạm để hiện lại.
 * - Nút "Ẩn" / "Hiện" trên thông báo foreground.
 * Service chạy foreground nên shell vẫn tiếp tục khi cửa sổ ẩn.
 */
public class TermuxFloatService extends Service {

    private static final String CHANNEL_ID = "termux_float";
    private static final int NOTIFICATION_ID = 7701;
    private static final String ACTION_TOGGLE_HIDE = "com.termux.float.TOGGLE_HIDE";
    private static final String ACTION_STOP = "com.termux.float.STOP";
    private static final int MIN_TEXT = 12;
    private static final int MAX_TEXT = 48;

    private WindowManager windowManager;
    private LinearLayout root;
    private View edgeTab;
    private TerminalView terminalView;
    private WindowManager.LayoutParams params;
    private WindowManager.LayoutParams tabParams;
    private TermuxService termuxService;
    private boolean hidden = false;
    private boolean expanded = false;
    private int textSize = 20;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            termuxService = ((TermuxService.LocalBinder) binder).service;
            attachFirstSession();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            termuxService = null;
        }
    };

    public static void start(Context context) {
        context.startForegroundService(new Intent(context, TermuxFloatService.class));
    }

    public static void stop(Context context) {
        context.stopService(new Intent(context, TermuxFloatService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        startForeground(NOTIFICATION_ID, buildNotification());

        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Chưa có quyền hiển thị trên ứng dụng khác", Toast.LENGTH_LONG).show();
            stopSelf();
            return;
        }

        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        buildWindow();
        buildEdgeTab();
        bindService(new Intent(this, TermuxService.class), connection, BIND_AUTO_CREATE);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_TOGGLE_HIDE.equals(intent.getAction())) {
            setHidden(!hidden);
        } else if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        try { unbindService(connection); } catch (Exception ignored) {}
        if (windowManager != null) {
            if (root != null && root.getParent() != null) windowManager.removeView(root);
            if (edgeTab != null && edgeTab.getParent() != null) windowManager.removeView(edgeTab);
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ---------- Cửa sổ chính ----------

    private void buildWindow() {
        params = new WindowManager.LayoutParams(
                dp(320), dp(240), overlayType(),
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = 0;
        params.y = dp(80);

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xE0101010);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(0xFF2A2A2A);
        bar.addView(makeButton("A+", v -> changeText(2)));
        bar.addView(makeButton("A-", v -> changeText(-2)));
        bar.addView(makeButton("⤢", v -> toggleExpand()));
        bar.addView(makeButton("▸", v -> setHidden(true)));
        bar.addView(makeButton("X", v -> stopSelf()));
        bar.setOnTouchListener(new DragListener());
        root.addView(bar);

        terminalView = new TerminalView(this, null);
        terminalView.setTextSize(dp(textSize));
        terminalView.setTerminalViewClient(new FloatViewClient());
        root.addView(terminalView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        windowManager.addView(root, params);
    }

    /** Phóng to khung cửa sổ gần toàn màn hình, hoặc trở lại kích thước mặc định. */
    private void toggleExpand() {
        expanded = !expanded;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        if (expanded) {
            params.width = dm.widthPixels - dp(16);
            params.height = (int) (dm.heightPixels * 0.7f);
            params.x = dp(8);
            params.y = dp(40);
        } else {
            params.width = dp(320);
            params.height = dp(240);
        }
        windowManager.updateViewLayout(root, params);
    }

    /** Ẩn cửa sổ vào thanh trắng ở mép phải, hoặc hiện lại. */
    private void setHidden(boolean hide) {
        if (hide == hidden) return;
        hidden = hide;
        root.setVisibility(hide ? View.GONE : View.VISIBLE);
        edgeTab.setVisibility(hide ? View.VISIBLE : View.GONE);
        updateNotification();
    }

    private void changeText(int delta) {
        textSize = Math.max(MIN_TEXT, Math.min(MAX_TEXT, textSize + delta));
        terminalView.setTextSize(dp(textSize));
    }

    // ---------- Thanh trắng ở mép màn hình ----------

    private void buildEdgeTab() {
        edgeTab = new View(this);
        edgeTab.setBackgroundColor(0xFFFFFFFF);
        edgeTab.setVisibility(View.GONE);
        edgeTab.setOnClickListener(v -> setHidden(false));

        tabParams = new WindowManager.LayoutParams(
                dp(12), dp(96), overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        tabParams.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        windowManager.addView(edgeTab, tabParams);
    }

    // ---------- Thông báo ----------

    private Notification buildNotification() {
        PendingIntent togglePi = PendingIntent.getService(this, 1,
                new Intent(this, TermuxFloatService.class).setAction(ACTION_TOGGLE_HIDE),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stopPi = PendingIntent.getService(this, 2,
                new Intent(this, TermuxFloatService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Termux cửa sổ nổi đang chạy")
                .setSmallIcon(R.drawable.ic_service_notification)
                .setOngoing(true)
                .addAction(0, hidden ? "Hiện" : "Ẩn", togglePi)
                .addAction(0, "Tắt", stopPi)
                .build();
    }

    private void updateNotification() {
        getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, buildNotification());
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "Cửa sổ nổi Termux", NotificationManager.IMPORTANCE_LOW);
            getSystemService(NotificationManager.class).createNotificationChannel(channel);
        }
    }

    // ---------- Tiện ích ----------

    private void attachFirstSession() {
        if (termuxService == null || terminalView == null) return;
        if (termuxService.getTermuxSessionsSize() == 0) {
            Toast.makeText(this, "Chưa có phiên Termux, hãy mở Termux trước", Toast.LENGTH_LONG).show();
            return;
        }
        TerminalSession session = termuxService.getTermuxSession(0).getTerminalSession();
        terminalView.attachSession(session);
    }

    private Button makeButton(String label, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setOnClickListener(listener);
        return b;
    }

    private int overlayType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /** Kéo cửa sổ bằng thanh công cụ phía trên. */
    private class DragListener implements View.OnTouchListener {
        private int startX, startY;
        private float touchX, touchY;

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    startX = params.x;
                    startY = params.y;
                    touchX = e.getRawX();
                    touchY = e.getRawY();
                    return false;
                case MotionEvent.ACTION_MOVE:
                    params.x = startX + Math.round(e.getRawX() - touchX);
                    params.y = startY + Math.round(e.getRawY() - touchY);
                    windowManager.updateViewLayout(root, params);
                    return true;
            }
            return false;
        }
    }

    /** Client tối thiểu cho TerminalView. */
    private static class FloatViewClient implements TerminalViewClient {
        @Override public float onScale(float scale) { return scale; }
        @Override public void onSingleTapUp(MotionEvent e) {}
        @Override public boolean shouldBackButtonBeMappedToEscape() { return false; }
        @Override public boolean shouldEnforceCharBasedInput() { return false; }
        @Override public boolean shouldUseCtrlSpaceWorkaround() { return false; }
        @Override public boolean isTerminalViewSelected() { return true; }
        @Override public void copyModeChanged(boolean copyMode) {}
        @Override public boolean onKeyDown(int keyCode, KeyEvent e, TerminalSession session) { return false; }
        @Override public boolean onKeyUp(int keyCode, KeyEvent e) { return false; }
        @Override public boolean onLongPress(MotionEvent event) { return false; }
        @Override public boolean readControlKey() { return false; }
        @Override public boolean readAltKey() { return false; }
        @Override public boolean readShiftKey() { return false; }
        @Override public boolean readFnKey() { return false; }
        @Override public boolean onCodePoint(int codePoint, boolean ctrlDown, TerminalSession session) { return false; }
        @Override public void onEmulatorSet() {}
        @Override public void logError(String tag, String message) {}
        @Override public void logWarn(String tag, String message) {}
        @Override public void logInfo(String tag, String message) {}
        @Override public void logDebug(String tag, String message) {}
        @Override public void logVerbose(String tag, String message) {}
        @Override public void logStackTraceWithMessage(String tag, String message, Exception e) {}
        @Override public void logStackTrace(String tag, Exception e) {}
    }
}
