package com.termux.app;

import android.animation.ValueAnimator;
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
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewOutlineProvider;
import android.view.ViewPropertyAnimator;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;
import androidx.preference.PreferenceManager;

import com.termux.R;
import com.termux.terminal.TerminalSession;
import com.termux.view.TerminalView;
import com.termux.view.TerminalViewClient;

/**
 * Cửa sổ nổi hiển thị phiên terminal của Termux, có ba cỡ:
 *  - MINI: cửa sổ nhỏ bo góc, dòng lệnh vẫn hiện (chữ rất nhỏ), kéo được bằng thanh trắng phía trên.
 *    Đây là cỡ mặc định khi mở. Chạm vào thanh trắng để mở rộng.
 *  - NORMAL: cửa sổ vừa, có thanh nút.
 *  - FULL: toàn màn hình, chữ nhỏ nhất để hiện nhiều ô nhất.
 * Cửa sổ vẽ lại theo từng khung hình nên thấy output của Python ngay lập tức.
 * Service chạy foreground nên shell vẫn chạy khi bạn đóng app.
 */
public class TermuxFloatService extends Service {

    private static final String CHANNEL_ID = "termux_float";
    private static final int NOTIFICATION_ID = 7701;
    private static final String ACTION_TOGGLE_HIDE = "com.termux.float.TOGGLE_HIDE";
    private static final String ACTION_STOP = "com.termux.float.STOP";

    private static final int MODE_MINI = 0;
    private static final int MODE_NORMAL = 1;
    private static final int MODE_FULL = 2;

    private static final int MIN_TEXT = 4;
    private static final int MAX_TEXT = 48;
    // Luôn bắt đầu ở cỡ chữ nhỏ nhất (A- tối đa), bấm A+ để to lên
    private static final int TEXT_MINI = MIN_TEXT;
    private static final int TEXT_NORMAL = MIN_TEXT;
    private static final int TEXT_FULL = MIN_TEXT;

    private WindowManager windowManager;
    private LinearLayout root;
    private LinearLayout bar;
    private LinearLayout handleBox;
    private LinearLayout inputRow;
    private EditText input;
    private Button ctrlButton;
    private TerminalSession session;
    private boolean penOn = false;
    private boolean ctrlOn = false;
    private TerminalView terminalView;
    private WindowManager.LayoutParams params;
    private TermuxService termuxService;
    private int mode = MODE_MINI;
    private int textSize = TEXT_MINI;
    private boolean ticking = false;
    private ValueAnimator sizeAnimator;

    private static final int EDGE_LEFT = 0;
    private static final int EDGE_RIGHT = 1;
    private static final int EDGE_TOP = 2;
    private static final int EDGE_BOTTOM = 3;
    private View dockBar;
    private WindowManager.LayoutParams dockParams;
    private boolean docked = false;
    private int dockEdge = EDGE_RIGHT;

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

