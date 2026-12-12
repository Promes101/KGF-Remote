package com.kgf.remote;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Mouse flutuante do KGF Remote.
 *
 * Mantém uma conexão própria com o receptor e mostra um trackpad sobreposto
 * aos outros aplicativos. Como roda em primeiro plano, continua funcionando
 * quando o usuário sai do app (Home, outro app, tela de recentes…).
 */
public class FloatingMouseService extends Service {

    public static final String ACTION_START = "com.kgf.remote.mouse.START";
    public static final String ACTION_STOP = "com.kgf.remote.mouse.STOP";
    public static final String ACTION_STATE = "com.kgf.remote.MOUSE_STATE";

    public static final String EXTRA_HOST = "host";
    public static final String EXTRA_PORT = "port";
    public static final String EXTRA_TOKEN = "token";
    public static final String EXTRA_SENS = "sens";

    private static final String PREFS = "kgf_mouse";
    private static final String CHANNEL = "kgf_mouse";
    private static final int NOTIF_ID = 431;
    private static final int PANEL_WIDTH_DP = 208;

    private final Handler main = new Handler(Looper.getMainLooper());

    private SharedPreferences prefs;
    private WindowManager wm;
    private View panel;
    private WindowManager.LayoutParams lp;
    private TextView statusView;
    private MousePadView padView;
    private MouseLink link;

    private boolean active;
    private boolean overlayAdded;
    private String host = "";
    private String token = "";
    private int port = 8765;
    private float sens = 3f;

