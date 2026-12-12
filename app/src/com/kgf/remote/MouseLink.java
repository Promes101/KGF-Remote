package com.kgf.remote;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Conexão própria do mouse flutuante com o receptor.
 *
 * O KGF Remote permite mais de um cliente conectado ao receptor, então o
 * serviço do mouse flutuante mantém a sua própria conexão: ela continua viva
 * quando a Activity/WebView é fechada.
 */
final class MouseLink {

    interface Listener {
        void onState(String state, String msg);
    }

    private static final int CONNECT_TIMEOUT_MS = 5000;
    private static final int AUTH_TIMEOUT_MS = 4500;

    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object writeLock = new Object();

    private volatile Socket socket;
    private volatile BufferedWriter writer;
    private volatile boolean authed;
    private volatile boolean connecting;
    private volatile boolean userClosed;

    MouseLink(Listener listener) {
        this.listener = listener;
    }

    boolean isConnected() {
        return authed && writer != null;
    }

    boolean isBusy() {
        return connecting || socket != null;
    }

    void connect(final String host, final int port, final String token) {
        if (connecting) return;
        if (socket != null) return;
        connecting = true;
        userClosed = false;
        post("connecting", "Conectando a " + host + ":" + port);

        new Thread(new Runnable() {
            @Override
            public void run() {
                doConnect(host, port, token);
            }
        }, "kgf-mouse-connect").start();
    }

    private void doConnect(String host, int port, String token) {
        Socket s = null;
        try {
            s = new Socket();
            s.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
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
                writeRaw(o.toString());
            }

            final Socket fs = s;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    readLoop(fs);
                }
            }, "kgf-mouse-read").start();

            authTimeout(fs, token);
            post("connecting", "Conectado. Autenticando…");
        } catch (Exception e) {
            if (s != null) {
                try {
                    s.close();
                } catch (Exception ignored) {
                }
            }
            socket = null;
            writer = null;
            authed = false;
            post("error", "Falha: " + shortError(e));
        } finally {
            connecting = false;
        }
    }

    private void authTimeout(final Socket s, final String token) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Thread.sleep(AUTH_TIMEOUT_MS);
                } catch (InterruptedException e) {
                    return;
                }
                if (socket != s || authed) return;
                closeLink();
                post("error", token == null || token.trim().isEmpty()
                        ? "Sem resposta: informe a senha do receptor"
                        : "Sem resposta do receptor (senha ou porta?)");
            }
        }, "kgf-mouse-auth").start();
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
                    continue;
                }

                if ("error".equals(t)) {
                    closeLink();
                    post("auth_error", "senha".equals(msg)
                            ? "Senha incorreta — confira no receptor"
                            : "Conexão recusada");
                    return;
                }
                if ("ok".equals(t) || ("hello".equals(t) && authOk)) {
                    authed = true;
                    post("connected", "Conectado");
                }
            }
        } catch (IOException ignored) {
        }
        if (socket == s) {
            closeLink();
            if (!userClosed) post("closed", "Conexão encerrada");
        }
    }

    private boolean writeRaw(String line) {
        BufferedWriter w = writer;
        if (w == null) return false;
        boolean failed = false;
        synchronized (writeLock) {
            try {
                w.write(line);
                w.write("\n");
                w.flush();
                return true;
            } catch (IOException e) {
                failed = true;
            }
        }
        if (failed) {
            closeLink();
            if (!userClosed) post("closed", "Conexão perdida");
        }
        return false;
    }

    boolean send(String line) {
        if (!authed || writer == null) return false;
        return writeRaw(line);
    }

    void disconnect() {
        userClosed = true;
        closeLink();
    }

    private void closeLink() {
        Socket s = socket;
        BufferedWriter w = writer;
        socket = null;
        writer = null;
        authed = false;
        if (w != null) {
            synchronized (writeLock) {
                try {
                    w.flush();
                } catch (Exception ignored) {
                }
            }
        }
        if (s != null) {
            try {
                s.close();
            } catch (Exception ignored) {
            }
        }
    }

    private void post(final String state, final String msg) {
        main.post(new Runnable() {
            @Override
            public void run() {
                listener.onState(state, msg);
            }
        });
    }

    private static String shortError(Exception e) {
        String m = e.getMessage();
        if (m == null) m = e.getClass().getSimpleName();
        if (m.length() > 110) m = m.substring(0, 110);
        return m;
    }
}
