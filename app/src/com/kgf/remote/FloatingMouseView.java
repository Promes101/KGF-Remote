package com.kgf.remote;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import java.util.Random;

/**
 * Rato verde flutuante do KGF Remote.
 *
 * Diferente de um painel fixo, ele é um bichinho pequeno que pode ser arrastado
 * para qualquer canto da tela — igual aos pets do KGF Pet:
 *
 * - 1 dedo arrastando: move o ponteiro do desktop e o rato acompanha o dedo
 * - 1 toque: clique esquerdo
 * - toque longo: clique direito
 * - 2 dedos arrastando: rolagem
 * - 2 dedos, toque rápido: clique direito
 *
 * Se estiver sem conexão, um toque mostra o último erro no app.
 */
public class FloatingMouseView extends View {

    public interface Actions {
        void move(int dx, int dy);

        void click(int button);

        void scroll(int direction);

        void dragWindow(float dx, float dy);

        void endDrag();

        void offlineTap();
    }

    private static final int LONG_PRESS_MS = 480;
    private static final int TWO_FINGER_TAP_MS = 340;
    private static final float SCROLL_STEP_DP = 13f;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF oval = new RectF();
    private final Random random = new Random();
    private final float density;
    private final int touchSlop;
    private final float scrollStep;

    private Actions actions;
    private float sensitivity = 3f;

    private boolean online;
    private boolean error;
    private boolean pressed;
    private boolean dragging;
    private boolean moved;
    private boolean longFired;
    private boolean twoFingers;
    private boolean twoTapped;
    private boolean ignoreUntilUp;

    private float downX;
    private float downY;
    private float lastX;
    private float lastY;
    private float twoY;
    private float twoTravel;
    private long downAt;
    private long twoAt;
    private float scrollAcc;
    private float moveAccX;
    private float moveAccY;
    private long flashUntil;
    private long blinkUntil;

    private final Runnable longPress = new Runnable() {
        @Override
        public void run() {
            if (!pressed || moved || twoFingers || longFired) return;
            longFired = true;
            flash(200);
            haptic(HapticFeedbackConstants.LONG_PRESS);
            if (actions != null) actions.click(3);
        }
    };

    private final Runnable blink = new Runnable() {
        @Override
        public void run() {
            blinkUntil = SystemClock.uptimeMillis() + 110;
            invalidate();
            postDelayed(this, 2300 + random.nextInt(2600));
        }
    };

    public FloatingMouseView(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        scrollStep = dp(SCROLL_STEP_DP);
        setClickable(true);
        setFocusable(false);
        setContentDescription("Mouse flutuante do KGF Remote");
    }

    public void setActions(Actions actions) {
        this.actions = actions;
    }

    public void setSensitivity(float sensitivity) {
        this.sensitivity = Math.max(0.4f, Math.min(12f, sensitivity));
    }

    /** "connected", "connecting", "retry", "error", "off"… */
    public void setState(String state) {
        boolean nextOnline = "connected".equals(state);
        boolean nextError = "error".equals(state) || "off".equals(state);
        if (nextOnline == online && nextError == error) {
            invalidate();
            return;
        }
        online = nextOnline;
        error = nextError;
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        postDelayed(blink, 1600 + random.nextInt(1200));
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(blink);
        removeCallbacks(longPress);
        super.onDetachedFromWindow();
    }

