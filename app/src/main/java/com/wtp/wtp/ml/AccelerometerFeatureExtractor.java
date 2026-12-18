package com.wtp.wtp.ml;

import java.util.Arrays;
import java.util.List;

/**
 * Extracts 18 rate-invariant kinematic and statistical features from a 3-axis
 * accelerometer window for TensorFlow Lite movement classification.
 *
 * Feature order must match ml/train_movement_model.py exactly.
 */
public final class AccelerometerFeatureExtractor {

    public static final int NUM_FEATURES = 18;
    public static final int MIN_SAMPLES = 12;
    private static final double GRAVITY_TAU_SEC = 0.35;

    public static final class Sample {
        public final long timestampNs;
        public final float ax;
        public final float ay;
        public final float az;

        public Sample(long timestampNs, float ax, float ay, float az) {
            this.timestampNs = timestampNs;
            this.ax = ax;
            this.ay = ay;
            this.az = az;
        }
    }

    private AccelerometerFeatureExtractor() {
    }

    public static float[] extractFeatures(List<Sample> window) {
        if (window == null || window.size() < MIN_SAMPLES) {
            throw new IllegalArgumentException("At least " + MIN_SAMPLES + " samples are required.");
        }
        int n = window.size();
        float[] timestampsSec = new float[n];
        float[] ax = new float[n];
        float[] ay = new float[n];
        float[] az = new float[n];

        long t0 = window.get(0).timestampNs;
        for (int i = 0; i < n; i++) {
            Sample s = window.get(i);
            timestampsSec[i] = Math.max(0f, (s.timestampNs - t0) / 1_000_000_000f);
            ax[i] = s.ax;
            ay[i] = s.ay;
            az[i] = s.az;
        }
        return extractFeatures(timestampsSec, ax, ay, az);
    }

