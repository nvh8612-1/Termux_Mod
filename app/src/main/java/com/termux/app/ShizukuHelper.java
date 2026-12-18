package com.termux.app;

import android.content.Context;
import android.content.pm.PackageManager;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;

import rikka.shizuku.Shizuku;

/**
 * Cầu nối với Shizuku. Shizuku chạy các lệnh với đặc quyền shell (giống adb shell)
 * sau khi người dùng cấp quyền một lần trong app Shizuku.
 */
public final class ShizukuHelper {

    public static final int REQUEST_CODE = 0x7e11;
    private static final String LOG_TAG = "ShizukuHelper";

    private ShizukuHelper() {}

    /** Shizuku đang chạy và đã kết nối được. */
    public static boolean isAvailable() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean hasPermission() {
        try {
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void requestPermission() {
        Shizuku.requestPermission(REQUEST_CODE);
    }

    /**
     * Chạy một lệnh shell với đặc quyền Shizuku và trả về stdout.
     * Dùng reflection vì Shizuku.newProcess là API nội bộ được Shizuku mở cho app.
     */
    public static String exec(String command) throws Exception {
        Method m = Shizuku.class.getDeclaredMethod("newProcess",
                String[].class, String[].class, String.class);
        m.setAccessible(true);
        Process process = (Process) m.invoke(null,
                new String[]{"sh", "-c", command}, null, null);

        StringBuilder out = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) out.append(line).append('\n');
        }
        int code = process.waitFor();
        if (code != 0) throw new IllegalStateException("exit " + code + ": " + out);
        return out.toString();
    }

    /**
     * Cấp quyền vẽ trên ứng dụng khác và đưa Termux vào danh sách không bị
     * tối ưu pin, để service nổi và shell không bị Android giết khi ẩn.
     */
    public static void grantTermuxPrivileges(Context context, boolean powerSaving) throws Exception {
        String pkg = context.getPackageName();
        exec("appops set " + pkg + " SYSTEM_ALERT_WINDOW allow");
        if (powerSaving) {
            // Tiết kiệm pin: không đưa Termux vào danh sách miễn tối ưu pin, để Android được phép Doze.
            Log.i(LOG_TAG, "Tiết kiệm pin bật, bỏ qua bước whitelist");
            return;
        }
        exec("dumpsys deviceidle whitelist +" + pkg);
        Log.i(LOG_TAG, "Đã cấp quyền cho " + pkg + " qua Shizuku");
    }
}
