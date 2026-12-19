package com.termux.app;

import android.app.AlertDialog;
import android.content.Context;
import android.util.Log;

import com.termux.terminal.TerminalSession;

import java.util.ArrayList;
import java.util.List;

/**
 * Hộp chọn nhanh các module hay dùng. Khi xác nhận, lệnh cài được gửi vào
 * phiên terminal hiện tại, nên bạn thấy tiến trình cài ngay trong Termux.
 */
public final class QuickInstallDialog {

    private static final String LOG_TAG = "QuickInstallDialog";

    /** Mỗi nhóm: tên hiển thị, gói pkg (apt), gói pip. */
    private static final String[] GROUP_NAMES = {
            "Git",
            "Python + pip",
            "Node.js",
            "Reverse engineering (radare2, binutils)",
            "Python: aiohttp, rich, websocket-client, requests, pytz",
            "Build tools (clang, make, cmake)",
    };

    private static final String[][] GROUP_PKG = {
            {"git"},
            {"python", "python-pip"},
            {"nodejs"},
            {"radare2", "binutils", "file", "hexedit"},
            {},
            {"clang", "make", "cmake"},
    };

    private static final String[][] GROUP_PIP = {
            {},
            {},
            {},
            {},
            {"aiohttp", "rich", "websocket-client", "requests", "pytz"},
            {},
    };

    private QuickInstallDialog() {}

    public static void show(Context context, TerminalSession session) {
        boolean[] checked = new boolean[GROUP_NAMES.length];

        new AlertDialog.Builder(context)
                .setTitle("Cài nhanh module")
                .setMultiChoiceItems(GROUP_NAMES, checked, (d, which, isChecked) ->
                        checked[which] = isChecked)
                .setPositiveButton("Cài", (d, which) -> {
                    String command = buildCommand(checked);
                    if (command == null) return;
                    if (session == null) {
                        Log.w(LOG_TAG, "Không có phiên terminal để chạy lệnh");
                        return;
                    }
                    session.write(command + "\n");
                })
                .setNegativeButton("Hủy", null)
                .show();
    }

    /** Ghép các gói đã chọn thành một dòng lệnh. Trả về null nếu không chọn gì. */
    static String buildCommand(boolean[] checked) {
        List<String> pkgs = new ArrayList<>();
        List<String> pips = new ArrayList<>();
        for (int i = 0; i < checked.length; i++) {
            if (!checked[i]) continue;
            for (String p : GROUP_PKG[i]) if (!pkgs.contains(p)) pkgs.add(p);
            for (String p : GROUP_PIP[i]) if (!pips.contains(p)) pips.add(p);
        }
        if (pkgs.isEmpty() && pips.isEmpty()) return null;

        StringBuilder sb = new StringBuilder();
        if (!pkgs.isEmpty()) {
            sb.append("pkg update -y && pkg install -y ").append(String.join(" ", pkgs));
        }
        if (!pips.isEmpty()) {
            if (sb.length() > 0) sb.append(" && ");
            sb.append("pip install --break-system-packages ").append(String.join(" ", pips));
        }
        return sb.toString();
    }
}
