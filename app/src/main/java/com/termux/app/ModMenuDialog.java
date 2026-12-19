package com.termux.app;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Menu Mod: thẻ tối bo góc, mỗi mục là một hàng có biểu tượng. */
public final class ModMenuDialog {

    private ModMenuDialog() {}

    public static void show(Context context, Runnable onInstall, Runnable onFloat, Runnable onKeyboard) {
        Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(context, 20), dp(context, 18), dp(context, 20), dp(context, 12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF161616);
        bg.setCornerRadius(dp(context, 22));
        bg.setStroke(dp(context, 1), 0x33FFFFFF);
        card.setBackground(bg);

        TextView title = new TextView(context);
        title.setText("MOD");
        title.setTextColor(0xFFFFD600);
        title.setTextSize(20);
        title.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        title.setLetterSpacing(0.2f);
        title.setPadding(0, 0, 0, dp(context, 10));
        card.addView(title);

        card.addView(row(context, dialog, "\u26A1", "Cài nhanh module", "Git, Python, Node.js, RE, mạng...", onInstall));
        card.addView(row(context, dialog, "\uD83E\uDE9F", "Cửa sổ nổi", "Thu nhỏ thành thanh trắng, kéo được", onFloat));
        card.addView(row(context, dialog, "\u2328", "Bàn phím", "Bật hoặc tắt bàn phím ảo", onKeyboard));

        dialog.setContentView(card);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout((int) (context.getResources().getDisplayMetrics().widthPixels * 0.86f),
                    android.view.WindowManager.LayoutParams.WRAP_CONTENT);
            w.setWindowAnimations(android.R.style.Animation_Dialog);
        }
        dialog.show();
    }

    private static View row(Context c, Dialog d, String icon, String name, String hint, Runnable action) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(c, 8), dp(c, 12), dp(c, 8), dp(c, 12));

        GradientDrawable shape = new GradientDrawable();
        shape.setColor(Color.TRANSPARENT);
        shape.setCornerRadius(dp(c, 14));
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), shape, null));
        row.setClickable(true);
        row.setOnClickListener(v -> {
            d.dismiss();
            if (action != null) action.run();
        });

        TextView ic = new TextView(c);
        ic.setText(icon);
        ic.setTextSize(22);
        ic.setGravity(Gravity.CENTER);
        ic.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 44), dp(c, 44)));
        GradientDrawable chip = new GradientDrawable();
        chip.setColor(0xFF2A2A2A);
        chip.setCornerRadius(dp(c, 12));
        ic.setBackground(chip);
        row.addView(ic);

        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(c, 14), 0, 0, 0);

        TextView t = new TextView(c);
        t.setText(name);
        t.setTextColor(Color.WHITE);
        t.setTextSize(16);
        t.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        texts.addView(t);

        TextView h = new TextView(c);
        h.setText(hint);
        h.setTextColor(0xFF9E9E9E);
        h.setTextSize(12);
        h.setTypeface(Typeface.MONOSPACE);
        texts.addView(h);

        row.addView(texts);
        return row;
    }

    private static int dp(Context c, int v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }
}
