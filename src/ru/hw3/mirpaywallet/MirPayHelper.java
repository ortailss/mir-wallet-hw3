package ru.hw3.mirpaywallet;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.nfc.NfcAdapter;
import android.nfc.cardemulation.CardEmulation;
import android.nfc.cardemulation.HostApduService;
import android.provider.Settings;
import android.widget.Toast;

import java.util.List;

public final class MirPayHelper {
    public static final String MIR_PAY_PKG = "ru.nspk.mirpay";

    public enum Status {
        READY,
        NOT_INSTALLED,
        NFC_UNSUPPORTED,
        NFC_DISABLED,
        NOT_DEFAULT_PAYMENT
    }

    public static boolean isMirPayInstalled(Context ctx) {
        try {
            ctx.getPackageManager().getPackageInfo(MIR_PAY_PKG, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    public static ComponentName findMirPayHceService(Context ctx) {
        Intent intent = new Intent(HostApduService.SERVICE_INTERFACE);
        intent.setPackage(MIR_PAY_PKG);
        List<ResolveInfo> list = ctx.getPackageManager().queryIntentServices(intent, 0);
        if (list != null && !list.isEmpty()) {
            ResolveInfo ri = list.get(0);
            if (ri.serviceInfo != null) {
                return new ComponentName(ri.serviceInfo.packageName, ri.serviceInfo.name);
            }
        }
        return null;
    }

    public static Status getStatus(Context ctx) {
        if (!isMirPayInstalled(ctx)) {
            return Status.NOT_INSTALLED;
        }
        NfcAdapter adapter = NfcAdapter.getDefaultAdapter(ctx);
        if (adapter == null) {
            return Status.NFC_UNSUPPORTED;
        }
        if (!adapter.isEnabled()) {
            return Status.NFC_DISABLED;
        }
        ComponentName hce = findMirPayHceService(ctx);
        if (hce != null) {
            try {
                CardEmulation ce = CardEmulation.getInstance(adapter);
                if (ce != null && !ce.isDefaultServiceForCategory(hce, CardEmulation.CATEGORY_PAYMENT)) {
                    return Status.NOT_DEFAULT_PAYMENT;
                }
            } catch (Throwable ignored) {
                // Some HarmonyOS builds restrict querying; assume ready if NFC is on.
            }
        }
        return Status.READY;
    }

    public static boolean launchMirPay(Context ctx) {
        Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(MIR_PAY_PKG);
        if (launch == null) {
            Toast.makeText(ctx, "Установите Mir Pay (ru.nspk.mirpay)", Toast.LENGTH_LONG).show();
            return false;
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            ctx.startActivity(launch);
            return true;
        } catch (Throwable t) {
            Toast.makeText(ctx, "Не удалось открыть Mir Pay", Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    public static boolean requestSetDefaultPayment(Activity activity) {
        ComponentName hce = findMirPayHceService(activity);
        if (hce == null) {
            Toast.makeText(activity, "Mir Pay не установлен или не найден HCE-сервис", Toast.LENGTH_LONG).show();
            return false;
        }
        if (DpiHelper.hasWriteSecureSettings(activity)) {
            try {
                Settings.Secure.putString(
                        activity.getContentResolver(),
                        "nfc_payment_default_component",
                        hce.flattenToString());
                Settings.Secure.putInt(
                        activity.getContentResolver(),
                        "nfc_payment_foreground",
                        0);
                Toast.makeText(activity, "Mir Pay назначен основным NFC!", Toast.LENGTH_SHORT).show();
                return true;
            } catch (Throwable ignored) {
            }
        }
        try {
            Intent intent = new Intent(CardEmulation.ACTION_CHANGE_DEFAULT);
            intent.putExtra(CardEmulation.EXTRA_CATEGORY, CardEmulation.CATEGORY_PAYMENT);
            intent.putExtra(CardEmulation.EXTRA_SERVICE_COMPONENT, hce);
            activity.startActivity(intent);
            return true;
        } catch (Throwable ignored) {
        }
        openNfcPaymentSettings(activity);
        return false;
    }

    public static void openNfcPaymentSettings(Context ctx) {
        String[] actions = {
            Settings.ACTION_NFC_PAYMENT_SETTINGS,
            Settings.ACTION_NFC_SETTINGS
        };
        for (String action : actions) {
            try {
                Intent intent = new Intent(action);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(intent);
                return;
            } catch (Throwable ignored) {
            }
        }
        Toast.makeText(ctx, "Откройте Настройки → Другие подключения → NFC на часах", Toast.LENGTH_LONG).show();
    }
}
