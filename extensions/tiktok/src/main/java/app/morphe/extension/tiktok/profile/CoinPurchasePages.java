/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.profile;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URLDecoder;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;

/**
 * TikTok's coin purchase pages (#565), closed as they open while {@code Hide coin purchases} is on.
 *
 * <p>There are two. The Get Coins page that Balance links to is a web page in TikTok's Spark
 * container, on the wallet app's recharge address or the unified wallet's coin store. The other is the pay SDK's own native page, a
 * full screen or a sheet, which lists the store's coin packages (and sits on loading placeholders
 * when the store has none to give). Either one closes before it draws, with a short note. Nothing is
 * bought, refused or sent, and the coins you have, Balance itself, gifts and earnings stay as they
 * are.
 */
@SuppressWarnings("unused")
public final class CoinPurchasePages {
    private static final String HOOK_FAMILY = "coin purchase pages";
    private static final String SPARK_CONTEXT = "com.bytedance.hybrid.spark.SparkContext";
    /** The wallet app's starting route when Balance opens it; every other recharge route sells coins. */
    private static final String BALANCE_ROUTE = "/wallet/home";
    private static final String FULL_PAGE = "FULL_PAGE";

    private CoinPurchasePages() {
    }

    /**
     * Called by SparkActivity right after its super.onCreate. True means the page was a coin
     * purchase page and is finishing, so onCreate returns without building it.
     */
    public static boolean closeSparkPage(Activity activity) {
        HookStatus.bound(HOOK_FAMILY, "spark page");
        if (activity == null || !Settings.HIDE_COIN_PURCHASES.get()) return false;
        String page = sparkPageUrl(activity);
        if (!isCoinPurchasePage(page)) {
            Logger.printDebug(() -> "Left the Spark page open: " + pageForLog(page));
            return false;
        }
        Logger.printInfo(() -> "Closed the coin purchase web page " + pageForLog(page));
        activity.finish();
        tellClosed();
        return true;
    }