    /** Vẽ lại theo từng khung hình (FPS tối đa của màn hình); tiết kiệm pin thì ~10 FPS. */
    private final Runnable frameTick = new Runnable() {
        @Override
        public void run() {
            if (!ticking || terminalView == null) return;
            terminalView.onScreenUpdated();
            boolean powerSaving = PreferenceManager.getDefaultSharedPreferences(
                    TermuxFloatService.this).getBoolean("float_power_saving", false);
            if (powerSaving) terminalView.postDelayed(this, 100);
            else terminalView.postOnAnimation(this);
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
        bindService(new Intent(this, TermuxService.class), connection, BIND_AUTO_CREATE);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_TOGGLE_HIDE.equals(intent.getAction()) && root != null) {
            if (docked) undock();
            else if (mode == MODE_MINI) setMode(MODE_NORMAL, true);
            else setMode(MODE_MINI, true);
        } else if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        stopTicking();
        if (sizeAnimator != null) sizeAnimator.cancel();
        try { unbindService(connection); } catch (Exception ignored) {}
        if (windowManager != null && root != null && root.getParent() != null) {
            windowManager.removeView(root);
        }
        if (windowManager != null && dockBar != null && dockBar.getParent() != null) {
            windowManager.removeView(dockBar);
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ---------- Cửa sổ ----------

    private void buildWindow() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        params = new WindowManager.LayoutParams(
                dp(150), dp(110), overlayType(),
                flagsFor(MODE_MINI),
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = dm.widthPixels - dp(150);
        params.y = dp(120);

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF0101010);
        bg.setCornerRadius(dp(14));
        bg.setStroke(dp(1), 0x44FFFFFF);
        root.setBackground(bg);
        root.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        root.setClipToOutline(true);

        // Thanh trắng nhỏ: dùng để kéo cửa sổ mini, chạm để mở rộng
        handleBox = new LinearLayout(this);
        handleBox.setGravity(Gravity.CENTER);
        View pill = new View(this);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(0xFFFFFFFF);
        pillBg.setCornerRadius(dp(3));
        pill.setBackground(pillBg);
        handleBox.addView(pill, new LinearLayout.LayoutParams(dp(40), dp(5)));
        handleBox.setOnTouchListener(new DragTapListener(() -> setMode(MODE_NORMAL, true)));
        root.addView(handleBox, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(18)));

        // Thanh nút cho cỡ vừa và toàn màn hình
        bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(0xFF2A2A2A);
        bar.addView(makeButton("A+", v -> changeText(2)));
        bar.addView(makeButton("A-", v -> changeText(-2)));
        bar.addView(makeButton("⤢", v -> setMode(mode == MODE_FULL ? MODE_NORMAL : MODE_FULL, true)));
        bar.addView(makeButton("✎", v -> togglePen()));
        bar.addView(makeButton("▾", v -> setMode(MODE_MINI, true)));
        bar.addView(makeButton("X", v -> stopSelf()));
        bar.setOnTouchListener(new DragTapListener(null));
        root.addView(bar);

        terminalView = new TerminalView(this, null);
        terminalView.setTextSize(dp(textSize));
        terminalView.setTerminalViewClient(new FloatViewClient());
        root.addView(terminalView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setBackgroundColor(0xFF1E1E1E);
        inputRow.setVisibility(View.GONE);

        input = new EditText(this);
        input.setHint("Nhập lệnh...");
        input.setHintTextColor(0xFF888888);
        input.setTextColor(0xFFFFFFFF);
        input.setTextSize(14);
        input.setSingleLine(true);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEND);
        input.setOnEditorActionListener((v, actionId, ev) -> {
            sendInput();
            return true;
        });
        inputRow.addView(input, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        ctrlButton = makeButton("CTRL", v -> setCtrl(!ctrlOn));
        inputRow.addView(ctrlButton);
        inputRow.addView(makeButton("^C", v -> {
            if (session != null) session.write(String.valueOf((char) 3));
        }));
        inputRow.addView(makeButton("Gửi", v -> sendInput()));
        root.addView(inputRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN;
        applyModeViews(MODE_MINI);
        windowManager.addView(root, params);
        buildDockBar();
    }

    private int flagsFor(int m) {
        int f = WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        // Cỡ mini không cần bàn phím nên không giành focus
        if (m == MODE_MINI) f |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        return f;
    }

    private void applyModeViews(int m) {
        handleBox.setVisibility(m == MODE_MINI ? View.VISIBLE : View.GONE);
        bar.setVisibility(m == MODE_MINI ? View.GONE : View.VISIBLE);
        if (inputRow != null) inputRow.setVisibility(penOn && m != MODE_MINI ? View.VISIBLE : View.GONE);
    }

    /** Chuyển cỡ cửa sổ, có animation đổi kích thước. Dòng lệnh luôn hiện, chỉ đổi cỡ chữ. */
    private void setMode(int newMode, boolean animate) {
        if (newMode == mode || root == null) return;
        mode = newMode;
        DisplayMetrics dm = getResources().getDisplayMetrics();

        int toW, toH, toX, toY;
        switch (newMode) {
            case MODE_FULL:
                toW = dm.widthPixels;
                toH = dm.heightPixels;
                toX = 0;
                toY = 0;
                textSize = TEXT_FULL;
                break;
            case MODE_NORMAL:
                toW = dp(320);
                toH = dp(240);
                toX = Math.max(0, Math.min(params.x, dm.widthPixels - toW));
                toY = Math.max(0, Math.min(params.y, dm.heightPixels - toH));
                textSize = TEXT_NORMAL;
                break;
            default:
                toW = dp(150);
                toH = dp(110);
                toX = Math.max(0, Math.min(params.x, dm.widthPixels - toW));
                toY = Math.max(0, Math.min(params.y, dm.heightPixels - toH));
                textSize = TEXT_MINI;
                break;
        }

        applyModeViews(newMode);
        params.flags = flagsFor(newMode);
        terminalView.setTextSize(dp(textSize));

        if (sizeAnimator != null) sizeAnimator.cancel();
        if (!animate) {
            params.width = toW;
            params.height = toH;
            params.x = toX;
            params.y = toY;
            windowManager.updateViewLayout(root, params);
        } else {
            final int fromW = params.width, fromH = params.height, fromX = params.x, fromY = params.y;
            final int tw = toW, th = toH, tx = toX, ty = toY;
            sizeAnimator = ValueAnimator.ofFloat(0f, 1f);
            sizeAnimator.setDuration(220);
            sizeAnimator.setInterpolator(new DecelerateInterpolator());
            sizeAnimator.addUpdateListener(a -> {
                if (root.getParent() == null) return;
                float t = (float) a.getAnimatedValue();
                params.width = Math.round(fromW + (tw - fromW) * t);
                params.height = Math.round(fromH + (th - fromH) * t);
                params.x = Math.round(fromX + (tx - fromX) * t);
                params.y = Math.round(fromY + (ty - fromY) * t);
                windowManager.updateViewLayout(root, params);
            });
            sizeAnimator.start();
        }
        updateNotification();
    }

    private void togglePen() {
        penOn = !penOn;
        applyModeViews(mode);
        if (penOn) input.requestFocus();
    }

    private void setCtrl(boolean on) {
        ctrlOn = on;
        ctrlButton.setBackgroundColor(on ? 0xFFFFD600 : 0xFF555555);
        ctrlButton.setTextColor(on ? 0xFF000000 : 0xFFFFFFFF);
    }

    /** Gửi nội dung ô nhập vào phiên Termux. Có CTRL thì gửi Ctrl + ký tự đầu (ví dụ c = Ctrl+C). */
    private void sendInput() {
        if (session == null) {
            Toast.makeText(this, "Chưa có phiên Termux", Toast.LENGTH_SHORT).show();
            return;
        }
        String text = input.getText().toString();
        if (ctrlOn) {
            if (text.isEmpty()) {
                Toast.makeText(this, "Gõ một ký tự (ví dụ c) rồi bấm Gửi", Toast.LENGTH_SHORT).show();
                return;
            }
            char c = Character.toLowerCase(text.charAt(0));
            session.write(String.valueOf((char) (c & 0x1f)));
            setCtrl(false);
        } else {
            session.write(text + "\r");
        }
        input.setText("");
    }

    private void changeText(int delta) {
        textSize = Math.max(MIN_TEXT, Math.min(MAX_TEXT, textSize + delta));
        terminalView.setTextSize(dp(textSize));
    }

    /** Thả tay xong ở cỡ mini thì cửa sổ tự trượt vào mép gần nhất. */
    private void snapToEdge() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int target = (params.x + params.width / 2 < dm.widthPixels / 2) ? 0 : dm.widthPixels - params.width;
        params.y = Math.max(0, Math.min(dm.heightPixels - params.height, params.y));
        ValueAnimator a = ValueAnimator.ofInt(params.x, target);
        a.setDuration(220);
        a.setInterpolator(new DecelerateInterpolator());
        a.addUpdateListener(an -> {
            if (root == null || root.getParent() == null) return;
            params.x = (int) an.getAnimatedValue();
            windowManager.updateViewLayout(root, params);
        });
        a.start();
    }

    // ---------- Lật vào mép màn hình ----------

    private int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(Math.max(lo, hi), v));
    }

    private void buildDockBar() {
        dockBar = new View(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFFFFFFF);
        bg.setCornerRadius(dp(8));
        dockBar.setBackground(bg);
        dockBar.setVisibility(View.GONE);
        dockBar.setOnTouchListener(new DockTouchListener());

        dockParams = new WindowManager.LayoutParams(
                dp(10), dp(72), overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        dockParams.gravity = Gravity.TOP | Gravity.START;
        windowManager.addView(dockBar, dockParams);
    }

    /** Thả tay sát mép nào thì cửa sổ mini lật vào mép đó. */
    private void dockIfAtEdge() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int t = dp(12);
        int edge = -1;
        if (params.x <= t) edge = EDGE_LEFT;
        else if (params.x + params.width >= dm.widthPixels - t) edge = EDGE_RIGHT;
        else if (params.y <= t) edge = EDGE_TOP;
        else if (params.y + params.height >= dm.heightPixels - t) edge = EDGE_BOTTOM;
        if (edge >= 0) dock(edge);
    }

    private void dock(int edge) {
        if (docked || root == null) return;
        docked = true;
        dockEdge = edge;
        stopTicking();
        DisplayMetrics dm = getResources().getDisplayMetrics();
        boolean sideEdge = (edge == EDGE_LEFT || edge == EDGE_RIGHT);

        // Bản lề nằm ở mép màn hình, cửa sổ lật quanh bản lề đó
        root.animate().cancel();
        dockBar.animate().cancel();
        root.setCameraDistance(dm.density * 8000f);
        if (sideEdge) {
            root.setPivotX(edge == EDGE_LEFT ? 0f : params.width);
            root.setPivotY(params.height / 2f);
        } else {
            root.setPivotX(params.width / 2f);
            root.setPivotY(edge == EDGE_TOP ? 0f : params.height);
        }

        // Thanh trắng nằm đúng chỗ cửa sổ vừa lật vào
        if (sideEdge) {
            dockParams.width = dp(10);
            dockParams.height = dp(72);
            dockParams.x = (edge == EDGE_LEFT) ? 0 : dm.widthPixels - dp(10);
            dockParams.y = clamp(params.y + params.height / 2 - dp(36), 0, dm.heightPixels - dp(72));
        } else {
            dockParams.width = dp(72);
            dockParams.height = dp(10);
            dockParams.x = clamp(params.x + params.width / 2 - dp(36), 0, dm.widthPixels - dp(72));
            dockParams.y = (edge == EDGE_TOP) ? 0 : dm.heightPixels - dp(10);
        }
        windowManager.updateViewLayout(dockBar, dockParams);

        float to = (edge == EDGE_LEFT || edge == EDGE_BOTTOM) ? -90f : 90f;
        ViewPropertyAnimator a = root.animate().setDuration(220).withEndAction(() -> {
            root.setVisibility(View.GONE);
            root.setRotationX(0f);
            root.setRotationY(0f);
            dockBar.setAlpha(0f);
            dockBar.setScaleX(0.4f);
            dockBar.setScaleY(0.4f);
            dockBar.setVisibility(View.VISIBLE);
            dockBar.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start();
        });
        if (sideEdge) a.rotationY(to); else a.rotationX(to);
        a.start();
        updateNotification();
    }

    /** Chạm vào thanh trắng: cửa sổ nhỏ lật ra lại từ mép. */
    private void undock() {
        if (!docked || root == null) return;
        docked = false;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        boolean sideEdge = (dockEdge == EDGE_LEFT || dockEdge == EDGE_RIGHT);

        // Đặt cửa sổ ngay tại vị trí thanh trắng đang đứng (đã kéo dọc mép nếu có)
        if (sideEdge) {
            params.x = (dockEdge == EDGE_LEFT) ? 0 : dm.widthPixels - params.width;
            params.y = clamp(dockParams.y + dp(36) - params.height / 2, 0, dm.heightPixels - params.height);
        } else {
            params.y = (dockEdge == EDGE_TOP) ? 0 : dm.heightPixels - params.height;
            params.x = clamp(dockParams.x + dp(36) - params.width / 2, 0, dm.widthPixels - params.width);
        }
        windowManager.updateViewLayout(root, params);

        dockBar.animate().cancel();
        dockBar.animate().alpha(0f).setDuration(120)
                .withEndAction(() -> dockBar.setVisibility(View.GONE)).start();

        root.animate().cancel();
        root.setCameraDistance(dm.density * 8000f);
        if (sideEdge) {
            root.setPivotX(dockEdge == EDGE_LEFT ? 0f : params.width);
            root.setPivotY(params.height / 2f);
        } else {
            root.setPivotX(params.width / 2f);
            root.setPivotY(dockEdge == EDGE_TOP ? 0f : params.height);
        }
        float from = (dockEdge == EDGE_LEFT || dockEdge == EDGE_BOTTOM) ? -90f : 90f;
        root.setVisibility(View.VISIBLE);
        if (sideEdge) {
            root.setRotationY(from);
            root.animate().rotationY(0f).setDuration(220).start();
        } else {
            root.setRotationX(from);
            root.animate().rotationX(0f).setDuration(220).start();
        }
        startTicking();
        updateNotification();
    }

    /** Kéo thanh trắng dọc theo mép, chạm nhẹ để mở lại cửa sổ. */
    private class DockTouchListener implements View.OnTouchListener {
        private int startX, startY;
        private float touchX, touchY;
        private boolean dragging;

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            int slop = ViewConfiguration.get(TermuxFloatService.this).getScaledTouchSlop();
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    startX = dockParams.x;
                    startY = dockParams.y;
                    touchX = e.getRawX();
                    touchY = e.getRawY();
                    dragging = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - touchX;
                    float dy = e.getRawY() - touchY;
                    if (!dragging && (Math.abs(dx) > slop || Math.abs(dy) > slop)) dragging = true;
                    if (dragging) {
                        if (dockEdge == EDGE_LEFT || dockEdge == EDGE_RIGHT) {
                            dockParams.y = clamp(startY + Math.round(dy), 0, dm.heightPixels - dockParams.height);
                        } else {
                            dockParams.x = clamp(startX + Math.round(dx), 0, dm.widthPixels - dockParams.width);
                        }
                        windowManager.updateViewLayout(dockBar, dockParams);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!dragging) undock();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    return true;
            }
            return false;
        }
    }

    // ---------- Vẽ lại ----------

    private void startTicking() {
        if (ticking || terminalView == null) return;
        ticking = true;
        terminalView.postOnAnimation(frameTick);
    }

    private void stopTicking() {
        ticking = false;
        if (terminalView != null) terminalView.removeCallbacks(frameTick);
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
                .addAction(0, mode == MODE_MINI ? "Mở rộng" : "Thu nhỏ", togglePi)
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
        session = termuxService.getTermuxSession(0).getTerminalSession();
        terminalView.attachSession(session);
        startTicking();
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

    /** Kéo cửa sổ; nếu có onTap thì chạm nhẹ (không kéo) sẽ gọi onTap. */
    private class DragTapListener implements View.OnTouchListener {
        private final Runnable onTap;
        private int startX, startY;
        private float touchX, touchY;
        private boolean dragging;

        DragTapListener(Runnable onTap) {
            this.onTap = onTap;
        }

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            int slop = ViewConfiguration.get(TermuxFloatService.this).getScaledTouchSlop();
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    startX = params.x;
                    startY = params.y;
                    touchX = e.getRawX();
                    touchY = e.getRawY();
                    dragging = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - touchX;
                    float dy = e.getRawY() - touchY;
                    if (!dragging && (Math.abs(dx) > slop || Math.abs(dy) > slop)) dragging = true;
                    if (dragging && mode != MODE_FULL) {
                        params.x = startX + Math.round(dx);
                        params.y = startY + Math.round(dy);
                        windowManager.updateViewLayout(root, params);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (dragging) {
                        if (mode == MODE_MINI) dockIfAtEdge();
                    } else if (onTap != null) {
                        onTap.run();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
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
