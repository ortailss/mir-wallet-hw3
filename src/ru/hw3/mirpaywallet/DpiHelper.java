package ru.hw3.mirpaywallet;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Process;
import android.provider.Settings;
import android.view.Display;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

public final class DpiHelper {

    public static final class Result {
        public final boolean ok;
        public final String message;

        public Result(boolean ok, String message) {
            this.ok = ok;
            this.message = message;
        }
    }

    public static int getCurrentDpi(Context ctx) {
        return ctx.getResources().getDisplayMetrics().densityDpi;
    }

    public static boolean hasWriteSecureSettings(Context ctx) {
        return ctx.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS")
                == PackageManager.PERMISSION_GRANTED;
    }

    private static int getMyUserId() {
        return Process.myUid() / 100000;
    }

    public static Result setDpi(Context ctx, int targetDpi) {
        if (!hasWriteSecureSettings(ctx)) {
            return new Result(false, "Нужна команда в Bugjaeger:\npm grant " + ctx.getPackageName()
                    + " android.permission.WRITE_SECURE_SETTINGS");
        }
        try {
            Object wm = getWindowManagerService();
            int userId = getMyUserId();
            Method m = findMethod(wm.getClass(), "setForcedDisplayDensityForUser", 3);
            if (m != null) {
                m.invoke(wm, Display.DEFAULT_DISPLAY, targetDpi, userId);
                return new Result(true, "DPI: " + targetDpi);
            }
            Method m2 = findMethod(wm.getClass(), "setForcedDisplayDensity", 2);
            if (m2 != null) {
                m2.invoke(wm, Display.DEFAULT_DISPLAY, targetDpi);
                return new Result(true, "DPI: " + targetDpi);
            }
            Settings.Secure.putString(ctx.getContentResolver(), "display_density_forced", String.valueOf(targetDpi));
            return new Result(true, "DPI записан: " + targetDpi);
        } catch (Throwable t) {
            return new Result(false, formatError(t));
        }
    }

    public static Result resetDpi(Context ctx) {
        if (!hasWriteSecureSettings(ctx)) {
            return new Result(false, "Нужна команда в Bugjaeger:\npm grant " + ctx.getPackageName()
                    + " android.permission.WRITE_SECURE_SETTINGS");
        }
        try {
            Object wm = getWindowManagerService();
            int userId = getMyUserId();
            Method m = findMethod(wm.getClass(), "clearForcedDisplayDensityForUser", 2);
            if (m != null) {
                m.invoke(wm, Display.DEFAULT_DISPLAY, userId);
                return new Result(true, "DPI сброшен");
            }
            Method m2 = findMethod(wm.getClass(), "clearForcedDisplayDensity", 1);
            if (m2 != null) {
                m2.invoke(wm, Display.DEFAULT_DISPLAY);
                return new Result(true, "DPI сброшен");
            }
            Settings.Secure.putString(ctx.getContentResolver(), "display_density_forced", "");
            return new Result(true, "DPI сброшен");
        } catch (Throwable t) {
            return new Result(false, formatError(t));
        }
    }

    private static String formatError(Throwable t) {
        Throwable cause = (t instanceof InvocationTargetException && t.getCause() != null)
                ? t.getCause() : t;
        String cls = cause.getClass().getSimpleName();
        String msg = cause.getMessage();
        if (cause instanceof NoSuchMethodException || cause instanceof NoSuchFieldException) {
            return "Выполните в Bugjaeger:\nsettings put global hidden_api_policy 1";
        }
        return "Ошибка DPI: " + cls + (msg != null ? " (" + msg + ")" : "");
    }

    private static Object getWindowManagerService() throws Exception {
        Class<?> wmg = Class.forName("android.view.WindowManagerGlobal");
        Method getWm = wmg.getDeclaredMethod("getWindowManagerService");
        getWm.setAccessible(true);
        Object wm = getWm.invoke(null);
        if (wm == null) {
            throw new IllegalStateException("IWindowManager is null");
        }
        return wm;
    }

    private static Method findMethod(Class<?> cls, String name, int paramCount) {
        for (Method m : cls.getMethods()) {
            if (m.getName().equals(name) && m.getParameterTypes().length == paramCount) {
                m.setAccessible(true);
                return m;
            }
        }
        for (Method m : cls.getDeclaredMethods()) {
            if (m.getName().equals(name) && m.getParameterTypes().length == paramCount) {
                m.setAccessible(true);
                return m;
            }
        }
        return null;
    }
}
