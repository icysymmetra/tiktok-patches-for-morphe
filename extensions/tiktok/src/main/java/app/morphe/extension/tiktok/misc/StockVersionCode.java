/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.misc;

import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Parcel;
import android.os.Process;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;

/**
 * TikTok's version code as the store build has it, for TikTok's own reads of its package while
 * Hide Play Store update offer has raised the installed one.
 *
 * <p>The patch installs TikTok with the highest version code there is, so the Play Store never
 * offers its build over the patched one. TikTok's code reads that code back and sends it out: the
 * security SDK's bridge hands it to the SDK's native side, TikTok Shop's verification request
 * sends it as {@code manifest_version_code}, and crash reports and the network stack's build info
 * carry it. A version no TikTok build ever had was enough for Shop to show ERROR LOADING (#506).
 *
 * <p>The patch puts {@link #restore} right after every {@code getPackageInfo} call in TikTok's
 * code, which on 48.1.3 are the five in its cached self-package lookup and the one in its Android
 * 13 privacy proxy, so every Java read of the package goes through it. TikTok's own package comes
 * back as a copy carrying the code the patch read from the manifest before raising it. The
 * installed package keeps the raised code, which is the one the Play Store reads, and so does the
 * object the PackageManager handed over, which Android may share with later callers in the
 * process. What TikTok's native code reads for itself, from the APK on disk, is out of reach here.
 *
 * <p>No context is needed: TikTok's own package is the one installed under this process's uid
 * (TikTok declares no shared uid), so a read the security SDK makes before the extension has a
 * context is answered too.
 */
@SuppressWarnings("unused")
public final class StockVersionCode {
    /** The version code Hide Play Store update offer installs TikTok with. */
    static final int RAISED = Integer.MAX_VALUE;

    /** The manifest's version code before the patch raised it, or 0 without the patch. Tests set it. */
    static volatile int stock = patchedStock();

    private static volatile boolean logged;

    private StockVersionCode() {
    }

    /**
     * A stub. Hide Play Store update offer writes its body to return the version code it read from
     * TikTok's manifest before raising it. Without the patch it stays 0 and nothing is changed.
     */
    private static int patchedStock() {
        return 0;
    }

    /**
     * Right after each {@code PackageManager.getPackageInfo} in TikTok's code: TikTok's own
     * package, while it carries the raised code, comes back as a copy with the stock code. Any
     * other package, a code the patch didn't write and a null all come back as they were.
     */
    @Nullable
    @SuppressWarnings("deprecation")
    public static PackageInfo restore(@Nullable PackageInfo info) {
        final int code = stock;
        if (code <= 0 || info == null || info.versionCode != RAISED || !isOwn(info)) return info;
        PackageInfo answer;
        try {
            answer = copyOf(info);
        } catch (RuntimeException unparcelable) {
            // Never seen; a copy that fails still mustn't leave TikTok reading the raised code.
            Logger.printException(() -> "Stock version code: could not copy TikTok's package, changing it in place", unparcelable);
            answer = info;
        }
        setVersionCode(answer, code);
        if (!logged) {
            logged = true;
            Logger.printInfo(() -> "Stock version code: TikTok read its own version code as " + code);
        }
        return answer;
    }

    /** Whether {@code info} is TikTok's own package: the one installed under this process's uid. */
    static boolean isOwn(PackageInfo info) {
        return info.applicationInfo != null && info.applicationInfo.uid == Process.myUid();
    }

    /** A copy of {@code info} that can be changed without touching what the PackageManager handed out. */
    static PackageInfo copyOf(PackageInfo info) {
        Parcel parcel = Parcel.obtain();
        try {
            info.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            return PackageInfo.CREATOR.createFromParcel(parcel);
        } finally {
            parcel.recycle();
        }
    }

    @SuppressWarnings("deprecation")
    private static void setVersionCode(PackageInfo info, int code) {
        if (Build.VERSION.SDK_INT >= 28) {
            info.setLongVersionCode(code);
        } else {
            info.versionCode = code;
        }
    }
}