    public static float[] extractFeatures(float[] timestampsSec, float[] ax, float[] ay, float[] az) {
        int n = ax.length;
        if (n < MIN_SAMPLES || timestampsSec.length != n || ay.length != n || az.length != n) {
            throw new IllegalArgumentException("Invalid accelerometer arrays.");
        }

        double[] mag = new double[n];
        double[] gx = new double[n];
        double[] gy = new double[n];
        double[] gz = new double[n];

        gx[0] = ax[0];
        gy[0] = ay[0];
        gz[0] = az[0];
        mag[0] = Math.sqrt((double) ax[0] * ax[0] + (double) ay[0] * ay[0] + (double) az[0] * az[0]);

        int m = n - 1;
        double[] lx = new double[m];
        double[] ly = new double[m];
        double[] lz = new double[m];
        double[] linMag = new double[m];
        double[] jerk = new double[m];
        double[] tiltRate = new double[m];

        for (int i = 1; i < n; i++) {
            mag[i] = Math.sqrt((double) ax[i] * ax[i] + (double) ay[i] * ay[i] + (double) az[i] * az[i]);
            double dt = Math.max(0.01, timestampsSec[i] - timestampsSec[i - 1]);
            double alpha = Math.exp(-dt / GRAVITY_TAU_SEC);

            gx[i] = alpha * gx[i - 1] + (1.0 - alpha) * ax[i];
            gy[i] = alpha * gy[i - 1] + (1.0 - alpha) * ay[i];
            gz[i] = alpha * gz[i - 1] + (1.0 - alpha) * az[i];

            int idx = i - 1;
            lx[idx] = ax[i] - gx[i];
            ly[idx] = ay[i] - gy[i];
            lz[idx] = az[i] - gz[i];
            linMag[idx] = Math.sqrt(lx[idx] * lx[idx] + ly[idx] * ly[idx] + lz[idx] * lz[idx]);

            double dax = ax[i] - ax[i - 1];
            double day = ay[i] - ay[i - 1];
            double daz = az[i] - az[i - 1];
            jerk[idx] = Math.sqrt(dax * dax + day * day + daz * daz) / dt;

            tiltRate[idx] = angleDegrees(
                    gx[i - 1], gy[i - 1], gz[i - 1],
                    gx[i], gy[i], gz[i]
            ) / dt;
        }

        // 0-1: mean and std of total acceleration magnitude
        double sumMag = 0.0;
        for (double v : mag) {
            sumMag += v;
        }
        double meanMag = sumMag / n;
        double varMag = 0.0;
        for (double v : mag) {
            double diff = v - meanMag;
            varMag += diff * diff;
        }
        double stdMag = Math.sqrt(varMag / n);

        // 2-6: max, mean, std, rms, energy of linear magnitude
        double maxLin = 0.0;
        double sumLin = 0.0;
        double sumLinSq = 0.0;
        double sumXySq = 0.0;
        double sumZSq = 0.0;
        double sumSma = 0.0;
        int highPeaks = 0;
        int medPeaks = 0;

        for (int i = 0; i < m; i++) {
            double d = linMag[i];
            if (d > maxLin) {
                maxLin = d;
            }
            sumLin += d;
            double dSq = d * d;
            sumLinSq += dSq;
            sumXySq += lx[i] * lx[i] + ly[i] * ly[i];
            sumZSq += lz[i] * lz[i];
            sumSma += Math.abs(lx[i]) + Math.abs(ly[i]) + Math.abs(lz[i]);
            if (d > 2.5) {
                highPeaks++;
            }
            if (d > 1.2) {
                medPeaks++;
            }
        }
        double meanLin = sumLin / m;
        double varLin = 0.0;
        for (double d : linMag) {
            double diff = d - meanLin;
            varLin += diff * diff;
        }
        double stdLin = Math.sqrt(varLin / m);
        double energyLin = sumLinSq / m;
        double rmsLin = Math.sqrt(energyLin);

        // 7-8: mean and max jerk
        double sumJerk = 0.0;
        double maxJerk = 0.0;
        for (double j : jerk) {
            sumJerk += j;
            if (j > maxJerk) {
                maxJerk = j;
            }
        }
        double meanJerk = sumJerk / m;

        // 9-10: tilt angle delta (start gravity vs end gravity) and max tilt rate
        int edgeCount = Math.min(4, n);
        double gsX = 0.0, gsY = 0.0, gsZ = 0.0;
        double geX = 0.0, geY = 0.0, geZ = 0.0;
        for (int i = 0; i < edgeCount; i++) {
            gsX += gx[i];
            gsY += gy[i];
            gsZ += gz[i];
            int endIdx = n - 1 - i;
            geX += gx[endIdx];
            geY += gy[endIdx];
            geZ += gz[endIdx];
        }
        double tiltAngleDelta = angleDegrees(
                gsX / edgeCount, gsY / edgeCount, gsZ / edgeCount,
                geX / edgeCount, geY / edgeCount, geZ / edgeCount
        );

        double maxTiltRate = 0.0;
        for (double r : tiltRate) {
            if (r > maxTiltRate) {
                maxTiltRate = r;
            }
        }

        // 11: absolute az shift between first and second halves
        int half = n / 2;
        double firstZ = 0.0;
        for (int i = 0; i < half; i++) {
            firstZ += az[i];
        }
        double secondZ = 0.0;
        for (int i = half; i < n; i++) {
            secondZ += az[i];
        }
        double absZShift = Math.abs((secondZ / (n - half)) - (firstZ / half));

        // 12: horizontal-to-vertical linear energy ratio
        double xyToZRatio = sumXySq / (sumZSq + 0.1);

        // 13: zero-crossing rate of centered linear magnitude
        int zeroCrossings = 0;
        for (int i = 1; i < m; i++) {
            double prev = linMag[i - 1] - meanLin;
            double curr = linMag[i] - meanLin;
            if ((prev > 0.0 && curr < 0.0) || (prev < 0.0 && curr > 0.0)) {
                zeroCrossings++;
            }
        }
        double zeroCrossingRate = (double) zeroCrossings / Math.max(1, m - 1);

        // 14-15: fraction of high/med linear peaks
        double peakFracHigh = (double) highPeaks / m;
        double peakFracMed = (double) medPeaks / m;

        // 16: IQR of linear magnitude
        double[] sorted = Arrays.copyOf(linMag, m);
        Arrays.sort(sorted);
        double q75 = percentile(sorted, 0.75);
        double q25 = percentile(sorted, 0.25);
        double iqrLin = q75 - q25;

        // 17: Signal Magnitude Area
        double sma = sumSma / m;

        return new float[]{
                (float) meanMag,
                (float) stdMag,
                (float) maxLin,
                (float) meanLin,
                (float) stdLin,
                (float) rmsLin,
                (float) energyLin,
                (float) meanJerk,
                (float) maxJerk,
                (float) tiltAngleDelta,
                (float) maxTiltRate,
                (float) absZShift,
                (float) xyToZRatio,
                (float) zeroCrossingRate,
                (float) peakFracHigh,
                (float) peakFracMed,
                (float) iqrLin,
                (float) sma
        };
    }

    private static double angleDegrees(
            double x1, double y1, double z1,
            double x2, double y2, double z2
    ) {
        double n1 = Math.sqrt(x1 * x1 + y1 * y1 + z1 * z1);
        double n2 = Math.sqrt(x2 * x2 + y2 * y2 + z2 * z2);
        if (n1 < 1e-6 || n2 < 1e-6) {
            return 0.0;
        }
        double dot = (x1 * x2 + y1 * y2 + z1 * z2) / (n1 * n2);
        double clamped = Math.max(-1.0, Math.min(1.0, dot));
        return Math.toDegrees(Math.acos(clamped));
    }

    private static double percentile(double[] sorted, double p) {
        if (sorted.length == 0) {
            return 0.0;
        }
        if (sorted.length == 1) {
            return sorted[0];
        }
        double pos = p * (sorted.length - 1);
        int lo = (int) Math.floor(pos);
        int hi = (int) Math.ceil(pos);
        double frac = pos - lo;
        return sorted[lo] + frac * (sorted[hi] - sorted[lo]);
    }
}
