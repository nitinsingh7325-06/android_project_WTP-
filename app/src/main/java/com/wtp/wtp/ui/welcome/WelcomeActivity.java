package com.wtp.wtp.ui.welcome;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.ColorRes;
import androidx.annotation.DrawableRes;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;
import com.wtp.wtp.R;
import com.wtp.wtp.data.SecurityPreferences;
import com.wtp.wtp.ui.common.CyberAnimUtils;
import com.wtp.wtp.ui.dashboard.DashboardActivity;
import com.wtp.wtp.ui.pin.PinSetupActivity;

/**
 * Welcome and onboarding briefing introducing WTP – Who Touched My Phone's core protection pillars.
 */
public class WelcomeActivity extends AppCompatActivity {

    public static final String EXTRA_PREVIEW_MODE = "extra_preview_mode";

    private boolean isPreviewMode;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_welcome);
        CyberAnimUtils.setupEdgeToEdge(this, R.id.welcomeRoot);

        isPreviewMode = getIntent().getBooleanExtra(EXTRA_PREVIEW_MODE, false);

        View headerGroup = findViewById(R.id.welcomeHeaderGroup);
        View feature1 = findViewById(R.id.featureItem1);
        View feature2 = findViewById(R.id.featureItem2);
        View feature3 = findViewById(R.id.featureItem3);
        View ctaContainer = findViewById(R.id.welcomeCtaContainer);
        MaterialButton btnContinue = findViewById(R.id.btnWelcomeContinue);

        bindFeature(
                feature1,
                R.drawable.ic_shield_check,
                R.drawable.bg_icon_container_green,
                R.color.cyber_green,
                R.string.welcome_feature_1_title,
                R.string.welcome_feature_1_desc
        );
        bindFeature(
                feature2,
                R.drawable.ic_pin_lock,
                R.drawable.bg_icon_container_blue,
                R.color.cyber_blue,
                R.string.welcome_feature_2_title,
                R.string.welcome_feature_2_desc
        );
        bindFeature(
                feature3,
                R.drawable.ic_history,
                R.drawable.bg_icon_container_green,
                R.color.cyber_green,
                R.string.welcome_feature_3_title,
                R.string.welcome_feature_3_desc
        );

        if (isPreviewMode) {
            btnContinue.setText(R.string.welcome_back_dashboard);
        } else {
            btnContinue.setText(R.string.welcome_cta);
        }

        btnContinue.setOnClickListener(v -> {
            CyberAnimUtils.animatePressBounce(v);
            onContinueClicked();
        });

        CyberAnimUtils.animateEntrance(headerGroup, 60L);
        CyberAnimUtils.animateEntrance(feature1, 150L);
        CyberAnimUtils.animateEntrance(feature2, 230L);
        CyberAnimUtils.animateEntrance(feature3, 310L);
        CyberAnimUtils.animateEntrance(ctaContainer, 390L);
    }

    private void bindFeature(
            View root,
            @DrawableRes int iconRes,
            @DrawableRes int bgRes,
            @ColorRes int tintColorRes,
            @StringRes int titleRes,
            @StringRes int descRes
    ) {
        View iconContainer = root.findViewById(R.id.featureIconBg);
        ImageView ivIcon = root.findViewById(R.id.ivFeatureIcon);
        TextView tvTitle = root.findViewById(R.id.tvFeatureTitle);
        TextView tvDesc = root.findViewById(R.id.tvFeatureDesc);

        iconContainer.setBackgroundResource(bgRes);
        ivIcon.setImageResource(iconRes);
        ivIcon.setImageTintList(ColorStateList.valueOf(ContextCompat.getColor(this, tintColorRes)));
        tvTitle.setText(titleRes);
        tvDesc.setText(descRes);
    }

    private void onContinueClicked() {
        if (isPreviewMode) {
            CyberAnimUtils.finishWithFade(this);
            return;
        }
        SecurityPreferences prefs = new SecurityPreferences(this);
        prefs.setOnboardingComplete(true);

        Intent nextIntent = prefs.hasPin()
                ? new Intent(this, DashboardActivity.class)
                : new Intent(this, PinSetupActivity.class);
        CyberAnimUtils.navigateWithFade(this, nextIntent, !prefs.hasPin());
    }
}
