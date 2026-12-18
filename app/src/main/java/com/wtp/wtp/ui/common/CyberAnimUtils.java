package com.wtp.wtp.ui.common;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

import androidx.annotation.IdRes;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.wtp.wtp.R;

/**
 * Shared animation, window-bar, and activity transition utilities for the dark cyber UI.
 */
public final class CyberAnimUtils {

    private CyberAnimUtils() {
    }

    /**
     * Enables edge-to-edge layout with light status/navigation bar icons for dark surfaces,
     * and applies system bar insets as padding on the root view.
     */
    public static void setupEdgeToEdge(AppCompatActivity activity, @IdRes int rootId) {
        setupEdgeToEdge(activity, rootId, true);
    }

    public static void setupEdgeToEdge(
            AppCompatActivity activity,
            @IdRes int rootId,
            boolean lightSystemBars
    ) {
        WindowCompat.enableEdgeToEdge(activity.getWindow());
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(
                activity.getWindow(), activity.getWindow().getDecorView());
        if (controller != null) {
            controller.setAppearanceLightStatusBars(lightSystemBars);
            controller.setAppearanceLightNavigationBars(lightSystemBars);
        }

        View root = activity.findViewById(rootId);
        if (root != null) {
            final int initialLeft = root.getPaddingLeft();
            final int initialTop = root.getPaddingTop();
            final int initialRight = root.getPaddingRight();
            final int initialBottom = root.getPaddingBottom();

            ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
                Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
                v.setPadding(
                        initialLeft + bars.left,
                        initialTop + bars.top,
                        initialRight + bars.right,
                        initialBottom + bars.bottom
                );
                return insets;
            });
        }
    }

    /**
     * Smoothly fades in and slides a view upward with an optional stagger delay.
     */
    public static void animateEntrance(View view, long delayMs) {
        if (view == null) {
            return;
        }
        view.setAlpha(0f);
        view.setTranslationY(28f);
        view.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(delayMs)
                .setDuration(420L)
                .setInterpolator(new DecelerateInterpolator(1.6f))
                .start();
    }

    /**
     * Tactile press-bounce feedback for interactive buttons and toggles.
     */
    public static void animatePressBounce(View view) {
        if (view == null) {
            return;
        }
        view.animate().cancel();
        view.setScaleX(0.92f);
        view.setScaleY(0.92f);
        view.animate()
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(300L)
                .setInterpolator(new OvershootInterpolator(2.0f))
                .start();
    }

    /**
     * Horizontal shake animation for PIN mismatch feedback.
     */
    public static void shakeError(View view) {
        if (view == null) {
            return;
        }
        ObjectAnimator animator = ObjectAnimator.ofFloat(
                view,
                View.TRANSLATION_X,
                0f, -18f, 18f, -14f, 14f, -8f, 8f, 0f
        );
        animator.setDuration(380L);
        animator.start();
    }

    /**
     * Starts a continuous soft cyber-radar pulse animation on a ring view.
     */
    public static AnimatorSet startPulseRing(View ringView, float maxScale, long durationMs) {
        if (ringView == null) {
            return null;
        }
        ObjectAnimator scaleX = ObjectAnimator.ofFloat(ringView, View.SCALE_X, 0.94f, maxScale);
        ObjectAnimator scaleY = ObjectAnimator.ofFloat(ringView, View.SCALE_Y, 0.94f, maxScale);
        ObjectAnimator alpha = ObjectAnimator.ofFloat(ringView, View.ALPHA, 0.75f, 0.08f);

        for (ObjectAnimator anim : new ObjectAnimator[]{scaleX, scaleY, alpha}) {
            anim.setRepeatCount(ValueAnimator.INFINITE);
            anim.setRepeatMode(ValueAnimator.RESTART);
        }

        AnimatorSet set = new AnimatorSet();
        set.playTogether(scaleX, scaleY, alpha);
        set.setDuration(durationMs);
        set.setInterpolator(new AccelerateDecelerateInterpolator());
        set.start();
        return set;
    }

    /**
     * Stops an active pulse animator and gently resets the ring's scale and alpha.
     */
    public static void stopPulseRing(AnimatorSet animatorSet, View ringView, float restingAlpha) {
        if (animatorSet != null) {
            animatorSet.cancel();
        }
        if (ringView != null) {
            ringView.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(restingAlpha)
                    .setDuration(240L)
                    .start();
        }
    }

    /**
     * Starts an activity with smooth cyber fade transitions.
     */
    public static void navigateWithFade(Activity from, Intent intent, boolean finishCurrent) {
        from.startActivity(intent);
        applyFadeTransition(from, false);
        if (finishCurrent) {
            from.finish();
        }
    }

    /**
     * Finishes the current activity with a smooth fade-out transition.
     */
    public static void finishWithFade(Activity activity) {
        activity.finish();
        applyFadeTransition(activity, true);
    }

    @SuppressWarnings("deprecation")
    private static void applyFadeTransition(Activity activity, boolean isClose) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            int type = isClose
                    ? Activity.OVERRIDE_TRANSITION_CLOSE
                    : Activity.OVERRIDE_TRANSITION_OPEN;
            activity.overrideActivityTransition(type, R.anim.activity_fade_in, R.anim.activity_fade_out);
        } else {
            activity.overridePendingTransition(R.anim.activity_fade_in, R.anim.activity_fade_out);
        }
    }

    /**
     * Runs a delayed UI action on a view safely.
     */
    public static void runAfterDelay(View anchor, long delayMs, Runnable action) {
        if (anchor != null) {
            anchor.postDelayed(action, delayMs);
        }
    }

    /**
     * Helper to fade a view in when transitioning state text or badges.
     */
    public static void crossFadeText(View view, Runnable updateAction) {
        if (view == null) {
            updateAction.run();
            return;
        }
        view.animate()
                .alpha(0f)
                .setDuration(120L)
                .setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        view.animate().setListener(null);
                        updateAction.run();
                        view.animate().alpha(1f).setDuration(180L).start();
                    }
                })
                .start();
    }
}
