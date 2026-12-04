package com.code.droid.build;

import android.graphics.drawable.GradientDrawable;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;

import com.google.android.material.color.MaterialColors;

/** Colored status chip using theme attributes only. */
public final class StatusChip {
    private StatusChip() {}

    public static void apply(TextView tv, String status) {
        if (status == null || status.isEmpty()) status = Project.NEW;
        int attr;
        switch (status) {
            case Project.SUCCESS:
            case Project.BUILDING:
            case Project.EXTRACTING:
                attr = androidx.appcompat.R.attr.colorPrimary;
                break;
            case Project.FAILED:
            case Project.UNSUPPORTED:
                attr = androidx.appcompat.R.attr.colorError;
                break;
            default:
                attr = com.google.android.material.R.attr.colorOnSurfaceVariant;
        }
        int color = MaterialColors.getColor(tv, attr);
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(48f);
        d.setColor(ColorUtils.setAlphaComponent(color, 36));
        d.setStroke(2, ColorUtils.setAlphaComponent(color, 120));
        tv.setBackground(d);
        tv.setTextColor(color);
        float dp = tv.getResources().getDisplayMetrics().density;
        tv.setPadding((int) (10 * dp), (int) (3 * dp), (int) (10 * dp), (int) (3 * dp));
        tv.setText(status);
    }
}
