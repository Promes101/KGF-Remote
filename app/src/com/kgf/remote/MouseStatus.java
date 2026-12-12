package com.kgf.remote;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Estado do mouse flutuante compartilhado entre o app e o processo do serviço.
 *
 * O serviço roda em um processo separado ({@code :floating}) para que um
 * problema nele nunca trave a interface do KGF Remote. Como os dois processos
 * têm o mesmo UID, eles podem ler/escrever o mesmo arquivo em {@code filesDir}.
 */
final class MouseStatus {

    private static final String FILE = "kgf_mouse_status.txt";

    static final class Info {
        boolean on;
        String state = "off";
        String msg = "";
    }

    private MouseStatus() {
    }

    static void write(Context ctx, boolean on, String state, String msg) {
        String safeState = state == null ? "" : state.replace('\n', ' ').replace('\r', ' ');
        String safeMsg = msg == null ? "" : msg.replace('\n', ' ').replace('\r', ' ');
        String data = (on ? "1" : "0") + "\n" + safeState + "\n" + safeMsg + "\n";
        try {
            File dir = ctx.getFilesDir();
            if (dir == null) return;
            File out = new File(dir, FILE);
            File tmp = new File(dir, FILE + ".tmp");
            FileOutputStream fos = new FileOutputStream(tmp);
            try {
                fos.write(data.getBytes(StandardCharsets.UTF_8));
                fos.flush();
            } finally {
                try {
                    fos.close();
                } catch (Exception ignored) {
                }
            }
            if (!tmp.renameTo(out)) {
                try {
                    if (out.exists() && !out.delete()) return;
                } catch (Exception ignored) {
                }
                tmp.renameTo(out);
            }
        } catch (Throwable ignored) {
            // Estado é só informativo; nunca deve derrubar o app.
        }
    }

    static boolean isOn(Context ctx) {
        return read(ctx).on;
    }

    static Info read(Context ctx) {
        Info info = new Info();
        try {
            File file = new File(ctx.getFilesDir(), FILE);
            if (!file.exists()) return info;
            BufferedReader r = new BufferedReader(new InputStreamReader(
                    new FileInputStream(file), StandardCharsets.UTF_8));
            try {
                String on = r.readLine();
                String state = r.readLine();
                String msg = r.readLine();
                info.on = "1".equals(on);
                if (state != null && !state.isEmpty()) info.state = state;
                info.msg = msg == null ? "" : msg;
            } finally {
                try {
                    r.close();
                } catch (Exception ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return info;
    }
}
