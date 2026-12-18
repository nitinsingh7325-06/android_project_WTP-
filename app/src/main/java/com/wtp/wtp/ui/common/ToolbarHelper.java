package com.wtp.wtp.ui.common;

import android.app.Activity;
import android.view.View;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.annotation.StringRes;

import com.wtp.wtp.R;

/**
 * Binds the reusable include_cyber_toolbar layout consistently across module screens.
 */
public final class ToolbarHelper {

    private ToolbarHelper() {
    }

    public static void bind(
            Activity activity,
            View toolbarRoot,
            @StringRes int titleRes,
            @StringRes int subtitleRes
    ) {
        TextView tvTitle = toolbarRoot.findViewById(R.id.tvToolbarTitle);
        TextView tvSubtitle = toolbarRoot.findViewById(R.id.tvToolbarSubtitle);
        ImageButton btnBack = toolbarRoot.findViewById(R.id.btnToolbarBack);

        tvTitle.setText(titleRes);
        tvSubtitle.setText(subtitleRes);
        btnBack.setOnClickListener(v -> CyberAnimUtils.finishWithFade(activity));
    }
}
