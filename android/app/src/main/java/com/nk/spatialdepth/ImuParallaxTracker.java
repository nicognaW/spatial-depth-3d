package com.nk.spatialdepth;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.SystemClock;
import android.view.Display;
import android.view.Surface;
import android.view.WindowManager;

/**
 * 200Hz SE(3) Quaternion IMU Parallax Tracker + Home Scroll Offset + Interactive Touch-Peek.
 */
public final class ImuParallaxTracker implements SensorEventListener {
    private final Context ctx;
    private final SensorManager sm;
    private final Sensor rotSensor;
    private volatile Display boundDisplay = null;

    private boolean running = false;
    private String motionMode = SpatialConfig.MOTION_TILT;

    private final float[] qRef = {0, 0, 0, 1};
    private final float[] qCur = {0, 0, 0, 1};
    private final float[] qPrev = {0, 0, 0, 1};
    private boolean hasRef = false;
    private long lastSensorNs = 0;
    private long startMs = 0;
    private float omegaSmooth = 0f;
    private float stillSec = 0f;

    private float imuX = 0f, imuY = 0f;
    private float scrollOffsetX = 0f;
    private float touchX = 0f, touchY = 0f;
    private boolean touchActive = false;

    private float outX = 0f, outY = 0f;
    private long lastTickMs = 0;

    public ImuParallaxTracker(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.sm = (SensorManager) this.ctx.getSystemService(Context.SENSOR_SERVICE);
        Sensor grv = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
        this.rotSensor = (grv != null) ? grv : sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
    }

    public void setDisplay(Display display) {
        this.boundDisplay = display;
    }

    public synchronized void setMotionMode(String mode) {
        this.motionMode = (mode != null) ? mode : SpatialConfig.MOTION_TILT;
    }

    public synchronized void start() {
        if (running) return;
        running = true;
        hasRef = false;
        lastSensorNs = 0;
        omegaSmooth = 0f;
        stillSec = 0f;
        imuX = 0f;
        imuY = 0f;
        outX = 0f;
        outY = 0f;
        startMs = SystemClock.uptimeMillis();
        lastTickMs = startMs;
        if (rotSensor != null) {
            sm.registerListener(this, rotSensor, SensorManager.SENSOR_DELAY_GAME);
        }
    }

    public synchronized void stop() {
        if (!running) return;
        running = false;
        sm.unregisterListener(this);
    }

    public synchronized void recenter() {
        System.arraycopy(qCur, 0, qRef, 0, 4);
        hasRef = true;
        stillSec = 0f;
        imuX = 0f;
        imuY = 0f;
    }

    public synchronized void setHomeScrollOffset(float xOffset) {
        scrollOffsetX = (xOffset - 0.5f) * 0.72f;
    }

    public synchronized void setTouchPeek(boolean active, float nx, float ny) {
        touchActive = active;
        if (active) {
            touchX = Math.max(-1.15f, Math.min(1.15f, nx));
            touchY = Math.max(-1.15f, Math.min(1.15f, ny));
        }
    }

    public synchronized void sampleEye(float[] outXY) {
        long now = SystemClock.uptimeMillis();
        float dt = Math.min(0.05f, Math.max(0.001f, (now - lastTickMs) / 1000f));
        lastTickMs = now;

        float targetX, targetY;
        if (touchActive) {
            targetX = touchX;
            targetY = touchY;
        } else if (SpatialConfig.MOTION_BREATHE.equals(motionMode)) {
            double t = now * 0.001;
            targetX = (float) (0.78 * Math.sin(t * 0.58) + 0.14 * Math.sin(t * 1.16)) + imuX * 0.45f;
            targetY = (float) (0.48 * Math.cos(t * 0.44)) + imuY * 0.45f;
        } else {
            targetX = imuX + scrollOffsetX;
            targetY = imuY;
        }

        targetX = Math.max(-1.15f, Math.min(1.15f, targetX));
        targetY = Math.max(-1.15f, Math.min(1.15f, targetY));

        float rate = touchActive ? 18.0f : 13.0f;
        float alpha = 1f - (float) Math.exp(-dt * rate);
        outX += (targetX - outX) * alpha;
        outY += (targetY - outY) * alpha;

        outXY[0] = outX;
        outXY[1] = outY;
    }

