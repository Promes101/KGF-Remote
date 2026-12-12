package com.kgf.remote;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Toast;

/**
 * Mouse flutuante do KGF Remote — um rato verde que fica sobre os outros apps,
 * como os pets do KGF Pet.
 *
 * Mantém uma conexão própria com o receptor. Como roda em primeiro plano,
 * continua funcionando quando o usuário sai do app (Home, outro app…).
 *
 * IMPORTANTE: este serviço roda no processo ":floating" (veja o manifesto).
 * Assim, se algo der errado aqui, a interface principal do KGF Remote nunca
 * congela: o app continua respondendo e pode desligar/religar o rato.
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
    private static final int SIZE_DP = 112;

    private final Handler main = new Handler(Looper.getMainLooper());

    private SharedPreferences prefs;
    private WindowManager wm;
    private FloatingMouseView view;
    private WindowManager.LayoutParams lp;
    private MouseLink link;

    private boolean active;
    private boolean overlayAdded;
    private String host = "";
    private String token = "";
    private int port = 8765;
    private float sens = 3f;
    private String lastState = "off";
    private String lastMsg = "Iniciando…";
    private String lastError = "";
    private Runnable retryRunnable;
    private boolean watchdogStarted;
    private volatile boolean mainAlive;

    @Override
    public void onCreate() {
        super.onCreate();
        KgfLog.init(this, "mouse");
        KgfLog.d(this, "svc", "onCreate; pid=" + android.os.Process.myPid());
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        MouseStatus.write(this, true, "starting", "Iniciando…");

        try {
            createChannel();
        } catch (Throwable e) {
            KgfLog.d(this, "svc", "createChannel falhou: " + e);
        }
        try {
            startForeground(NOTIF_ID, buildNotification("Iniciando…"));
            KgfLog.d(this, "svc", "startForeground ok");
        } catch (Throwable e) {
            KgfLog.d(this, "svc", "startForeground FALHOU: " + e);
            MouseStatus.write(this, false, "error", "Notificação bloqueada: " + shortError(e));
            toast("Não foi possível iniciar a notificação do mouse. Verifique as notificações do KGF Remote.");
            stopSelf();
            return;
        }

        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        link = new MouseLink(new MouseLink.Listener() {
            @Override
            public void onState(final String state, final String msg) {
                if (!"connecting".equals(state)) {
                    KgfLog.d(FloatingMouseService.this, "link", state + " / " + msg);
                }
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
                if (!active || link == null) return;
                if (link.isConnected()) return;
                if (link.isBusy()) {
                    main.postDelayed(this, 1500L);
                    return;
                }
                KgfLog.d(FloatingMouseService.this, "svc", "retry connect");
                link.connect(host, port, token);
            }
        };
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            return handleStart(intent, startId);
        } catch (Throwable e) {
            KgfLog.d(this, "svc", "onStartCommand CRASH: " + e);
            MouseStatus.write(this, false, "error", "Falha interna do mouse: " + shortError(e));
            toast("Falha interna do mouse flutuante: " + shortError(e));
            stopSelf();
            return START_NOT_STICKY;
        }
    }

    private int handleStart(Intent intent, int startId) {
        String action = intent != null ? intent.getAction() : null;
        KgfLog.d(this, "svc", "onStartCommand action=" + action + " startId=" + startId);

        if (ACTION_STOP.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (link == null || prefs == null) {
            // onCreate não conseguiu preparar o serviço (ex.: notificação bloqueada).
            KgfLog.d(this, "svc", "serviço sem link/prefs; parando");
            stopSelf();
            return START_NOT_STICKY;
        }

        String oldHost = host;
        int oldPort = port;
        String oldToken = token;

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
            KgfLog.d(this, "svc", "host vazio, parando");
            toast("Informe o IP do outro celular para usar o mouse flutuante.");
            stopSelf();
            return START_NOT_STICKY;
        }
        boolean overlayOk = canOverlay();
        KgfLog.d(this, "svc", "host=" + host + ":" + port
                + " overlay=" + overlayOk + " token=" + (token.isEmpty() ? "vazio" : "ok"));
        if (!overlayOk) {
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

        final boolean paramsChanged = !host.equals(oldHost) || port != oldPort
                || !token.equals(oldToken);
        active = true;

        main.post(new Runnable() {
            @Override
            public void run() {
                if (!active) return;
                if (!overlayAdded) addOverlay();
                if (view != null) view.setSensitivity(sens);
                startLink(paramsChanged);
            }
        });

        startWatchdog();
        return START_STICKY;
    }

    private void startLink(boolean paramsChanged) {
        if (link == null) return;
        if (paramsChanged && (link.isConnected() || link.isBusy())) {
            KgfLog.d(this, "svc", "parâmetros mudaram; reconectando");
            link.disconnect();
            updateState("connecting", "Conectando a " + host + ":" + port);
            main.removeCallbacks(retryRunnable);
            main.postDelayed(retryRunnable, 350L);
            return;
        }
        if (link.isConnected()) {
            updateState("connected", "Conectado");
        } else {
            updateState("connecting", "Conectando a " + host + ":" + port);
            link.connect(host, port, token);
        }
    }

    private void startWatchdog() {
        if (watchdogStarted) return;
        watchdogStarted = true;
        mainAlive = false;
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                mainAlive = true;
                KgfLog.d(FloatingMouseService.this, "wd", "main thread viva; state=" + lastState);
            }
        }, 900L);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Thread.sleep(4500L);
                } catch (InterruptedException e) {
                    return;
                }
                KgfLog.d(FloatingMouseService.this, "wd", "processo do mouse vivo; mainAlive="
                        + mainAlive + "; overlay=" + overlayAdded + "; state=" + lastState);
            }
        }, "kgf-mouse-wd").start();
    }

    private static String value(String next, String fallback) {
        return next == null || next.trim().isEmpty() ? fallback : next;
    }

    private boolean canOverlay() {
        try {
            return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this);
        } catch (Throwable e) {
            KgfLog.d(this, "svc", "canDrawOverlays falhou: " + e);
            return Build.VERSION.SDK_INT < 23;
        }
    }

    // ------------------------------------------------------------ link

    private void handleLinkState(String state, String msg) {
        if (!active) return;
        if ("connected".equals(state)) {
            main.removeCallbacks(retryRunnable);
            lastError = "";
            updateState("connected", msg);
            return;
        }
        if ("connecting".equals(state)) {
            updateState("connecting", msg);
            return;
        }
        if ("auth_error".equals(state)) {
            main.removeCallbacks(retryRunnable);
            lastError = msg == null ? "Senha incorreta" : msg;
            updateState("error", lastError);
            toast(lastError);
            return;
        }
        lastError = msg == null ? "Sem conexão com o receptor" : msg;
        updateState("retry", lastError);
        scheduleRetry();
    }

    private void scheduleRetry() {
        main.removeCallbacks(retryRunnable);
        if (!active) return;
        main.postDelayed(retryRunnable, 5000L);
    }

    private void updateState(String state, String msg) {
        String nextState = state == null ? "on" : state;
        String nextMsg = msg == null ? "" : msg;
        boolean changed = !nextState.equals(lastState) || !nextMsg.equals(lastMsg);
        lastState = nextState;
        lastMsg = nextMsg;
        if (changed) KgfLog.d(this, "state", lastState + " / " + lastMsg);
        MouseStatus.write(this, true, lastState, lastMsg);
        try {
            prefs.edit()
                    .putString("state", lastState)
                    .putString("msg", lastMsg)
                    .apply();
        } catch (Throwable ignored) {
        }
        if (view != null) view.setState(lastState);
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NOTIF_ID, buildNotification(notificationText(lastState, lastMsg)));
            }
        } catch (Throwable e) {
            KgfLog.d(this, "svc", "notify falhou: " + e);
        }
        try {
            Intent broadcast = new Intent(ACTION_STATE)
                    .setPackage(getPackageName())
                    .putExtra("state", lastState)
                    .putExtra("msg", lastMsg);
            sendBroadcast(broadcast);
        } catch (Throwable e) {
            KgfLog.d(this, "svc", "broadcast falhou: " + e);
        }
    }

    private String notificationText(String state, String msg) {
        if ("connected".equals(state)) return "Conectado — arraste o rato verde pela tela.";
        if ("connecting".equals(state) || "retry".equals(state)) return "Reconectando ao receptor…";
        if ("error".equals(state)) return msg == null || msg.isEmpty() ? "Falha na conexão" : msg;
        return "Ativo sobre outros apps.";
    }

    // ------------------------------------------------------------ overlay

    private void addOverlay() {
        if (overlayAdded || wm == null) return;

        KgfLog.d(this, "svc", "addOverlay: criando rato");
        view = new FloatingMouseView(this);
        view.setSensitivity(sens);
        view.setState(lastState);
        view.setActions(new FloatingMouseView.Actions() {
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

            @Override
            public void dragWindow(float dx, float dy) {
                if (lp == null || view == null) return;
                lp.x = clampX(Math.round(lp.x + dx));
                lp.y = clampY(Math.round(lp.y + dy));
                try {
                    wm.updateViewLayout(view, lp);
                } catch (Exception ignored) {
                }
            }

            @Override
            public void endDrag() {
                savePos();
            }

            @Override
            public void offlineTap() {
                if (!lastError.isEmpty()) {
                    toast(lastError);
                } else {
                    toast("Mouse flutuante sem conexão. Veja a senha e o receptor.");
                }
            }
        });

        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        lp = new WindowManager.LayoutParams(
                dp(SIZE_DP),
                dp(SIZE_DP),
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = clampX(prefs.getInt("x", defaultX()));
        lp.y = clampY(prefs.getInt("y", defaultY()));

        try {
            wm.addView(view, lp);
            overlayAdded = true;
            KgfLog.d(this, "svc", "rato adicionado em " + lp.x + "," + lp.y);
        } catch (Throwable e) {
            KgfLog.d(this, "svc", "addView FALHOU: " + e);
            toast("Não foi possível mostrar o mouse flutuante: " + shortError(e));
            stopSelf();
        }
    }

    private int defaultX() {
        int screen = getResources().getDisplayMetrics().widthPixels;
        return Math.max(dp(8), screen - dp(SIZE_DP) - dp(10));
    }

    private int defaultY() {
        int screen = getResources().getDisplayMetrics().heightPixels;
        return Math.max(dp(60), screen / 2 - dp(SIZE_DP / 2));
    }

    private int clampX(int x) {
        int screen = getResources().getDisplayMetrics().widthPixels;
        int w = lp != null && lp.width > 0 ? lp.width : dp(SIZE_DP);
        return Math.max(0, Math.min(x, Math.max(0, screen - w)));
    }

    private int clampY(int y) {
        int screen = getResources().getDisplayMetrics().heightPixels;
        int h = lp != null && lp.height > 0 ? lp.height : dp(SIZE_DP);
        return Math.max(0, Math.min(y, Math.max(0, screen - h)));
    }

    private void savePos() {
        if (lp == null) return;
        prefs.edit()
                .putInt("x", lp.x)
                .putInt("y", lp.y)
                .apply();
    }

    // ------------------------------------------------------------ envio

    private void sendJson(String json) {
        if (link == null) return;
        link.sendAsync(json);
    }

    private void releaseButtons() {
        if (link == null) return;
        link.sendAsync("{\"t\":\"up\",\"b\":1}");
        link.sendAsync("{\"t\":\"up\",\"b\":3}");
    }

    // ------------------------------------------------------------ notificação

    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(
                CHANNEL, "Mouse flutuante do KGF Remote", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("Rato verde sobreposto aos outros aplicativos");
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

    private static String shortError(Throwable e) {
        String m = e.getMessage();
        if (m == null) m = e.getClass().getSimpleName();
        if (m.length() > 120) m = m.substring(0, 120);
        return m;
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (!overlayAdded || !active) return;
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (lp == null || view == null) return;
                lp.x = clampX(lp.x);
                lp.y = clampY(lp.y);
                try {
                    wm.updateViewLayout(view, lp);
                } catch (Exception ignored) {
                }
                savePos();
            }
        }, 260L);
    }

    @Override
    public void onDestroy() {
        KgfLog.d(this, "svc", "onDestroy; pid=" + android.os.Process.myPid());
        active = false;
        main.removeCallbacksAndMessages(null);
        releaseButtons();
        if (link != null) link.disconnect();
        if (view != null && overlayAdded && wm != null) {
            try {
                wm.removeView(view);
            } catch (Exception ignored) {
            }
        }
        overlayAdded = false;
        view = null;

        try {
            prefs.edit()
                    .putBoolean("on", false)
                    .putString("state", "off")
                    .putString("msg", "Mouse flutuante desligado")
                    .apply();
        } catch (Throwable ignored) {
        }
        MouseStatus.write(this, false, "off", "Mouse flutuante desligado");
        lastState = "off";
        lastMsg = "Mouse flutuante desligado";
        try {
            Intent broadcast = new Intent(ACTION_STATE)
                    .setPackage(getPackageName())
                    .putExtra("state", "off")
                    .putExtra("msg", lastMsg);
            sendBroadcast(broadcast);
        } catch (Throwable ignored) {
        }
        stopForeground(true);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
