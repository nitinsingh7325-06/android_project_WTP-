package com.wtp.wtp.ui.splash;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import androidx.appcompat.app.AppCompatActivity;

import com.wtp.wtp.R;
import com.wtp.wtp.data.SecurityPreferences;
import com.wtp.wtp.ui.common.CyberAnimUtils;
import com.wtp.wtp.ui.dashboard.DashboardActivity;
import com.wtp.wtp.ui.pin.PinSetupActivity;
import com.wtp.wtp.ui.welcome.WelcomeActivity;

/**
 * Entry splash screen rendering the ~1 second cyber-eye opening animation
 * before smoothly transitioning directly to the Dashboard (or setup on first run).
 */
@SuppressLint("CustomSplashScreen")
public class SplashActivity extends AppCompatActivity {

    private static final long EYE_OPEN_DURATION_MS = 650L;
    private static final long SPLASH_TOTAL_MS = 1050L;

    private final Handler navigationHandler = new Handler(Looper.getMainLooper());
    private final Runnable routeRunnable = this::navigateNext;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_splash);
        CyberAnimUtils.setupEdgeToEdge(this, R.id.splashRoot, false);

        CyberEyeSplashView cyberEye = findViewById(R.id.cyberEyeSplashView);
        View brandText = findViewById(R.id.tvSplashBrand);
        View taglineText = findViewById(R.id.tvSplashTagline);

        brandText.setAlpha(0f);
        brandText.setTranslationY(14f);
        taglineText.setAlpha(0f);
        taglineText.setTranslationY(10f);

        cyberEye.startEyeOpenAnimation(EYE_OPEN_DURATION_MS);

        brandText.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(220L)
                .setDuration(480L)
                .setInterpolator(new DecelerateInterpolator(1.5f))
                .start();

        taglineText.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(340L)
                .setDuration(420L)
                .setInterpolator(new DecelerateInterpolator(1.5f))
                .start();

        navigationHandler.postDelayed(routeRunnable, SPLASH_TOTAL_MS);
    }

    private void navigateNext() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        SecurityPreferences prefs = new SecurityPreferences(this);
        Intent destination;
        if (!prefs.isOnboardingComplete()) {
            destination = new Intent(this, WelcomeActivity.class);
        } else if (!prefs.hasPin()) {
            destination = new Intent(this, PinSetupActivity.class);
        } else {
            destination = new Intent(this, DashboardActivity.class);
        }
        CyberAnimUtils.navigateWithFade(this, destination, true);
    }

    @Override
    protected void onDestroy() {
        navigationHandler.removeCallbacks(routeRunnable);
        super.onDestroy();
    }
}
