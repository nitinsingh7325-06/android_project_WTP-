package com.wtp.wtp;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Tracks foreground activity visibility so WTP respects Android background camera
 * restrictions and uses notification-based CameraX capture when not in the foreground.
 */
public class WtpApplication extends Application implements Application.ActivityLifecycleCallbacks {

    private static final AtomicInteger startedCount = new AtomicInteger(0);

    public static boolean isAppInForeground() {
        return startedCount.get() > 0;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        registerActivityLifecycleCallbacks(this);
    }

    @Override
    public void onActivityStarted(@NonNull Activity activity) {
        startedCount.incrementAndGet();
    }

    @Override
    public void onActivityStopped(@NonNull Activity activity) {
        int val = startedCount.decrementAndGet();
        if (val < 0) {
            startedCount.set(0);
        }
    }

    @Override
    public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle savedInstanceState) {
    }

    @Override
    public void onActivityResumed(@NonNull Activity activity) {
    }

    @Override
    public void onActivityPaused(@NonNull Activity activity) {
    }

    @Override
    public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle outState) {
    }

    @Override
    public void onActivityDestroyed(@NonNull Activity activity) {
    }
}