    /**
     * Called by the pay SDK's recharge page (RechargeFragment) right after its super.onViewCreated.
     * The full screen version finishes its activity, and the sheet version dismisses its sheet.
     */
    public static void closeRechargePage(Object fragment) {
        HookStatus.bound(HOOK_FAMILY, "recharge page");
        if (fragment == null || !Settings.HIDE_COIN_PURCHASES.get()) return;
        boolean fullPage = FULL_PAGE.equals(uiType(fragment));
        // Posted, so the fragment manager isn't asked to remove a fragment it is still adding.
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                if (!fullPage && dismissSheet(fragment)) {
                    Logger.printInfo(() -> "Closed the coin purchase sheet");
                    tellClosed();
                    return;
                }
                Object host = call(fragment, "getActivity");
                if (fullPage && host instanceof Activity && !((Activity) host).isFinishing()) {
                    ((Activity) host).finish();
                    Logger.printInfo(() -> "Closed the coin purchase page");
                    tellClosed();
                    return;
                }
                Logger.printInfo(() -> "Left a coin purchase page open: no sheet or page of its own to close");
            } catch (RuntimeException problem) {
                Logger.printException(() -> "Could not close the coin purchase page", problem);
            }
        });
    }

    /**
     * Whether a page address is one of TikTok's coin purchase pages: a TikTok page on the unified
     * wallet's coin store ({@code /web-inapp/unified-wallet/coin/iap}, Get Coins on 48.1.3), or on a
     * {@code recharge} path whose wallet route (its {@code flag}) is a recharge route or none, which
     * leaves out Balance ({@code flag=/wallet/home}, and {@code /web-inapp/wallet-main/balance} on
     * 48.1.3). An {@code aweme://} or {@code sslocal://} link is read for the page it wraps.
     */
    static boolean isCoinPurchasePage(String url) {
        String page = innerPage(url);
        if (page == null) return false;
        String path = tikTokPath(page);
        if (path == null) return false;
        if (hasSegments(path, "coin", "iap")) return true;
        if (!hasSegment(path, "recharge")) return false;
        String route = queryParameter(queryOf(page), "flag");
        if (route == null || route.trim().isEmpty()) return true;
        String routeLower = route.trim().toLowerCase(Locale.ROOT);
        return !routeLower.equals(BALANCE_ROUTE) && routeLower.contains("recharge");
    }

    /**
     * Whether an address opens TikTok's wallet, the page Balance opens (#194): a TikTok web page
     * with a wallet folder in its path ({@code /falcon/main/wallet/recharge}, {@code /wallet_v2/})
     * or a wallet route in its {@code flag}, or an app link to a wallet page
     * ({@code aweme://pipo/wallet/entry}). The Get Coins page is a coin purchase page, not the
     * wallet, and {@code creator_wallet} or {@code refund_wallet} are other pages.
     */
    static boolean isWalletPage(String url) {
        if (url == null) return false;
        String address = url.trim();
        String page = innerPage(address);
        if (page == null) {
            int schemeEnd = address.indexOf("://");
            if (schemeEnd <= 0) return false;
            return hasWalletSegment("/" + withoutQuery(address.substring(schemeEnd + 3)).toLowerCase(Locale.ROOT));
        }
        String path = tikTokPath(page);
        if (path == null) return false;
        String route = queryParameter(queryOf(page), "flag");
        boolean walletRoute = route != null && route.trim().toLowerCase(Locale.ROOT).startsWith("/wallet");
        return (walletRoute || hasWalletSegment(path)) && !isCoinPurchasePage(page);
    }

    /** A web page's path in lower case when the page is on a TikTok host, else null. */
    private static String tikTokPath(String page) {
        String location = withoutQuery(page.substring(page.indexOf("://") + 3));
        int slash = location.indexOf('/');
        String host = (slash < 0 ? location : location.substring(0, slash)).toLowerCase(Locale.ROOT);
        int userEnd = host.lastIndexOf('@');
        if (userEnd >= 0) host = host.substring(userEnd + 1);
        int portStart = host.indexOf(':');
        if (portStart >= 0) host = host.substring(0, portStart);
        if (!isTikTokHost(host)) return null;
        return slash < 0 ? "" : location.substring(slash).toLowerCase(Locale.ROOT);
    }

    /**
     * A path with a {@code wallet} folder, or one named {@code wallet_} or {@code wallet-} something
     * ({@code wallet_v2}, {@code wallet-main}, where 48.1.3's Balance page lives).
     */
    private static boolean hasWalletSegment(String path) {
        for (String part : path.split("/")) {
            if (part.equals("wallet") || part.startsWith("wallet_") || part.startsWith("wallet-")) return true;
        }
        return false;
    }

    /**
     * The web page an address shows: the address itself when it's http or https, else the page an
     * {@code aweme://} or {@code sslocal://} link carries in its {@code url} parameter, read up to
     * four links deep. Null when there's none.
     */
    static String innerPage(String url) {
        String page = url == null ? null : url.trim();
        for (int depth = 0; page != null && !page.isEmpty() && depth < 4; depth++) {
            int schemeEnd = page.indexOf("://");
            if (schemeEnd <= 0) return null;
            String scheme = page.substring(0, schemeEnd).toLowerCase(Locale.ROOT);
            if (scheme.equals("http") || scheme.equals("https")) return page;
            page = queryParameter(queryOf(page), "url");
        }
        return null;
    }

    private static String withoutQuery(String address) {
        int cut = address.length();
        for (char stop : new char[]{'?', '#'}) {
            int at = address.indexOf(stop);
            if (at >= 0 && at < cut) cut = at;
        }
        return address.substring(0, cut);
    }

    private static String queryOf(String address) {
        int fragmentStart = address.indexOf('#');
        String rest = fragmentStart >= 0 ? address.substring(0, fragmentStart) : address;
        int queryStart = rest.indexOf('?');
        return queryStart < 0 ? "" : rest.substring(queryStart + 1);
    }

    private static boolean isTikTokHost(String host) {
        for (String domain : new String[]{"tiktokv.com", "tiktokv.us", "tiktokv.eu", "tiktok.com"}) {
            if (host.equals(domain) || host.endsWith("." + domain)) return true;
        }
        return false;
    }

    private static boolean hasSegment(String path, String segment) {
        for (String part : path.split("/")) {
            if (part.equals(segment)) return true;
        }
        return false;
    }

    /** A path holding {@code first} with {@code second} right after it, as in {@code /coin/iap}. */
    private static boolean hasSegments(String path, String first, String second) {
        String[] parts = path.split("/");
        for (int at = 0; at + 1 < parts.length; at++) {
            if (parts[at].equals(first) && parts[at + 1].equals(second)) return true;
        }
        return false;
    }

    private static String queryParameter(String query, String name) {
        for (String pair : query.split("&")) {
            int equals = pair.indexOf('=');
            String key = equals < 0 ? pair : pair.substring(0, equals);
            if (!name.equals(decode(key))) continue;
            return equals < 0 ? "" : decode(pair.substring(equals + 1));
        }
        return null;
    }

    private static String decode(String text) {
        try {
            return URLDecoder.decode(text, "UTF-8");
        } catch (Exception malformed) {
            return text;
        }
    }

    /**
     * The web page's host and path, plus the wallet route in its {@code flag}, for the log. The
     * rest of the query can carry tokens, so it stays out.
     */
    static String pageForLog(String url) {
        String page = innerPage(url);
        if (page == null) return url == null ? "(none)" : "(no web page)";
        String route = queryParameter(queryOf(page), "flag");
        return withoutQuery(page) + (route == null ? "" : " flag=" + route);
    }

    private static void tellClosed() {
        Utils.showToastShort(L10n.t("Hide coin purchases closed this page"));
    }

    private static String sparkPageUrl(Activity activity) {
        Object context = typedField(activity, SPARK_CONTEXT);
        Object url = field(context, "url");
        if (url instanceof String && !((String) url).isEmpty()) return (String) url;
        Object fullUrl = field(context, "fullUrl");
        return fullUrl instanceof String ? (String) fullUrl : null;
    }

    private static String uiType(Object fragment) {
        Object arguments = call(fragment, "getArguments");
        return arguments instanceof Bundle ? ((Bundle) arguments).getString("ui_type") : null;
    }

    /** Dismisses the nearest dialog fragment the page sits in. */
    private static boolean dismissSheet(Object fragment) {
        Object current = call(fragment, "getParentFragment");
        for (int depth = 0; current != null && depth < 4; depth++) {
            if (isDialogFragment(current.getClass())) {
                call(current, "dismissAllowingStateLoss");
                return true;
            }
            current = call(current, "getParentFragment");
        }
        return false;
    }

    private static boolean isDialogFragment(Class<?> type) {
        for (Class<?> at = type; at != null; at = at.getSuperclass()) {
            if (at.getName().equals("androidx.fragment.app.DialogFragment")) return true;
        }
        return false;
    }

    private static Object call(Object target, String name) {
        if (target == null) return null;
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Method method = type.getDeclaredMethod(name);
                method.setAccessible(true);
                return method.invoke(target);
            } catch (NoSuchMethodException ignored) {
                // Continue up the class hierarchy.
            } catch (ReflectiveOperationException | RuntimeException problem) {
                Logger.printDebug(() -> "CoinPurchasePages: " + name + " failed: " + problem);
                return null;
            }
        }
        return null;
    }

    private static Object typedField(Object target, String typeName) {
        if (target == null) return null;
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            for (Field candidate : type.getDeclaredFields()) {
                if (typeName.equals(candidate.getType().getName())) return read(candidate, target);
            }
        }
        return null;
    }

    private static Object field(Object target, String name) {
        if (target == null) return null;
        for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
            try {
                return read(type.getDeclaredField(name), target);
            } catch (NoSuchFieldException ignored) {
                // Continue up the class hierarchy.
            }
        }
        return null;
    }

    private static Object read(Field field, Object target) {
        try {
            field.setAccessible(true);
            return field.get(target);
        } catch (ReflectiveOperationException | RuntimeException problem) {
            return null;
        }
    }
}
