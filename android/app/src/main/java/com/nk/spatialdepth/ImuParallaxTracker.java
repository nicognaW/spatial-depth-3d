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

    private boolean running = false;
    private String motionMode = SpatialConfig.MOTION_TILT;

    private final float[] qRef = {0, 0, 0, 1};
    private final float[] qCur = {0, 0, 0, 1};
    private boolean hasRef = false;
    private long lastSensorNs = 0;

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

    public synchronized void setMotionMode(String mode) {
        this.motionMode = (mode != null) ? mode : SpatialConfig.MOTION_TILT;
    }

    public synchronized void start() {
        if (running) return;
        running = true;
        hasRef = false;
        lastSensorNs = 0;
        lastTickMs = SystemClock.uptimeMillis();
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
            hasRef = true;
            lastSensorNs = event.timestamp;
            return;
        }

        float dt = (lastSensorNs > 0) ? Math.min(0.1f, (event.timestamp - lastSensorNs) * 1e-9f) : 0.01f;
        lastSensorNs = event.timestamp;

        // Relative quaternion qRel = conj(qRef) * qCur
        float rx = -qRef[0], ry = -qRef[1], rz = -qRef[2], rw = qRef[3];
        float dx = rw * qx + rx * qw + ry * qz - rz * qy;
        float dy = rw * qy - rx * qz + ry * qw + rz * qx;
        float dz = rw * qz + rx * qy - ry * qx + rz * qw;
        float dw = rw * qw - rx * qx - ry * qy - rz * qz;
        if (dw < 0f) { dx = -dx; dy = -dy; dz = -dz; dw = -dw; }

        float angX = 2f * dx;
        float angY = 2f * dy;

        int rot = getDisplayRotation();
        float sx, sy;
        switch (rot) {
            case Surface.ROTATION_90:  sx = -angX; sy = -angY; break;
            case Surface.ROTATION_180: sx = -angY; sy = angX;  break;
            case Surface.ROTATION_270: sx = angX;  sy = angY;  break;
            default:                   sx = angY;  sy = -angX; break;
        }

        float maxRad = 0.21f; // ~12 deg gentle wrist tilt for full dramatic 3D sweep
        imuX = (float) Math.tanh((sx / maxRad) * 0.95f) * 1.15f;
        imuY = (float) Math.tanh((sy / maxRad) * 0.95f) * 1.15f;

        // Gentle posture adaptation (tau = 8.0s)
        float recAlpha = 1f - (float) Math.exp(-dt / 8.0f);
        float dot = qRef[0] * qCur[0] + qRef[1] * qCur[1] + qRef[2] * qCur[2] + qRef[3] * qCur[3];
        float sign = dot < 0f ? -1f : 1f;
        for (int i = 0; i < 4; i++) {
            qRef[i] = qRef[i] * (1f - recAlpha) + (sign * qCur[i]) * recAlpha;
        }
        float rn = (float) Math.sqrt(qRef[0] * qRef[0] + qRef[1] * qRef[1] + qRef[2] * qRef[2] + qRef[3] * qRef[3]);
        if (rn > 1e-5f) {
            for (int i = 0; i < 4; i++) qRef[i] /= rn;
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private int getDisplayRotation() {
        try {
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) {
                Display d = wm.getDefaultDisplay();
                if (d != null) return d.getRotation();
            }
        } catch (Throwable ignored) {}
        return Surface.ROTATION_0;
    }
}
