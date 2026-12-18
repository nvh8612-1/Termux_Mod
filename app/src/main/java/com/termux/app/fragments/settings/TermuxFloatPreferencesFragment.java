package com.termux.app.fragments.settings;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Toast;

import androidx.annotation.Keep;
import androidx.core.content.ContextCompat;
import androidx.preference.Preference;
import androidx.preference.PreferenceManager;
import androidx.preference.PreferenceFragmentCompat;

import com.termux.R;
import com.termux.app.ShizukuHelper;
import com.termux.app.TermuxFloatService;

import rikka.shizuku.Shizuku;

@Keep
public class TermuxFloatPreferencesFragment extends PreferenceFragmentCompat {

    private final Shizuku.OnRequestPermissionResultListener shizukuListener =
            (requestCode, grantResult) -> {
                if (requestCode == ShizukuHelper.REQUEST_CODE
                        && grantResult == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    grantViaShizuku();
                }
            };

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        setPreferencesFromResource(R.xml.termux_float_preferences, rootKey);

        Preference floatSwitch = findPreference("float_window_enabled");
        if (floatSwitch != null) {
            floatSwitch.setOnPreferenceChangeListener((p, newValue) -> {
                boolean enable = (Boolean) newValue;
                if (enable) return startFloat();
                TermuxFloatService.stop(requireContext());
                return true;
            });
        }

        Preference shizukuPref = findPreference("float_shizuku_grant");
        if (shizukuPref != null) {
            shizukuPref.setOnPreferenceClickListener(p -> {
                if (!ShizukuHelper.isAvailable()) {
                    toast("Shizuku chưa chạy");
                } else if (!ShizukuHelper.hasPermission()) {
                    ShizukuHelper.requestPermission();
                } else {
                    grantViaShizuku();
                }
                return true;
            });
        }
    }

    @Override
    public void onStart() {
        super.onStart();
        Shizuku.addRequestPermissionResultListener(shizukuListener);
    }

    @Override
    public void onStop() {
        Shizuku.removeRequestPermissionResultListener(shizukuListener);
        super.onStop();
    }

    /** Bật cửa sổ nổi: cần quyền overlay, lấy qua Shizuku nếu có, không thì mở màn hình hệ thống. */
    private boolean startFloat() {
        Context context = requireContext();
        if (Settings.canDrawOverlays(context)) {
            TermuxFloatService.start(context);
            return true;
        }
        if (ShizukuHelper.isAvailable() && ShizukuHelper.hasPermission()) {
            grantViaShizuku();
            return false;
        }
        Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + context.getPackageName()));
        startActivity(intent);
        toast("Hãy cấp quyền hiển thị trên ứng dụng khác rồi bật lại");
        return false;
    }

    private void grantViaShizuku() {
        Context context = getContext();
        if (context == null) return;
        new Thread(() -> {
            try {
                ShizukuHelper.grantTermuxPrivileges(context, isPowerSaving(context));
                toast("Đã cấp quyền qua Shizuku");
            } catch (Exception e) {
                toast("Lỗi Shizuku: " + e.getMessage());
            }
        }).start();
    }

    private boolean isPowerSaving(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean("float_power_saving", false);
    }

    private void toast(String message) {
        requireActivity().runOnUiThread(() ->
                Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show());
    }
}
