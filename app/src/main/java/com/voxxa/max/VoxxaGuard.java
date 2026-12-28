package com.voxxa.max;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.provider.Settings;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Integrity & Anti-Tamper helper backed by native libvoxxa_guard.so.
 * Also provides stable Device ID hashing for future 1-Device-1-Key licensing.
 */
public final class VoxxaGuard {

    private static boolean sLoaded = false;

    static {
        try {
            System.loadLibrary("voxxa_guard");
            sLoaded = true;
        } catch (Throwable ignored) {
            sLoaded = false;
        }
    }

    private VoxxaGuard() {}

    private static native int nativeVerifyIntegrity(String certSha256, boolean isDebugBuild);

    public static boolean verifyApp(Context ctx) {
        if (!sLoaded) return false;
        boolean isDebug = (ctx.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        String certHex = getSigningCertSha256(ctx);
        int code = nativeVerifyIntegrity(certHex, isDebug);
        return code == 0;
    }

    @SuppressLint("HardwareIds")
    public static String getDeviceLockId(Context ctx) {
        String androidId = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.ANDROID_ID);
        String raw = (androidId == null ? "unknown" : androidId) + "|" + Build.BOARD + "|" + Build.MODEL;
        return sha256Hex(raw.getBytes(StandardCharsets.UTF_8)).substring(0, 16);
    }

    @SuppressWarnings("deprecation")
    private static String getSigningCertSha256(Context ctx) {
        try {
            PackageManager pm = ctx.getPackageManager();
            String pkg = ctx.getPackageName();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES);
                if (pi.signingInfo == null) return "";
                Signature[] sigs = pi.signingInfo.hasMultipleSigners()
                        ? pi.signingInfo.getApkContentsSigners()
                        : pi.signingInfo.getSigningCertificateHistory();
                if (sigs != null && sigs.length > 0) {
                    return sha256Hex(sigs[0].toByteArray());
                }
            } else {
                PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES);
                if (pi.signatures != null && pi.signatures.length > 0) {
                    return sha256Hex(pi.signatures[0].toByteArray());
                }
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(data);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02X", b & 0xFF));
            }
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }
}
