package com.kgf.remote;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

/**
 * Trackpad do mouse flutuante.
 *
 * - 1 dedo arrastando: move o ponteiro do desktop
 * - 1 toque: clique esquerdo
 * - toque longo: clique direito
 * - 2 dedos arrastando: rolagem
 * - 2 dedos toque rápido: clique direito
 */
public class MousePadView extends View {

    public interface Actions {
        void move(int dx, int dy);

        void click(int button);

        void scroll(int direction);
    }

    private static final int LONG_PRESS_MS = 650;
    private static final int TWO_FINGER_TAP_MS = 340;
    private static final float SCROLL_STEP_DP = 11f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float density;
    private final float scaled;
    private final int touchSlop;
    private final float scrollStep;

    private Actions actions;
    private float sensitivity = 3f;
    private boolean online = true;
    private boolean pressed;

    private float downX;
    private float downY;
    private float lastX;
    private float lastY;
    private long downAt;
    private boolean moved;
    private boolean longFired;

    private boolean twoFingers;
    private long twoFingerAt;
    private float twoFingerLastY;
    private float twoFingerTravel;
    private float scrollAcc;
    private boolean twoFingerClicked;

    private long flashUntil;

    private final Runnable longPress = new Runnable() {
        @Override
        public void run() {
            if (!pressed || moved || twoFingers || longFired) return;
            longFired = true;
            flash(220);
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            if (actions != null) actions.click(3);
        }
    };

    public MousePadView(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        scaled = getResources().getDisplayMetrics().scaledDensity;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        scrollStep = dp(SCROLL_STEP_DP);
        setFocusable(false);
        setClickable(true);
    }

    public void setActions(Actions actions) {
        this.actions = actions;
    }

    public void setSensitivity(float sensitivity) {
        this.sensitivity = Math.max(0.4f, Math.min(12f, sensitivity));
    }

    public void setOnline(boolean online) {
        if (this.online == online) return;
        this.online = online;
        invalidate();
    }

    private float dp(float value) {
        return value * density;
    }

    private float sp(float value) {
        return value * scaled;
    }

    private void flash(long ms) {
        flashUntil = SystemClock.uptimeMillis() + ms;
        invalidate();
        postInvalidateDelayed(ms + 30);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        long now = SystemClock.uptimeMillis();
        boolean lit = now < flashUntil;
        boolean active = online;

        rect.set(1.5f, 1.5f, w - 1.5f, h - 1.5f);

        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(0, 0, 0, h,
                new int[]{0xFF0B1D14, 0xFF04100A}, null, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(rect, dp(12), dp(12), paint);
        paint.setShader(null);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1));
        paint.setColor(active ? 0x6639FF8B : 0x44FF5B6E);
        canvas.drawRoundRect(rect, dp(12), dp(12), paint);

        canvas.save();
        canvas.clipRect(rect);
        paint.setStrokeWidth(1f);
        paint.setColor(0x0F39FF8B);
        float step = dp(15);
        for (float x = step; x < w; x += step) {
            canvas.drawLine(x, 0, x, h, paint);
        }
        for (float y = step; y < h; y += step) {
            canvas.drawLine(0, y, w, y, paint);
        }

