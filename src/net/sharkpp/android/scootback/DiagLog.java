package net.sharkpp.android.scootback;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Tiny persistent diagnostic log + crash capture, shown in MainActivity. */
public class DiagLog {

    private static Context appContext;
    private static boolean handlerInstalled = false;

    public static synchronized void init(Context context) {
        appContext = context.getApplicationContext();
        if (handlerInstalled) return;
        handlerInstalled = true;
        final Thread.UncaughtExceptionHandler previous =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread thread, Throwable ex) {
                StringWriter sw = new StringWriter();
                ex.printStackTrace(new PrintWriter(sw));
                log("CRASH in " + thread.getName() + ":\n" + sw.toString());
                if (previous != null) previous.uncaughtException(thread, ex);
            }
        });
    }

    public static synchronized void log(String message) {
        if (appContext == null) return;
        try {
            File file = new File(appContext.getFilesDir(), "scootback.log");
            if (file.exists() && file.length() > 65536) {
                String tail = readTail(32768);
                FileOutputStream fos = new FileOutputStream(file, false);
                fos.write(tail.getBytes("UTF-8"));
                fos.close();
            }
            String ts = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.JAPAN)
                    .format(new Date());
            FileOutputStream fos = new FileOutputStream(file, true);
            fos.write((ts + " " + message + "\n").getBytes("UTF-8"));
            fos.close();
        } catch (Exception ignored) {
        }
    }

    public static synchronized String readTail(int maxChars) {
        if (appContext == null) return "";
        try {
            File file = new File(appContext.getFilesDir(), "scootback.log");
            if (!file.exists()) return "(ログなし)";
            FileInputStream fis = new FileInputStream(file);
            byte[] buf = new byte[(int) Math.min(file.length(), 262144)];
            int n = fis.read(buf);
            fis.close();
            if (n <= 0) return "(ログなし)";
            String text = new String(buf, 0, n, "UTF-8");
            if (text.length() > maxChars) {
                text = text.substring(text.length() - maxChars);
            }
            return text;
        } catch (Exception e) {
            return "(ログ読み取りエラー: " + e.getMessage() + ")";
        }
    }

    public static synchronized void clear() {
        if (appContext == null) return;
        try {
            new File(appContext.getFilesDir(), "scootback.log").delete();
        } catch (Exception ignored) {
        }
    }
}