    private Runnable retryRunnable;

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        createChannel();
        startForeground(NOTIF_ID, buildNotification("Iniciando…"));

        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        link = new MouseLink(new MouseLink.Listener() {
            @Override
            public void onState(final String state, final String msg) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        handleLinkState(state, msg);
                    }
                });
            }
        });
        retryRunnable = new Runnable() {
            @Override
            public void run() {
                if (!active || link == null || link.isConnected()) return;
                link.connect(host, port, token);
            }
        };
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_STOP.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }

        if (intent != null && intent.hasExtra(EXTRA_HOST)) {
            host = value(intent.getStringExtra(EXTRA_HOST), host);
            port = intent.getIntExtra(EXTRA_PORT, port > 0 ? port : 8765);
            token = value(intent.getStringExtra(EXTRA_TOKEN), token);
            sens = intent.getFloatExtra(EXTRA_SENS, sens);
        } else {
            host = prefs.getString(EXTRA_HOST, host);
            port = prefs.getInt(EXTRA_PORT, port);
            token = prefs.getString(EXTRA_TOKEN, token);
            sens = prefs.getFloat(EXTRA_SENS, sens);
        }
        host = host == null ? "" : host.trim();
        token = token == null ? "" : token;
        sens = Math.max(0.4f, Math.min(12f, sens));

        if (host.isEmpty()) {
            toast("Informe o IP do outro celular para usar o mouse flutuante.");
            stopSelf();
            return START_NOT_STICKY;
        }

        if (!canOverlay()) {
            toast("Permita \"Exibir sobre outros apps\" para usar o mouse flutuante.");
            stopSelf();
            return START_NOT_STICKY;
        }

        prefs.edit()
                .putString(EXTRA_HOST, host)
                .putInt(EXTRA_PORT, port)
                .putString(EXTRA_TOKEN, token)
                .putFloat(EXTRA_SENS, sens)
                .putBoolean("on", true)
                .apply();

        active = true;
        if (!overlayAdded) addOverlay();
        if (padView != null) padView.setSensitivity(sens);

        if (link != null) {
            if (link.isConnected()) {
                updateState("connected", "Conectado");
            } else {
                updateState("on", "Mouse flutuante ativo");
                link.connect(host, port, token);
            }
        }

        return START_STICKY;
    }

    private static String value(String next, String fallback) {
        return next == null || next.trim().isEmpty() ? fallback : next;
    }

    private boolean canOverlay() {
        return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this);
    }

    // ------------------------------------------------------------ link

    private void handleLinkState(String state, String msg) {
        if (!active) return;
        if ("connected".equals(state) || "connecting".equals(state)) {
            updateState(state, msg);
            return;
        }
        if ("auth_error".equals(state)) {
            main.removeCallbacks(retryRunnable);
            updateState("error", msg);
            toast(msg);
            return;
        }
        updateState("retry", msg);
        scheduleRetry();
    }

    private void scheduleRetry() {
        main.removeCallbacks(retryRunnable);
        if (!active) return;
        main.postDelayed(retryRunnable, 5000L);
    }

    private void updateState(String state, String msg) {
        prefs.edit()
                .putString("state", state)
                .putString("msg", msg == null ? "" : msg)
                .apply();
        updateOverlayStatus(state);
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            try {
                nm.notify(NOTIF_ID, buildNotification(notificationText(state, msg)));
            } catch (Exception ignored) {
            }
        }
        Intent broadcast = new Intent(ACTION_STATE)
                .setPackage(getPackageName())
                .putExtra("state", state)
                .putExtra("msg", msg);
        sendBroadcast(broadcast);
    }

    private String notificationText(String state, String msg) {
        if ("connected".equals(state)) return "Conectado — arraste o trackpad flutuante.";
        if ("connecting".equals(state) || "retry".equals(state)) return "Reconectando ao receptor…";
        if ("error".equals(state)) return msg == null ? "Falha na conexão" : msg;
        return "Ativo sobre outros apps.";
    }

    private void updateOverlayStatus(String state) {
        if (statusView != null) {
            String label;
            int color;
            if ("connected".equals(state)) {
                label = "ON";
                color = 0xFF6DFFAB;
            } else if ("connecting".equals(state) || "retry".equals(state)) {
                label = "…";
                color = 0xFFFFD166;
            } else if ("error".equals(state)) {
                label = "!";
                color = 0xFFFF5B6E;
            } else {
                label = "ATIVO";
                color = 0xFF8FD9AF;
            }
            statusView.setText(label);
            statusView.setTextColor(color);
        }
        if (padView != null) {
            padView.setOnline(link != null && link.isConnected());
        }
    }

    // ------------------------------------------------------------ overlay

    private void addOverlay() {
        if (overlayAdded || wm == null) return;

        panel = buildPanel();

        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        lp = new WindowManager.LayoutParams(
                dp(PANEL_WIDTH_DP),
                ViewGroup.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = prefs.getInt("x", defaultX());
        lp.y = prefs.getInt("y", defaultY());

        try {
            wm.addView(panel, lp);
            overlayAdded = true;
        } catch (Exception e) {
            toast("Não foi possível mostrar o mouse flutuante.");
            stopSelf();
        }
    }

    private View buildPanel() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(10), dp(7), dp(10), dp(9));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF20A1622);
        bg.setCornerRadius(dp(16));
        bg.setStroke(dp(1), 0x9939FF8B);
        root.setBackground(bg);
        if (Build.VERSION.SDK_INT >= 21) root.setElevation(dp(10));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView grip = text("⣿ MOUSE", 10.5f, 0xFF7DFFB0, true);
        grip.setLetterSpacing(0.12f);
        LinearLayout.LayoutParams gripLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        header.addView(grip, gripLp);

        statusView = text("…", 9f, 0xFFFFD166, true);
        statusView.setPadding(dp(5), dp(2), dp(5), dp(2));
        header.addView(statusView);

        TextView close = text("✕", 15f, 0xFFFF8A99, true);
        close.setPadding(dp(9), dp(2), dp(5), dp(4));
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopSelf();
            }
        });
        header.addView(close);

        root.addView(header);

        padView = new MousePadView(this);
        padView.setSensitivity(sens);
        padView.setOnline(link != null && link.isConnected());
        padView.setActions(new MousePadView.Actions() {
            @Override
            public void move(int dx, int dy) {
                sendJson("{\"t\":\"move\",\"dx\":" + dx + ",\"dy\":" + dy + "}");
            }

            @Override
            public void click(int button) {
                sendJson("{\"t\":\"click\",\"b\":" + button + "}");
            }

            @Override
            public void scroll(int direction) {
                sendJson("{\"t\":\"scroll\",\"d\":" + direction + "}");
            }
        });
        LinearLayout.LayoutParams padLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(98));
        padLp.topMargin = dp(7);
        root.addView(padView, padLp);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams buttonsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        buttonsLp.topMargin = dp(7);
        root.addView(buttons, buttonsLp);

        buttons.addView(makeHoldButton("L", 1), weight());
        buttons.addView(makeHoldButton("R", 3), weight());
        buttons.addView(makeScrollButton("▲", -1), weight());
        buttons.addView(makeScrollButton("▼", 1), weight());

        attachHeaderDrag(header);
        return root;
    }

    private LinearLayout.LayoutParams weight() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                0, dp(34), 1f);
        p.leftMargin = dp(2);
        p.rightMargin = dp(2);
        return p;
    }

    private TextView makeHoldButton(String label, final int button) {
        final TextView b = buttonView(label);
        b.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        v.setAlpha(0.62f);
                        v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                        sendJson("{\"t\":\"down\",\"b\":" + button + "}");
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        v.setAlpha(1f);
                        sendJson("{\"t\":\"up\",\"b\":" + button + "}");
                        return true;
                }
                return false;
            }
        });
        return b;
    }

    private TextView makeScrollButton(String label, final int direction) {
        final TextView b = buttonView(label);
        final Runnable repeat = new Runnable() {
            @Override
            public void run() {
                sendJson("{\"t\":\"scroll\",\"d\":" + direction + "}");
                main.postDelayed(this, 90L);
            }
        };
        b.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        v.setAlpha(0.62f);
                        v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                        sendJson("{\"t\":\"scroll\",\"d\":" + direction + "}");
                        main.removeCallbacks(repeat);
                        main.postDelayed(repeat, 300L);
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        v.setAlpha(1f);
                        main.removeCallbacks(repeat);
                        return true;
                }
                return false;
            }
        });
        return b;
    }

    private TextView buttonView(String label) {
        TextView b = text(label, 12f, 0xFFB6FFD4, true);
        b.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF07130C);
        bg.setCornerRadius(dp(9));
        bg.setStroke(dp(1), 0x5539FF8B);
        b.setBackground(bg);
        b.setClickable(true);
        return b;
    }

    private TextView text(String value, float sizeSp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create(Typeface.MONOSPACE,
                bold ? Typeface.BOLD : Typeface.NORMAL));
        t.setIncludeFontPadding(false);
        return t;
    }

    private void attachHeaderDrag(final View handle) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX;
            private float downRawY;
            private int startX;
            private int startY;
            private boolean moving;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = event.getRawX();
                        downRawY = event.getRawY();
                        startX = lp.x;
                        startY = lp.y;
                        moving = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = event.getRawX() - downRawX;
                        float dy = event.getRawY() - downRawY;
                        if (Math.abs(dx) + Math.abs(dy) > dp(3)) moving = true;
                        if (moving) {
                            lp.x = clampX(Math.round(startX + dx));
                            lp.y = clampY(Math.round(startY + dy));
                            try {
                                wm.updateViewLayout(panel, lp);
                            } catch (Exception ignored) {
                            }
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (moving) {
                            prefs.edit().putInt("x", lp.x).putInt("y", lp.y).apply();
                        }
                        return true;
                }
                return false;
            }
        });
    }

    private int defaultX() {
        int screen = getResources().getDisplayMetrics().widthPixels;
        return Math.max(dp(8), screen - dp(PANEL_WIDTH_DP) - dp(12));
    }

    private int defaultY() {
        return Math.max(dp(60), getResources().getDisplayMetrics().heightPixels / 3);
    }

    private int clampX(int x) {
        int screen = getResources().getDisplayMetrics().widthPixels;
        int w = panel != null && panel.getWidth() > 0 ? panel.getWidth() : dp(PANEL_WIDTH_DP);
        return Math.max(0, Math.min(x, Math.max(0, screen - w)));
    }

    private int clampY(int y) {
        int screen = getResources().getDisplayMetrics().heightPixels;
        int h = panel != null && panel.getHeight() > 0 ? panel.getHeight() : dp(170);
        return Math.max(0, Math.min(y, Math.max(0, screen - h)));
    }

    // ------------------------------------------------------------ envio

    private void sendJson(String json) {
        if (link == null) return;
        link.send(json);
    }

    private void releaseButtons() {
        if (link == null) return;
        link.send("{\"t\":\"up\",\"b\":1}");
        link.send("{\"t\":\"up\",\"b\":3}");
    }

    // ------------------------------------------------------------ notificação

    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(
                CHANNEL, "Mouse flutuante do KGF Remote", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("Trackpad sobreposto aos outros aplicativos");
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
    }

    private Notification buildNotification(String text) {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;

        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent openPi = PendingIntent.getActivity(this, 41, open, flags);

        Intent stop = new Intent(this, FloatingMouseService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 42, stop, flags);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_stat_mouse)
                .setContentTitle("Mouse flutuante KGF")
                .setContentText(text)
                .setOngoing(true)
                .setShowWhen(false)
                .setContentIntent(openPi)
                .addAction(R.drawable.ic_stat_mouse, "Abrir app", openPi)
                .addAction(R.drawable.ic_stat_mouse, "Desligar", stopPi);
        if (Build.VERSION.SDK_INT >= 21) b.setColor(0xFF39FF8B);
        return b.build();
    }

    private void toast(String msg) {
        try {
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        } catch (Exception ignored) {
        }
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onDestroy() {
        active = false;
        main.removeCallbacksAndMessages(null);
        releaseButtons();
        if (link != null) link.disconnect();
        if (panel != null && overlayAdded && wm != null) {
            try {
                wm.removeView(panel);
            } catch (Exception ignored) {
            }
        }
        overlayAdded = false;
        panel = null;
        if (prefs != null) {
            prefs.edit()
                    .putBoolean("on", false)
                    .putString("state", "off")
                    .putString("msg", "Mouse flutuante desligado")
                    .apply();
        }
        updateState("off", "Mouse flutuante desligado");
        stopForeground(true);
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (panel == null || lp == null || wm == null) return;
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (panel == null || lp == null) return;
                lp.x = clampX(lp.x);
                lp.y = clampY(lp.y);
                try {
                    wm.updateViewLayout(panel, lp);
                } catch (Exception ignored) {
                }
            }
        }, 260L);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