        // MIRA / CURSOR CENTRAL
        float cx = w / 2f;
        float cy = h / 2f - dp(3);
        int accent = active ? 0xFF39FF8B : 0xFFFF5B6E;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.2f));
        paint.setColor(lit ? 0xCCFFFFFF : (active ? 0x8839FF8B : 0x66FF5B6E));
        canvas.drawCircle(cx, cy, dp(lit ? 16 : 13), paint);
        paint.setStrokeWidth(dp(1.4f));
        canvas.drawLine(cx - dp(24), cy, cx - dp(6), cy, paint);
        canvas.drawLine(cx + dp(6), cy, cx + dp(24), cy, paint);
        canvas.drawLine(cx, cy - dp(24), cx, cy - dp(6), paint);
        canvas.drawLine(cx, cy + dp(6), cx, cy + dp(24), paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(lit ? 0xFFFFFFFF : accent);
        canvas.drawCircle(cx, cy, dp(lit ? 3.4f : 2.4f), paint);

        // SETINHA DE MOUSE
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(active ? 0xCCB6FFD4 : 0x88FFB3BD);
        float mx = cx + dp(31);
        float my = cy + dp(7);
        android.graphics.Path cursor = new android.graphics.Path();
        cursor.moveTo(mx, my);
        cursor.lineTo(mx, my + dp(16));
        cursor.lineTo(mx + dp(4.4f), my + dp(12));
        cursor.lineTo(mx + dp(7.5f), my + dp(18));
        cursor.lineTo(mx + dp(10), my + dp(16.5f));
        cursor.lineTo(mx + dp(6.8f), my + dp(10.7f));
        cursor.lineTo(mx + dp(12), my + dp(10.7f));
        cursor.close();
        canvas.drawPath(cursor, paint);

        // STATUS
        textPaint.setTypeface(android.graphics.Typeface.create(
                android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD));
        textPaint.setTextSize(sp(7.5f));
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setColor(active ? 0xFF6DFFAB : 0xFFFF8A99);
        canvas.drawText(active ? "● ONLINE" : "● OFFLINE", dp(8), dp(13), textPaint);

        textPaint.setTextAlign(Paint.Align.RIGHT);
        textPaint.setColor(0x889FC7AC);
        textPaint.setTextSize(sp(7f));
        canvas.drawText("KGF REMOTE", w - dp(8), dp(13), textPaint);

        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(sp(7.2f));
        textPaint.setColor(0x889FC7AC);
        canvas.drawText("ARRASTE • TOQUE = CLIQUE • 2 DEDOS = ROLAR",
                w / 2f, h - dp(7), textPaint);
        canvas.restore();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = event.getX();
                downY = lastY = event.getY();
                downAt = SystemClock.uptimeMillis();
                moved = false;
                longFired = false;
                twoFingers = false;
                twoFingerClicked = false;
                scrollAcc = 0;
                pressed = true;
                flash(120);
                removeCallbacks(longPress);
                postDelayed(longPress, LONG_PRESS_MS);
                return true;

            case MotionEvent.ACTION_POINTER_DOWN:
                if (event.getPointerCount() >= 2) {
                    twoFingers = true;
                    twoFingerAt = SystemClock.uptimeMillis();
                    twoFingerLastY = averageY(event);
                    twoFingerTravel = 0;
                    twoFingerClicked = false;
                    scrollAcc = 0;
                    removeCallbacks(longPress);
                    flash(150);
                }
                return true;

            case MotionEvent.ACTION_MOVE:
                if (twoFingers && event.getPointerCount() >= 2) {
                    float y = averageY(event);
                    float d = y - twoFingerLastY;
                    twoFingerLastY = y;
                    twoFingerTravel += Math.abs(d);
                    scrollAcc += d;
                    while (scrollAcc > scrollStep) {
                        if (actions != null) actions.scroll(1);
                        scrollAcc -= scrollStep;
                    }
                    while (scrollAcc < -scrollStep) {
                        if (actions != null) actions.scroll(-1);
                        scrollAcc += scrollStep;
                    }
                    return true;
                }
                float x = event.getX();
                float y = event.getY();
                float dx = x - lastX;
                float dy = y - lastY;
                lastX = x;
                lastY = y;
                if (Math.abs(x - downX) + Math.abs(y - downY) > touchSlop) {
                    moved = true;
                    removeCallbacks(longPress);
                }
                if (moved) emitMove(dx, dy);
                return true;

            case MotionEvent.ACTION_POINTER_UP:
                if (twoFingers && event.getPointerCount() == 2) {
                    long held = SystemClock.uptimeMillis() - twoFingerAt;
                    if (held < TWO_FINGER_TAP_MS && twoFingerTravel < dp(10) && !twoFingerClicked) {
                        twoFingerClicked = true;
                        flash(180);
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                        if (actions != null) actions.click(3);
                    }
                    twoFingers = false;
                    moved = true;
                    scrollAcc = 0;
                    int idx = event.getActionIndex() == 0 ? 1 : 0;
                    lastX = event.getX(idx);
                    lastY = event.getY(idx);
                }
                return true;

            case MotionEvent.ACTION_UP:
                removeCallbacks(longPress);
                pressed = false;
                if (twoFingers) {
                    long held = SystemClock.uptimeMillis() - twoFingerAt;
                    if (held < TWO_FINGER_TAP_MS && twoFingerTravel < dp(10) && !twoFingerClicked) {
                        twoFingerClicked = true;
                        flash(180);
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                        if (actions != null) actions.click(3);
                    }
                } else if (!moved && !longFired) {
                    flash(160);
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    if (actions != null) actions.click(1);
                }
                twoFingers = false;
                twoFingerClicked = false;
                moved = false;
                longFired = false;
                invalidate();
                return true;

            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(longPress);
                pressed = false;
                twoFingers = false;
                twoFingerClicked = false;
                moved = false;
                longFired = false;
                invalidate();
                return true;
        }
        return super.onTouchEvent(event);
    }

    private float averageY(MotionEvent event) {
        int count = event.getPointerCount();
        float sum = 0f;
        for (int i = 0; i < count; i++) sum += event.getY(i);
        return count > 0 ? sum / count : event.getY();
    }

    private float accX;
    private float accY;

    private void emitMove(float dx, float dy) {
        accX += dx * sensitivity;
        accY += dy * sensitivity;
        int ix = (int) accX;
        int iy = (int) accY;
        if (ix == 0 && iy == 0) return;
        accX -= ix;
        accY -= iy;
        if (actions != null) actions.move(ix, iy);
    }
}