    @Override
    public synchronized void onSensorChanged(SensorEvent event) {
        if (!running) return;
        float[] v = event.values;
        float qx = v[0], qy = v[1], qz = v[2];
        float qw = (v.length >= 4) ? v[3] : (float) Math.sqrt(Math.max(0f, 1f - qx * qx - qy * qy - qz * qz));
        float norm = (float) Math.sqrt(qx * qx + qy * qy + qz * qz + qw * qw);
        if (norm < 1e-5f) return;
        qx /= norm; qy /= norm; qz /= norm; qw /= norm;
        qCur[0] = qx; qCur[1] = qy; qCur[2] = qz; qCur[3] = qw;

        if (!hasRef) {
            System.arraycopy(qCur, 0, qRef, 0, 4);
            System.arraycopy(qCur, 0, qPrev, 0, 4);
            hasRef = true;
            lastSensorNs = event.timestamp;
            return;
        }

        float dt = (lastSensorNs > 0) ? Math.min(0.1f, Math.max(0.001f, (event.timestamp - lastSensorNs) * 1e-9f)) : 0.01f;
        lastSensorNs = event.timestamp;

        // Instantaneous angular speed omega (rad/s) to distinguish active parallax tilt from posture hold/reorientation
        float stepDot = Math.abs(qPrev[0] * qx + qPrev[1] * qy + qPrev[2] * qz + qPrev[3] * qw);
        float stepAng = 2f * (float) Math.acos(Math.min(1f, stepDot));
        float omegaInst = stepAng / dt;
        float wAlpha = 1f - (float) Math.exp(-dt * 12.0f);
        omegaSmooth += (omegaInst - omegaSmooth) * wAlpha;
        System.arraycopy(qCur, 0, qPrev, 0, 4);

        if (omegaSmooth < 0.14f) {
            stillSec = Math.min(10f, stillSec + dt);
        } else {
            stillSec = 0f;
        }

        // Relative quaternion qRel = conj(qRef) * qCur
        float rx = -qRef[0], ry = -qRef[1], rz = -qRef[2], rw = qRef[3];
        float dx = rw * qx + rx * qw + ry * qz - rz * qy;
        float dy = rw * qy - rx * qz + ry * qw + rz * qx;
        float dz = rw * qz + rx * qy - ry * qx + rz * qw;
        float dw = rw * qw - rx * qx - ry * qy - rz * qz;
        if (dw < 0f) { dx = -dx; dy = -dy; dz = -dz; dw = -dw; }

        // Soft posture leash: if the user lifts/rotates the phone > ~22 deg (e.g. flat desk -> vertical hand),
        // pull qRef smoothly along behind qCur so the new viewing posture becomes the natural center immediately.
        float totalAng = 2f * (float) Math.acos(Math.min(1f, dw));
        final float maxLeashRad = 0.38f; // ~22 deg max lag behind current holding angle
        if (totalAng > maxLeashRad) {
            float pullFrac = 1f - (maxLeashRad / totalAng);
            slerpRefTowardCur(pullFrac);
            // Recompute qRel after leash pull
            rx = -qRef[0]; ry = -qRef[1]; rz = -qRef[2]; rw = qRef[3];
            dx = rw * qx + rx * qw + ry * qz - rz * qy;
            dy = rw * qy - rx * qz + ry * qw + rz * qx;
            dz = rw * qz + rx * qy - ry * qx + rz * qw;
            dw = rw * qw - rx * qx - ry * qy - rz * qz;
            if (dw < 0f) { dx = -dx; dy = -dy; dz = -dz; dw = -dw; }
        }

        float angX = 2f * dx;
        float angY = 2f * dy;

        int rot = getDisplayRotation();
        boolean isBackCover = isBackCoverDisplay();
        float sx, sy;
        if (isBackCover) {
            // Back-facing clamshell cover screen (e.g. Z Flip5 Display 1) faces -Z relative to IMU.
            // Flip horizontal axis vs front screen so tilting left/right yields true window-into-world parallax.
            switch (rot) {
                case Surface.ROTATION_90:  sx = angX;  sy = -angY; break;
                case Surface.ROTATION_180: sx = -angY; sy = -angX; break;
                case Surface.ROTATION_270: sx = -angX; sy = angY;  break;
                default:                   sx = -angY; sy = -angX; break;
            }
        } else {
            switch (rot) {
                case Surface.ROTATION_90:  sx = -angX; sy = -angY; break;
                case Surface.ROTATION_180: sx = -angY; sy = angX;  break;
                case Surface.ROTATION_270: sx = angX;  sy = angY;  break;
                default:                   sx = angY;  sy = -angX; break;
            }
        }

        float maxRad = 0.175f; // ~10 deg crisp wrist tilt for full dramatic 3D sweep
        imuX = (float) Math.tanh((sx / maxRad) * 0.95f) * 1.15f;
        imuY = (float) Math.tanh((sy / maxRad) * 0.95f) * 1.15f;

        // Smart posture-aware recentering:
        // 1) Wake-up pickup grace (first 0.6s while phone is being lifted): track rapidly (tau = 0.25s)
        // 2) Held steady at ANY angle (vertical, 45 deg, flat, in bed) for > 0.6s: recenter smoothly (tau = 1.5s)
        // 3) Actively tilting/playing with 3D parallax: keep reference rock-solid (tau = 16.0s)
        long elapsedMs = SystemClock.uptimeMillis() - startMs;
        float tau;
        if (elapsedMs < 600L && omegaSmooth > 0.30f) {
            tau = 0.25f;
        } else if (stillSec > 0.60f) {
            tau = 1.50f;
        } else {
            tau = 16.0f;
        }
        float recAlpha = 1f - (float) Math.exp(-dt / tau);
        slerpRefTowardCur(recAlpha);
    }

    private void slerpRefTowardCur(float t) {
        float dot = qRef[0] * qCur[0] + qRef[1] * qCur[1] + qRef[2] * qCur[2] + qRef[3] * qCur[3];
        float sign = dot < 0f ? -1f : 1f;
        for (int i = 0; i < 4; i++) {
            qRef[i] = qRef[i] * (1f - t) + (sign * qCur[i]) * t;
        }
        float rn = (float) Math.sqrt(qRef[0] * qRef[0] + qRef[1] * qRef[1] + qRef[2] * qRef[2] + qRef[3] * qRef[3]);
        if (rn > 1e-5f) {
            for (int i = 0; i < 4; i++) qRef[i] /= rn;
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private boolean isBackCoverDisplay() {
        Display d = boundDisplay;
        return d != null && d.getDisplayId() != Display.DEFAULT_DISPLAY;
    }

    private int getDisplayRotation() {
        try {
            Display d = boundDisplay;
            if (d != null) return d.getRotation();
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) {
                Display def = wm.getDefaultDisplay();
                if (def != null) return def.getRotation();
            }
        } catch (Throwable ignored) {}
        return Surface.ROTATION_0;
    }
}
