package com.kgf.remote;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Vibrator;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

public class MainActivity extends Activity {

    private WebView web;
    private volatile Socket socket;
    private volatile BufferedWriter writer;
    private volatile boolean connecting = false;
    private volatile boolean authed = false;
    private volatile boolean digitalMode = false;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile String activationStep = "ocioso";
    private volatile boolean mainAlive = true;
    private volatile boolean mouseStopRequested;

    private String pendingMouseHost;
    private int pendingMousePort = 8765;
    private String pendingMouseToken = "";
    private float pendingMouseSens = 3f;
    private boolean mouseReceiverOn;

    private final BroadcastReceiver mouseStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            forwardMouseState(intent.getStringExtra("state"), intent.getStringExtra("msg"));
        }
    };

    public class Bridge {

        @JavascriptInterface
        public void connect(String host, int port, String token) {
            startConnect(host, port, token);
        }

        @JavascriptInterface
        public void send(String line) {
            writeLine(line);
        }

        @JavascriptInterface
        public void disconnect() {
            closeSocket("closed", "Desconectado");
        }

        @JavascriptInterface
        public void vibrate(int ms) {
            try {
                Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
                if (v != null) v.vibrate(Math.max(1, Math.min(80, ms)));
            } catch (Exception ignored) {
            }
        }

        @JavascriptInterface
        public String version() {
            return "1.9";
        }

        @JavascriptInterface
        public boolean isFloatingMouseOn() {
            return MouseStatus.isOn(MainActivity.this);
        }

        /** Texto do último estado do rato, para diagnóstico rápido dentro do app. */
        @JavascriptInterface
        public String floatingMouseStatus() {
            MouseStatus.Info info = MouseStatus.read(MainActivity.this);
            return (info.on ? "ligado" : "desligado")
                    + " — " + info.state + ": " + info.msg;
        }

        @JavascriptInterface
        public void startFloatingMouse(final String host, final int port,
                                       final String token, final double sens) {
            final String trimmed = host == null ? "" : host.trim();
            KgfLog.d(MainActivity.this, "act", "startFloatingMouse host=" + trimmed + " port=" + port);
            activationStep = "bridge";
            if (trimmed.isEmpty()) {
                forwardMouseState("error", "Informe o IP do outro celular");
                return;
            }
            final float sensitivity = (float) Math.max(0.4, Math.min(12.0, sens));
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    activationStep = "ui";
                    boolean overlay = canDrawOverlays();
                    KgfLog.d(MainActivity.this, "act", "ui: overlay=" + overlay);
                    if (!overlay) {
                        pendingMouseHost = trimmed;
                        pendingMousePort = port;
                        pendingMouseToken = token == null ? "" : token;
                        pendingMouseSens = sensitivity;
                        activationStep = "permissao";
                        openOverlaySettings();
                        forwardMouseState("permission",
                                "Permita exibir sobre outros apps para usar o mouse flutuante");
                        return;
                    }
                    activationStep = "start-service";
                    startMouseService(trimmed, port,
                            token == null ? "" : token, sensitivity);
                }
            });
        }

        @JavascriptInterface
        public void stopFloatingMouse() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    mouseStopRequested = true;
                    stopService(new Intent(MainActivity.this, FloatingMouseService.class));
                }
            });
        }

        @JavascriptInterface
        public void setDigitalMode(final boolean on) {
            digitalMode = on;
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (on) {
                        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
                        hideSystemUi();
                    } else {
                        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
                        showSystemUi();
                    }
                }
            });
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!mouseReceiverOn) {
            try {
                registerReceiver(mouseStateReceiver,
                        new IntentFilter(FloatingMouseService.ACTION_STATE));
                mouseReceiverOn = true;
            } catch (Exception ignored) {
            }
        }
        if (pendingMouseHost != null && canDrawOverlays()) {
            KgfLog.d(this, "act", "onResume: permissão concedida, iniciando pendente");
            String pending = pendingMouseHost;
            pendingMouseHost = null;
            startMouseService(pending, pendingMousePort,
                    pendingMouseToken, pendingMouseSens);
        } else {
            MouseStatus.Info info = MouseStatus.read(this);
            if (info.on) {
                forwardMouseState(info.state, info.msg);
            } else {
                forwardMouseState("off", "");
            }
        }
    }

    @Override
    protected void onPause() {
        if (mouseReceiverOn) {
            try {
                unregisterReceiver(mouseStateReceiver);
            } catch (Exception ignored) {
            }
            mouseReceiverOn = false;
        }
        super.onPause();
    }

    private boolean canDrawOverlays() {
        try {
            return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this);
        } catch (Throwable e) {
            KgfLog.d(this, "act", "canDrawOverlays falhou: " + e);
            return Build.VERSION.SDK_INT < 23;
        }
    }

    private void openOverlaySettings() {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception ignored) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
            } catch (Exception ignored2) {
            }
        }
    }

    private void startMouseService(String host, int port, String token, float sens) {
        Intent i = new Intent(this, FloatingMouseService.class)
                .setAction(FloatingMouseService.ACTION_START)
                .putExtra(FloatingMouseService.EXTRA_HOST, host)
                .putExtra(FloatingMouseService.EXTRA_PORT, port)
                .putExtra(FloatingMouseService.EXTRA_TOKEN, token)
                .putExtra(FloatingMouseService.EXTRA_SENS, sens);
        KgfLog.d(this, "act", "startMouseService " + host + ":" + port);
        activationStep = "service-call";
        mouseStopRequested = false;
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                startForegroundService(i);
            } else {
                startService(i);
            }
            forwardMouseState("on", "Mouse flutuante ativado");
            KgfLog.d(this, "act", "startForegroundService chamado");
            watchActivation();
        } catch (Throwable e) {
            KgfLog.d(this, "act", "startMouseService FALHOU: " + e);
            forwardMouseState("error", "Não foi possível iniciar o mouse flutuante: " + e.getMessage());
        }
    }

    /**
     * Verifica, de fora da linha principal, se a ativação chegou ao serviço.
     * Serve para diagnosticar travamentos: o processo do rato é separado, então
     * o app continua respondendo mesmo se este relatório não aparecer.
     */
    private void watchActivation() {
        mainAlive = false;
        activationStep = "aguardando-service";
        final String step = activationStep;
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                mainAlive = true;
                KgfLog.d(MainActivity.this, "act", "main thread viva (" + step + ")");
            }
        }, 1200L);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Thread.sleep(4000L);
                } catch (InterruptedException e) {
                    return;
                }
                final MouseStatus.Info info = MouseStatus.read(MainActivity.this);
                KgfLog.d(MainActivity.this, "act", "watchdog 4s: mainAlive=" + mainAlive
                        + " step=" + activationStep
                        + " mouse.on=" + info.on + " state=" + info.state + " msg=" + info.msg);
                if (!info.on && !mouseStopRequested) {
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!mouseStopRequested) {
                                forwardMouseState("error",
                                        "O mouse flutuante não iniciou. " + info.msg);
                            }
                        }
                    });
                }
            }
        }, "kgf-act-wd").start();
    }

    private void forwardMouseState(final String state, final String msg) {
        final String safeState = state == null ? "" : state;
        final String safeMsg = msg == null ? "" : msg;
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (web == null) return;
                String js = "window.onFloatingMouse(" + JSONObject.quote(safeState)
                        + "," + JSONObject.quote(safeMsg) + ");";
                web.evaluateJavascript(js, null);
            }
        });
    }

    private void hideSystemUi() {
        View d = getWindow().getDecorView();
        d.setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
    }

    private void showSystemUi() {
        View d = getWindow().getDecorView();
        d.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        if (Build.VERSION.SDK_INT >= 21) {
            getWindow().setStatusBarColor(0xFF0B1220);
            getWindow().setNavigationBarColor(0xFF0B1220);
        }
    }

    @Override
    public void onBackPressed() {
        if (digitalMode) {
            if (web != null) {
                web.evaluateJavascript(
                        "window.androidBackPressed && window.androidBackPressed();", null);
            }
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        KgfLog.init(this, "app");
        KgfLog.d(this, "app", "onCreate; pid=" + android.os.Process.myPid());

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 21) {
            getWindow().setStatusBarColor(0xFF0B1220);
            getWindow().setNavigationBarColor(0xFF0B1220);
        }

        FrameLayout root = new FrameLayout(this);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.setBackgroundColor(0xFF0B1220);

        web = new WebView(this);
        web.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        web.setBackgroundColor(0xFF0B1220);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setTextZoom(100);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);

        web.addJavascriptInterface(new Bridge(), "AndroidRemote");
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                status("ready", "Pronto");
            }
        });

        web.loadUrl("file:///android_asset/index.html");

        root.addView(web);
        setContentView(root);
    }

    private void startConnect(final String host, final int port, final String token) {
        if (connecting || socket != null) return;
        if (host == null || host.trim().isEmpty()) {
            status("error", "Informe o IP do outro celular");
            return;
        }
        connecting = true;
        status("connecting", "Conectando a " + host + ":" + port);

        new Thread(new Runnable() {
            @Override
            public void run() {
                Socket s = null;
                try {
                    s = new Socket();
                    s.connect(new InetSocketAddress(host.trim(), port), 5000);
                    s.setTcpNoDelay(true);
                    s.setKeepAlive(true);

                    BufferedWriter w = new BufferedWriter(
                            new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8));

                    socket = s;
                    writer = w;
                    authed = false;

                    if (token != null && !token.trim().isEmpty()) {
                        JSONObject o = new JSONObject();
                        o.put("t", "auth");
                        o.put("token", token.trim());
                        writeLine(o.toString());
                    }

                    final Socket fs = s;
                    new Thread(new Runnable() {
                        @Override
                        public void run() {
                            readLoop(fs);
                        }
                    }).start();

                    startAuthTimeout(s, token);
                    status("connecting", "Conectado. Aguardando o receptor…");
                } catch (Exception e) {
                    if (s != null) {
                        try { s.close(); } catch (Exception ignored) {}
                    }
                    status("error", "Falha: " + shortError(e));
                } finally {
                    connecting = false;
                }
            }
        }).start();
    }

    private void startAuthTimeout(final Socket s, final String token) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Thread.sleep(4000);
                } catch (InterruptedException e) {
                    return;
                }
                if (socket == s && !authed) {
                    if (token == null || token.trim().isEmpty()) {
                        closeSocket("error", "Sem resposta: digite a senha que o receptor mostra");
                    } else {
                        closeSocket("error", "Sem resposta do receptor (senha ou porta?)");
                    }
                }
            }
        }).start();
    }

    private void readLoop(Socket s) {
        try {
            BufferedReader r = new BufferedReader(
                    new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while ((line = r.readLine()) != null) {
                String t = null;
                String msg = null;
                boolean authOk = false;
                try {
                    JSONObject o = new JSONObject(line);
                    t = o.optString("t", "");
                    msg = o.optString("msg", "");
                    authOk = o.optBoolean("auth", false);
                } catch (Exception ignored) {
                    if (line.contains("\"error\"")) {
                        closeSocket("error", "Conexão recusada");
                        return;
                    }
                    continue;
                }

                if ("error".equals(t)) {
                    closeSocket("error", "senha".equals(msg)
                            ? "Senha incorreta — veja a senha no receptor"
                            : "Conexão recusada");
                    return;
                }
                if ("ok".equals(t) || ("hello".equals(t) && authOk)) {
                    authed = true;
                    status("connected", "Conectado");
                }
            }
        } catch (IOException ignored) {
        }
        if (socket == s) {
            closeSocket("closed", "Conexão encerrada");
        }
    }

    private void writeLine(String line) {
        BufferedWriter w = writer;
        if (w == null) {
            status("error", "Não está conectado");
            return;
        }
        synchronized (w) {
            try {
                w.write(line);
                w.write("\n");
                w.flush();
            } catch (IOException e) {
                closeSocket("error", "Conexão perdida");
            }
        }
    }

    private void closeSocket(String state, String msg) {
        Socket s = socket;
        BufferedWriter w = writer;
        socket = null;
        writer = null;
        authed = false;
        if (w != null) {
            synchronized (w) {
                try { w.flush(); } catch (IOException ignored) {}
            }
        }
        if (s != null) {
            try { s.close(); } catch (IOException ignored) {}
        }
        if (state != null) status(state, msg);
    }

    private void status(final String state, final String msg) {
        final String js = "window.onRemoteStatus(" + JSONObject.quote(state) + ","
                + JSONObject.quote(msg) + ");";
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (web != null) {
                    web.evaluateJavascript(js, null);
                    if ("connected".equals(state) || "error".equals(state) || "closed".equals(state)) {
                        // Fecha o teclado do sistema (Gboard) ao entrar/sair:
                        // no controle remoto o teclado e o interno do app.
                        try {
                            InputMethodManager imm = (InputMethodManager)
                                    getSystemService(INPUT_METHOD_SERVICE);
                            if (imm != null) imm.hideSoftInputFromWindow(web.getWindowToken(), 0);
                        } catch (Exception ignored) {
                        }
                        web.clearFocus();
                    }
                }
            }
        });
    }

    private String shortError(Exception e) {
        String m = e.getMessage();
        if (m == null) m = e.getClass().getSimpleName();
        if (m.length() > 120) m = m.substring(0, 120);
        return m;
    }

    @Override
    protected void onDestroy() {
        if (mouseReceiverOn) {
            try {
                unregisterReceiver(mouseStateReceiver);
            } catch (Exception ignored) {
            }
            mouseReceiverOn = false;
        }
        closeSocket(null, null);
        if (web != null) {
            try {
                web.destroy();
            } catch (Exception ignored) {
            }
        }
        super.onDestroy();
    }
}
