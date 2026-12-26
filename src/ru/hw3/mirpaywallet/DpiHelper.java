package ru.hw3.mirpaywallet;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Process;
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
        if (targetDpi < 120 || targetDpi > 480) {
            return new Result(false, "Недопустимый DPI: " + targetDpi);
        }
        if (!hasWriteSecureSettings(ctx)) {
            return new Result(false, "Нет прав DPI. Запустите установщик M-Кошелёк с галочкой прав.");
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
            return new Result(false, "Смена DPI не поддерживается на этой прошивке");
        } catch (Throwable t) {
            return new Result(false, formatError(t));
        }
    }

    public static Result resetDpi(Context ctx) {
        if (!hasWriteSecureSettings(ctx)) {
            return new Result(false, "Нет прав DPI. Запустите установщик M-Кошелёк с галочкой прав.");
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
            return new Result(false, "Сброс DPI не поддерживается на этой прошивке");
        } catch (Throwable t) {
            return new Result(false, formatError(t));
        }
    }

    private static String formatError(Throwable t) {
        Throwable cause = (t instanceof InvocationTargetException && t.getCause() != null)
                ? t.getCause() : t;
        if (cause instanceof NoSuchMethodException || cause instanceof NoSuchFieldException) {
            return "Нужны системные права (запустите установщик M-Кошелёк)";
        }
        String cls = cause.getClass().getSimpleName();
        String msg = cause.getMessage();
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