    private float dp(float value) {
        return value * density;
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private void flash(long ms) {
        flashUntil = SystemClock.uptimeMillis() + ms;
        invalidate();
        postInvalidateDelayed(ms + 40);
    }

    private void haptic(int kind) {
        try {
            performHapticFeedback(kind);
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------- desenho

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float cx = w / 2f;
        float cy = h / 2f;
        float k = Math.min(w, h) / dp(112f);
        if (k <= 0f) return;

        long now = SystemClock.uptimeMillis();
        int accent = error ? 0xFFFF5B6E : (online ? 0xFF39FF8B : 0xFFFFD166);
        boolean lit = now < flashUntil;
        boolean blinking = now < blinkUntil;

        canvas.save();
        canvas.scale(k, k, cx, cy);
        if (pressed) canvas.scale(0.965f, 0.965f, cx, cy);

        // aura
        p.setStyle(Paint.Style.FILL);
        p.setShader(new RadialGradient(cx, cy + dp(2), dp(48),
                new int[]{withAlpha(accent, 0x3A), withAlpha(accent, 0x10), 0x00000000},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy + dp(2), dp(48), p);
        p.setShader(null);

        // rabo
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(dp(2.8f));
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(0xFF2BD574);
        path.reset();
        path.moveTo(cx + dp(15), cy + dp(21));
        path.cubicTo(cx + dp(34), cy + dp(19),
                cx + dp(40), cy + dp(32), cx + dp(29), cy + dp(41));
        canvas.drawPath(path, p);

        // corpo
        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(0, cy - dp(2), 0, cy + dp(35),
                0xFF66FFAE, 0xFF0B5E36, Shader.TileMode.CLAMP));
        oval.set(cx - dp(21), cy - dp(1), cx + dp(21), cy + dp(35));
        canvas.drawOval(oval, p);
        p.setShader(null);

        p.setColor(0x2EDFFFEA);
        oval.set(cx - dp(12), cy + dp(8), cx + dp(12), cy + dp(30));
        canvas.drawOval(oval, p);

        // orelhas
        p.setColor(0xFF1FAE63);
        canvas.drawCircle(cx - dp(15), cy - dp(26), dp(9.5f), p);
        canvas.drawCircle(cx + dp(15), cy - dp(26), dp(9.5f), p);
        p.setColor(0xFFFF9DB8);
        canvas.drawCircle(cx - dp(15), cy - dp(26), dp(4.8f), p);
        canvas.drawCircle(cx + dp(15), cy - dp(26), dp(4.8f), p);

        // cabeça
        p.setShader(new LinearGradient(cx, cy - dp(28), cx, cy + dp(9),
                0xFF9BFFD0, 0xFF128C4C, Shader.TileMode.CLAMP));
        oval.set(cx - dp(18.5f), cy - dp(28.5f), cx + dp(18.5f), cy + dp(8.5f));
        canvas.drawOval(oval, p);
        p.setShader(null);

        // olhos
        float eyeY = cy - dp(12);
        p.setColor(0xFF061A10);
        if (blinking) {
            oval.set(cx - dp(9.6f), eyeY - dp(1), cx - dp(4.4f), eyeY + dp(1));
            canvas.drawOval(oval, p);
            oval.set(cx + dp(4.4f), eyeY - dp(1), cx + dp(9.6f), eyeY + dp(1));
            canvas.drawOval(oval, p);
        } else {
            canvas.drawCircle(cx - dp(7), eyeY, dp(2.8f), p);
            canvas.drawCircle(cx + dp(7), eyeY, dp(2.8f), p);
            p.setColor(0xFFFFFFFF);
            canvas.drawCircle(cx - dp(6.2f), eyeY - dp(0.9f), dp(1f), p);
            canvas.drawCircle(cx + dp(7.8f), eyeY - dp(0.9f), dp(1f), p);
        }

        // focinho
        p.setColor(0xFFFF8FB0);
        canvas.drawCircle(cx, cy - dp(3.5f), dp(2.4f), p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(dp(1f));
        p.setColor(0xFF0A3D25);
        path.reset();
        path.moveTo(cx, cy - dp(1.2f));
        path.lineTo(cx, cy + dp(1.5f));
        path.moveTo(cx, cy + dp(1.5f));
        path.quadTo(cx - dp(3), cy + dp(3.6f), cx - dp(5.2f), cy + dp(2.1f));
        path.moveTo(cx, cy + dp(1.5f));
        path.quadTo(cx + dp(3), cy + dp(3.6f), cx + dp(5.2f), cy + dp(2.1f));
        canvas.drawPath(path, p);

        // bigodes
        p.setColor(0x99E8FFF2);
        p.setStrokeWidth(dp(1f));
        for (int i = -1; i <= 1; i++) {
            float y = cy - dp(3) + dp(i * 2.4f);
            canvas.drawLine(cx - dp(10), y, cx - dp(26), y + dp(i * 2.2f), p);
            canvas.drawLine(cx + dp(10), y, cx + dp(26), y + dp(i * 2.2f), p);
        }

        // setinha de cursor
        float ax = cx + dp(23);
        float ay = cy + dp(19);
        path.reset();
        path.moveTo(ax, ay);
        path.lineTo(ax, ay + dp(13));
        path.lineTo(ax + dp(3.3f), ay + dp(9.6f));
        path.lineTo(ax + dp(5.8f), ay + dp(14.8f));
        path.lineTo(ax + dp(7.8f), ay + dp(13.8f));
        path.lineTo(ax + dp(5.3f), ay + dp(8.7f));
        path.lineTo(ax + dp(9.2f), ay + dp(8.7f));
        path.close();
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(dp(2.2f));
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(0xCC04130B);
        canvas.drawPath(path, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(lit ? 0xFFFFFFFF : 0xFFDFFFEA);
        canvas.drawPath(path, p);

        // bolinha de estado
        float sx = cx + dp(31);
        float sy = cy - dp(31);
        p.setStyle(Paint.Style.FILL);
        p.setColor(withAlpha(accent, 0x44));
        canvas.drawCircle(sx, sy, dp(8), p);
        p.setColor(accent);
        canvas.drawCircle(sx, sy, dp(4.4f), p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(dp(1.2f));
        p.setColor(0xCC04130B);
        canvas.drawCircle(sx, sy, dp(4.4f), p);

        // anel do toque
        if (lit) {
            float t = Math.max(0f, Math.min(1f, (flashUntil - now) / 240f));
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(1.4f));
            p.setColor(withAlpha(accent, (int) (0x66 * t)));
            canvas.drawCircle(cx, cy - dp(2), dp(26 + (1f - t) * 12), p);
        }

        canvas.restore();
    }

    // ------------------------------------------------------------- toque

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = event.getRawX();
                downY = lastY = event.getRawY();
                downAt = SystemClock.uptimeMillis();
                pressed = true;
                moved = false;
                longFired = false;
                dragging = false;
                twoFingers = false;
                twoTapped = false;
                ignoreUntilUp = false;
                scrollAcc = 0;
                moveAccX = 0;
                moveAccY = 0;
                flash(120);
                removeCallbacks(longPress);
                postDelayed(longPress, LONG_PRESS_MS);
                return true;

            case MotionEvent.ACTION_POINTER_DOWN:
                if (event.getPointerCount() >= 2) {
                    twoFingers = true;
                    dragging = false;
                    moved = true;
                    longFired = false;
                    twoTapped = false;
                    scrollAcc = 0;
                    twoY = averageY(event);
                    twoTravel = 0;
                    twoAt = SystemClock.uptimeMillis();
                    removeCallbacks(longPress);
                    flash(150);
                }
                return true;

            case MotionEvent.ACTION_MOVE:
                if (ignoreUntilUp) return true;
                if (twoFingers && event.getPointerCount() >= 2) {
                    float y = averageY(event);
                    float d = y - twoY;
                    twoY = y;
                    twoTravel += Math.abs(d);
                    scrollAcc += d;
                    while (scrollAcc >= scrollStep) {
                        if (actions != null) actions.scroll(1);
                        scrollAcc -= scrollStep;
                    }
                    while (scrollAcc <= -scrollStep) {
                        if (actions != null) actions.scroll(-1);
                        scrollAcc += scrollStep;
                    }
                    return true;
                }
                float rx = event.getRawX();
                float ry = event.getRawY();
                float dx = rx - lastX;
                float dy = ry - lastY;
                lastX = rx;
                lastY = ry;
                if (!moved && Math.abs(rx - downX) + Math.abs(ry - downY) > touchSlop) {
                    moved = true;
                    dragging = true;
                    removeCallbacks(longPress);
                    flash(140);
                }
                if (dragging && actions != null) {
                    actions.dragWindow(dx, dy);
                    emitMove(dx, dy);
                }
                return true;

            case MotionEvent.ACTION_POINTER_UP:
                if (twoFingers && event.getPointerCount() == 2) {
                    long held = SystemClock.uptimeMillis() - twoAt;
                    if (!twoTapped && held < TWO_FINGER_TAP_MS && twoTravel < dp(12)) {
                        twoTapped = true;
                        flash(180);
                        haptic(HapticFeedbackConstants.VIRTUAL_KEY);
                        if (actions != null) actions.click(3);
                    }
                    twoFingers = false;
                    ignoreUntilUp = true;
                    moved = true;
                    scrollAcc = 0;
                }
                return true;

            case MotionEvent.ACTION_UP:
                removeCallbacks(longPress);
                pressed = false;
                if (twoFingers) {
                    long held = SystemClock.uptimeMillis() - twoAt;
                    if (!twoTapped && held < TWO_FINGER_TAP_MS && twoTravel < dp(12)) {
                        twoTapped = true;
                        flash(180);
                        haptic(HapticFeedbackConstants.VIRTUAL_KEY);
                        if (actions != null) actions.click(3);
                    }
                } else if (!moved && !longFired && !ignoreUntilUp) {
                    if (online) {
                        flash(160);
                        haptic(HapticFeedbackConstants.VIRTUAL_KEY);
                        if (actions != null) actions.click(1);
                    } else if (actions != null) {
                        actions.offlineTap();
                    }
                }
                if (dragging && actions != null) actions.endDrag();
                twoFingers = false;
                twoTapped = false;
                ignoreUntilUp = false;
                moved = false;
                longFired = false;
                dragging = false;
                invalidate();
                return true;

            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(longPress);
                pressed = false;
                if (dragging && actions != null) actions.endDrag();
                twoFingers = false;
                twoTapped = false;
                ignoreUntilUp = false;
                moved = false;
                longFired = false;
                dragging = false;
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

    private void emitMove(float dx, float dy) {
        moveAccX += dx * sensitivity;
        moveAccY += dy * sensitivity;
        int ix = (int) moveAccX;
        int iy = (int) moveAccY;
        if (ix == 0 && iy == 0) return;
        moveAccX -= ix;
        moveAccY -= iy;
        if (actions != null) actions.move(ix, iy);
    }
}
