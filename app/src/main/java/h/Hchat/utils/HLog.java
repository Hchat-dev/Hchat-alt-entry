package h.Hchat.utils;

import android.util.Log;

import io.github.libxposed.api.XposedInterface;

public final class HLog {
    private static final String TAG = "Hchat";
    private static volatile XposedInterface framework;

    private HLog() {
    }

    public static void bind(XposedInterface instance) {
        framework = instance;
    }

    public static void i(String message) {
        XposedInterface logger = framework;
        if (logger != null) logger.log(Log.INFO, TAG, message, null);
        else Log.i(TAG, message);
    }

    public static void e(String message) {
        e(message, null);
    }

    public static void e(String message, Throwable throwable) {
        XposedInterface logger = framework;
        if (logger != null) logger.log(Log.ERROR, TAG, message, throwable);
        else Log.e(TAG, message, throwable);
    }
}
