package com.kgf.remote;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Registro de diagnóstico do mouse flutuante.
 *
 * Grava em {@code Downloads/kgf-remote-log-<processo>.txt} (via MediaStore, sem
 * precisar de permissão de armazenamento). Serve para descobrir onde a ativação
 * para, mesmo quando a interface do app fica travada.
 */
final class KgfLog {

    private static final boolean ENABLED = true;
    private static final Object LOCK = new Object();
    private static final StringBuilder BUF = new StringBuilder();

    private static final ExecutorService IO = Executors.newSingleThreadExecutor(
            new java.util.concurrent.ThreadFactory() {
                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "kgf-log");
                    t.setDaemon(true);
                    return t;
                }
            });

    private static String suffix = "app";
    private static Uri uri;
    private static boolean pending;
    private static boolean initDone;

    private KgfLog() {
    }

    static void init(Context ctx, String processName) {
        synchronized (LOCK) {
            suffix = processName == null || processName.isEmpty() ? "app" : processName;
            initDone = true;
            uri = null;
            BUF.setLength(0);
        }
    }

    static void d(Context ctx, String tag, String msg) {
        if (!ENABLED || ctx == null) return;
        final Context app = ctx.getApplicationContext() == null
                ? ctx : ctx.getApplicationContext();
        synchronized (LOCK) {
            if (!initDone) {
                initDone = true;
                uri = null;
            }
            String line = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
                    .format(new Date())
                    + " [" + Thread.currentThread().getName() + "] "
                    + tag + ": " + msg + "\n";
            BUF.append(line);
            if (BUF.length() > 14_000) {
                BUF.delete(0, BUF.length() - 12_000);
            }
        }
        scheduleWrite(app);
    }

    private static void scheduleWrite(final Context ctx) {
        synchronized (LOCK) {
            if (pending) return;
            pending = true;
        }
        IO.execute(new Runnable() {
            @Override
            public void run() {
                String data;
                synchronized (LOCK) {
                    pending = false;
                    data = BUF.toString();
                }
                try {
                    writeNow(ctx, data);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private static void writeNow(Context ctx, String data) {
        if (Build.VERSION.SDK_INT >= 29) {
            if (Api29.write(ctx, suffix, data)) return;
        }
        writeExternal(ctx, data);
    }

    /** Plano B em aparelhos antigos: pasta privada do app no cartão. */
    private static void writeExternal(Context ctx, String data) {
        try {
            File dir = ctx.getExternalFilesDir(null);
            if (dir == null) return;
            File out = new File(dir, "kgf-remote-log-" + suffix + ".txt");
            FileOutputStream fos = new FileOutputStream(out, false);
            try {
                fos.write(data.getBytes("UTF-8"));
                fos.flush();
            } finally {
                try {
                    fos.close();
                } catch (Exception ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** MediaStore.Downloads só existe a partir do Android 10. */
    private static final class Api29 {

        static boolean write(Context ctx, String suffix, String data) {
            try {
                ContentResolver cr = ctx.getContentResolver();
                String name = "kgf-remote-log-" + suffix + ".txt";
                Uri target = find(cr, name);
                if (target == null) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                    v.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
                    v.put(MediaStore.MediaColumns.RELATIVE_PATH,
                            Environment.DIRECTORY_DOWNLOADS);
                    target = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                }
                if (target == null) return false;
                OutputStream os = cr.openOutputStream(target, "wt");
                if (os == null) return false;
                try {
                    os.write(data.getBytes("UTF-8"));
                    os.flush();
                } finally {
                    try {
                        os.close();
                    } catch (Exception ignored) {
                    }
                }
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }

        private static Uri find(ContentResolver cr, String name) {
            try {
                Cursor c = cr.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        new String[]{MediaStore.MediaColumns._ID},
                        MediaStore.MediaColumns.DISPLAY_NAME + "=?",
                        new String[]{name}, null);
                if (c == null) return null;
                try {
                    if (!c.moveToFirst()) return null;
                    long id = c.getLong(0);
                    return Uri.withAppendedPath(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI, String.valueOf(id));
                } finally {
                    try {
                        c.close();
                    } catch (Exception ignored) {
                    }
                }
            } catch (Throwable ignored) {
                return null;
            }
        }
    }
}
