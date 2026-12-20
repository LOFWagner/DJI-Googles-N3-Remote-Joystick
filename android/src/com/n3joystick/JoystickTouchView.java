package com.n3joystick;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;

/**
 * Full-area eyes-free virtual 5D joystick:
 * - Touch anywhere to anchor the stick center under your thumb.
 * - Pull Up / Down / Left / Right past the deadzone to step in that direction
 *   (repeats smoothly while held, or return to center / lift to stop).
 * - Quick tap without pulling = OK (5D Center press).
 * - Two-finger tap anywhere = Back.
 */
public final class JoystickTouchView extends View {

    public interface Callback {
        void onDirection(String dir, boolean isRepeat);
        void onOkTap();
        void onBackTap();
    }

    private static final long REPEAT_INITIAL_MS = 360L;
    private static final long REPEAT_INTERVAL_MS = 165L;

    private final Callback callback;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final float density;
    private final float deadzonePx;
    private final float releaseZonePx;
    private final float maxRadiusPx;

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint activeRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint puckPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private boolean touching = false;
    private boolean draggedPastDeadzone = false;
    private boolean twoFingerGesture = false;
    private int activePointerId = -1;
    private float anchorX, anchorY;
    private float curX, curY;
    private String activeDir = null;
    private String flashLabel = "";
    private long flashUntil = 0L;

    private final Runnable repeatRunnable = new Runnable() {
        @Override
        public void run() {
            if (touching && activeDir != null) {
                callback.onDirection(activeDir, true);
                flash(activeDir);
                handler.postDelayed(this, REPEAT_INTERVAL_MS);
            }
        }
    };

    private final Runnable clearFlashRunnable = this::invalidate;

    public JoystickTouchView(Context context, Callback callback) {
        super(context);
        this.callback = callback;
        this.density = context.getResources().getDisplayMetrics().density;
        this.deadzonePx = 56f * density;
        this.releaseZonePx = 36f * density;
        this.maxRadiusPx = 115f * density;

        bgPaint.setColor(0xFF141820);

        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(2.5f * density);
        ringPaint.setColor(0xFF2D3646);

        activeRingPaint.setStyle(Paint.Style.STROKE);
        activeRingPaint.setStrokeWidth(3.5f * density);
        activeRingPaint.setColor(0xFF4C8DF6);

        puckPaint.setStyle(Paint.Style.FILL);
        puckPaint.setColor(0xFF4C8DF6);

        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(2f * density);
        linePaint.setColor(0xFF232A36);

        textPaint.setColor(0xFFEEF1F6);
        textPaint.setTextSize(28f * density);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setFakeBoldText(true);

        hintPaint.setColor(0xFF7B8698);
        hintPaint.setTextSize(14f * density);
        hintPaint.setTextAlign(Paint.Align.CENTER);
    }

    private void flash(String label) {
        flashLabel = label;
        flashUntil = System.currentTimeMillis() + 350L;
        handler.removeCallbacks(clearFlashRunnable);
        handler.postDelayed(clearFlashRunnable, 360L);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float cx = w * 0.5f;
        float cy = h * 0.5f;

        canvas.drawRect(0, 0, w, h, bgPaint);

        // Subtle static guide lines
        canvas.drawLine(cx, h * 0.12f, cx, h * 0.88f, linePaint);
        canvas.drawLine(w * 0.12f, cy, w * 0.88f, cy, linePaint);
        canvas.drawCircle(cx, cy, maxRadiusPx, ringPaint);

        // Idle hints
        canvas.drawText("▲  UP", cx, cy - maxRadiusPx - 18f * density, hintPaint);
        canvas.drawText("▼  DOWN", cx, cy + maxRadiusPx + 30f * density, hintPaint);
        canvas.drawText("◀", cx - maxRadiusPx - 26f * density, cy + 5f * density, hintPaint);
        canvas.drawText("▶", cx + maxRadiusPx + 26f * density, cy + 5f * density, hintPaint);

        if (touching && !twoFingerGesture) {
            // Draw dynamic joystick anchored where the thumb landed
            canvas.drawCircle(anchorX, anchorY, maxRadiusPx, activeDir != null ? activeRingPaint : ringPaint);
            canvas.drawCircle(anchorX, anchorY, deadzonePx, linePaint);

            float dx = curX - anchorX;
            float dy = curY - anchorY;
            float dist = (float) Math.hypot(dx, dy);
            float clamped = Math.min(dist, maxRadiusPx);
            float px = dist > 0.001f ? anchorX + (dx / dist) * clamped : anchorX;
            float py = dist > 0.001f ? anchorY + (dy / dist) * clamped : anchorY;

            puckPaint.setColor(activeDir != null ? 0xFF4C8DF6 : 0xFF394860);
            canvas.drawCircle(px, py, 30f * density, puckPaint);
        }

        if (System.currentTimeMillis() < flashUntil && !flashLabel.isEmpty()) {
            canvas.drawText(flashLabel, cx, 52f * density, textPaint);
        } else if (!touching) {
            canvas.drawText("PULL TO MOVE  ·  TAP FOR OK", cx, cy + 5f * density, hintPaint);
            canvas.drawText("2-finger tap = Back  ·  Vol+ = OK  ·  Vol- = Back", cx, h - 22f * density, hintPaint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();

        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                activePointerId = event.getPointerId(0);
                anchorX = curX = event.getX();
                anchorY = curY = event.getY();
                touching = true;
                draggedPastDeadzone = false;
                twoFingerGesture = false;
                activeDir = null;
                handler.removeCallbacks(repeatRunnable);
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_POINTER_DOWN: {
                if (event.getPointerCount() == 2 && !draggedPastDeadzone) {
                    twoFingerGesture = true;
                    handler.removeCallbacks(repeatRunnable);
                    activeDir = null;
                    invalidate();
                }
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (!touching || twoFingerGesture) {
                    return true;
                }
                int idx = event.findPointerIndex(activePointerId);
                if (idx < 0) return true;
                curX = event.getX(idx);
                curY = event.getY(idx);
                updateDrag();
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                handler.removeCallbacks(repeatRunnable);
                if (action == MotionEvent.ACTION_UP) {
                    if (twoFingerGesture) {
                        callback.onBackTap();
                        flash("BACK");
                    } else if (!draggedPastDeadzone) {
                        callback.onOkTap();
                        flash("OK");
                    }
                }
                touching = false;
                activeDir = null;
                twoFingerGesture = false;
                activePointerId = -1;
                invalidate();
                return true;
            }
            default:
                return super.onTouchEvent(event);
        }
    }

    private void updateDrag() {
        float dx = curX - anchorX;
        float dy = curY - anchorY;
        float dist = (float) Math.hypot(dx, dy);

        if (activeDir != null && dist < releaseZonePx) {
            activeDir = null;
            handler.removeCallbacks(repeatRunnable);
            return;
        }

        if (dist >= deadzonePx) {
            String dir;
            if (Math.abs(dx) > Math.abs(dy)) {
                dir = dx > 0 ? "RIGHT" : "LEFT";
            } else {
                dir = dy > 0 ? "DOWN" : "UP";
            }
            if (!dir.equals(activeDir)) {
                activeDir = dir;
                draggedPastDeadzone = true;
                handler.removeCallbacks(repeatRunnable);
                callback.onDirection(dir, false);
                flash(dir);
                handler.postDelayed(repeatRunnable, REPEAT_INITIAL_MS);
            }
        }
    }
}
