/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.misc;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;
import android.text.TextUtils;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Fix Spotify login: Spotify's own sign-in page in place of the Spotify app.
 *
 * <p>Add to Spotify signs in through the Spotify app and nothing else. TikTok's copy of the Spotify
 * auth SDK lives in the music feature dex ({@code libdex_df_music_dsp.so}, which the patcher can't
 * reach). It sends {@link #START_AUTH_FLOW} to the Spotify app for result {@link #REQUEST_CODE},
 * and the app checks the caller's signing key against the one Spotify has on file for TikTok's
 * client id. A patched TikTok carries another key, so the app turns it down, and the SDK's only
 * other route is the Play Store page.
 *
 * <p>The hook is TikTok's startActivityForResult wrapper in the main dex, which the hand-off goes
 * through. For that one request it opens Spotify's authorize page with the request's client id,
 * redirect, scopes and state in a WebView, then gives the SDK's LoginActivity what the Spotify app
 * would have: result OK with a {@code REPLY} bundle holding the code, or an {@code ERROR}. The
 * redirect is an https page on www.tiktok.com, which the WebView stops at, and TikTok trades the
 * code on its server as it does after the app. Without the Spotify app installed the SDK never
 * gets this far and opens the Play Store, as it does unpatched.
 *
 * <p>Before the hand-off the SDK checks the installed Spotify app's signing certificate against
 * Spotify's own (the SSO route in {@code X/1nfJ} on 48.1.3), so a patched or re-signed Spotify
 * counts as no Spotify at all and the SDK's last route opens Spotify's Play Store page (#569).
 * That page goes out through TikTok's startActivity wrapper, where
 * {@link #signInInsteadOfStore} reads the SDK's request back out of LoginActivity and opens the
 * same web page instead.
 */
@SuppressWarnings("unused")
public final class SpotifyWebLogin {
    static final String START_AUTH_FLOW = "com.spotify.sso.action.START_AUTH_FLOW";
    static final int REQUEST_CODE = 1138;
    static final String AUTHORIZE_PAGE = "https://accounts.spotify.com/authorize";
    /** The SDK's resultCode for an error reply, beside Activity's OK (-1) and canceled (0). */
    static final int RESULT_ERROR = -2;
    /** The SDK's sign-in activity, the only caller whose Play Store page is taken. */
    static final String LOGIN_ACTIVITY = "com.spotify.sdk.android.auth.LoginActivity";
    static final String SPOTIFY = "com.spotify.music";
    /** The Spotify builds the SDK hands its sign-in to, in the order it tries them. */
    static final String[] SPOTIFY_BUILDS = {SPOTIFY + ".debug", SPOTIFY + ".canary", SPOTIFY + ".partners", SPOTIFY};

    private SpotifyWebLogin() {
    }

    /**
     * Called first in TikTok's startActivity wrapper. True when this was the SDK's Play Store
     * page for Spotify while a Spotify app is installed, which means the SDK turned that app down,
     * and Spotify's sign-in page took its place, so the wrapper returns without opening the store.
     */
    public static boolean signInInsteadOfStore(Activity activity, Intent intent) {
        if (activity == null || !LOGIN_ACTIVITY.equals(activity.getClass().getName())
                || !isSpotifyStorePage(intent)) {
            return false;
        }
        try {
            String app = installedSpotify(activity.getPackageManager());
            if (app == null) {
                Logger.printDebug(() -> "Spotify sign-in: no Spotify app, opening the Play Store page");
                return false;
            }
            Intent request = handOffFor(activity);
            Uri page = request == null ? null : authorizePage(request);
            LoginHold hold = page == null ? null : LoginHold.of(activity);
            if (hold == null) {
                Logger.printDebug(() -> "Spotify sign-in: " + app + " turned down, request not readable, opening the Play Store page");
                return false;
            }
            // The SDK finishes LoginActivity as soon as the store page is out. Without its
            // LoginActivity it has nothing to finish, and onActivityResult puts it back.
            hold.release();
            try {
                show(activity, page, Uri.parse(request.getStringExtra("REDIRECT_URI")));
            } catch (RuntimeException ex) {
                hold.restore(activity);
                throw ex;
            }
            Logger.printDebug(() -> "Spotify sign-in: " + app + " turned down, opening Spotify's sign-in page");
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "Spotify web sign-in failed to replace the Play Store page", ex);
            return false;
        }
    }

    /** Spotify's Play Store page, as a web link or a market link. */
    static boolean isSpotifyStorePage(Intent intent) {
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction())) return false;
        Uri data = intent.getData();
        if (data == null || data.isOpaque()) return false;
        boolean web = ("https".equals(data.getScheme()) || "http".equals(data.getScheme()))
                && "play.google.com".equalsIgnoreCase(data.getHost())
                && "/store/apps/details".equals(data.getPath());
        boolean market = "market".equals(data.getScheme()) && "details".equals(data.getHost());
        return (web || market) && SPOTIFY.equals(data.getQueryParameter("id"));
    }

    /** The first Spotify build that takes the SDK's sign-in, as the SDK looks for one, or null. */
    static String installedSpotify(PackageManager packages) {
        for (String app : SPOTIFY_BUILDS) {
            if (new Intent(START_AUTH_FLOW).setPackage(app).resolveActivity(packages) != null) return app;
        }
        return null;
    }

    /** The hand-off the SDK would have sent the Spotify app, from the request LoginActivity was started with. */
    @SuppressWarnings("deprecation")
    static Intent handOffFor(Activity login) {
        Intent started = login.getIntent();
        Bundle extra = started == null ? null : started.getBundleExtra("EXTRA_AUTH_REQUEST");
        if (extra == null) return null;
        extra.setClassLoader(login.getClass().getClassLoader());
        Object request = extra.getParcelable("request");
        return request instanceof Parcelable ? handOffFrom((Parcelable) request) : null;
    }

    /**
     * The START_AUTH_FLOW request for an AuthorizationRequest, read through the SDK's own parcel:
     * the client id, response type, redirect and state as strings, then the scopes.
     */
    static Intent handOffFrom(Parcelable request) {
        Parcel parcel = Parcel.obtain();
        try {
            request.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            Intent handOff = new Intent(START_AUTH_FLOW);
            handOff.putExtra("CLIENT_ID", parcel.readString());
            handOff.putExtra("RESPONSE_TYPE", parcel.readString());
            handOff.putExtra("REDIRECT_URI", parcel.readString());
            handOff.putExtra("STATE", parcel.readString());
            handOff.putExtra("SCOPES", parcel.createStringArray());
            return handOff;
        } finally {
            parcel.recycle();
        }
    }

    /**
     * The field of the SDK's sign-in client that holds the LoginActivity a finished route closes:
     * an instance field of LoginActivity's own type, holding that very activity, on an object
     * LoginActivity keeps. Found by shape, since the music feature dex renames both.
     */
    static final class LoginHold {
        final Object client;
        final Field loginField;

        private LoginHold(Object client, Field loginField) {
            this.client = client;
            this.loginField = loginField;
        }

        static LoginHold of(Activity login) throws IllegalAccessException {
            for (Field holder : login.getClass().getDeclaredFields()) {
                if (Modifier.isStatic(holder.getModifiers()) || holder.getType().isPrimitive()) continue;
                holder.setAccessible(true);
                Object client = holder.get(login);
                if (client == null) continue;
                for (Field candidate : client.getClass().getDeclaredFields()) {
                    int modifiers = candidate.getModifiers();
                    if (Modifier.isStatic(modifiers) || Modifier.isFinal(modifiers)
                            || candidate.getType() != login.getClass()) continue;
                    candidate.setAccessible(true);
                    if (candidate.get(client) == login) return new LoginHold(client, candidate);
                }
            }
            return null;
        }

        void release() throws IllegalAccessException {
            loginField.set(client, null);
        }

        void restore(Activity login) throws IllegalAccessException {
            loginField.set(client, login);
        }
    }

    /**
     * Called first in TikTok's startActivityForResult wrapper. True when this was Spotify's
     * sign-in hand-off and the web page took it, so the wrapper returns without starting it.
     */
    public static boolean openInstead(int requestCode, Activity activity, Intent intent) {
        if (requestCode != REQUEST_CODE || activity == null || intent == null
                || !START_AUTH_FLOW.equals(intent.getAction())) {
            return false;
        }
        try {
            Uri page = authorizePage(intent);
            if (page == null) {
                Logger.printInfo(() -> "Spotify sign-in request not understood, handing it to the app");
                return false;
            }
            show(activity, page, Uri.parse(intent.getStringExtra("REDIRECT_URI")));
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "Spotify web sign-in failed to open", ex);
            return false;
        }
    }

    /**
     * Spotify's authorize page for the request the SDK built for its app, or null when the
     * request lacks what the page needs or asks for anything but a code.
     */
    static Uri authorizePage(Intent request) {
        String client = request.getStringExtra("CLIENT_ID");
        String redirect = request.getStringExtra("REDIRECT_URI");
        String type = request.getStringExtra("RESPONSE_TYPE");
        if (TextUtils.isEmpty(client) || TextUtils.isEmpty(redirect) || !"code".equals(type)) return null;
        Uri.Builder page = Uri.parse(AUTHORIZE_PAGE).buildUpon()
                .appendQueryParameter("client_id", client)
                .appendQueryParameter("response_type", type)
                .appendQueryParameter("redirect_uri", redirect);
        String[] scopes = request.getStringArrayExtra("SCOPES");
        if (scopes != null && scopes.length > 0) page.appendQueryParameter("scope", TextUtils.join(" ", scopes));
        String state = request.getStringExtra("STATE");
        if (state != null) page.appendQueryParameter("state", state);
        return page.build();
    }

    /** Whether {@code url} is the request's redirect: same scheme, host and path, any query. */
    static boolean isRedirect(Uri url, Uri redirect) {
        return url != null && redirect != null
                && TextUtils.equals(url.getScheme(), redirect.getScheme())
                && url.getHost() != null && url.getHost().equalsIgnoreCase(redirect.getHost())
                && TextUtils.equals(trimSlash(url.getPath()), trimSlash(redirect.getPath()));
    }

    private static String trimSlash(String path) {
        return path != null && path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
    }

    /** What the Spotify app would have answered with, given where the page redirected. */
    static Reply replyFor(Uri landed) {
        String code = landed.getQueryParameter("code");
        if (!TextUtils.isEmpty(code)) {
            Bundle reply = new Bundle();
            reply.putString("RESPONSE_TYPE", "code");
            reply.putString("AUTHORIZATION_CODE", code);
            reply.putString("STATE", landed.getQueryParameter("state"));
            return new Reply(Activity.RESULT_OK, new Intent().putExtra("REPLY", reply));
        }
        String error = landed.getQueryParameter("error");
        return new Reply(RESULT_ERROR, new Intent().putExtra("ERROR", TextUtils.isEmpty(error) ? "Unknown error" : error));
    }

    static final class Reply {
        final int resultCode;
        final Intent data;

        Reply(int resultCode, Intent data) {
            this.resultCode = resultCode;
            this.data = data;
        }
    }

    private static void show(Activity activity, Uri page, Uri redirect) {
        Dialog dialog = new Dialog(activity, android.R.style.Theme_DeviceDefault_NoActionBar);
        WebView web = new WebView(activity);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        boolean[] answered = {false};
        WebViewClient client = new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return land(request.getUrl());
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                // A redirect the client wasn't asked about still starts a page here.
                if (url != null && land(Uri.parse(url))) view.stopLoading();
            }

            private boolean land(Uri url) {
                if (!isRedirect(url, redirect)) return false;
                if (!answered[0]) {
                    answered[0] = true;
                    Reply reply = replyFor(url);
                    Logger.printInfo(() -> "Spotify web sign-in answered " + reply.resultCode);
                    dialog.dismiss();
                    Utils.runOnMainThread(() -> deliver(activity, reply));
                }
                return true;
            }
        };
        web.setWebViewClient(client);
        dialog.setOnDismissListener(closed -> {
            Utils.runOnMainThread(web::destroy);
            if (!answered[0]) {
                answered[0] = true;
                Utils.runOnMainThread(() -> deliver(activity, new Reply(Activity.RESULT_CANCELED, null)));
            }
        });
        dialog.setContentView(web, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.show();
        if (!loadPastTikTokHooks(web, client, page.toString())) web.loadUrl(page.toString());
    }

    /**
     * Gives the page and its client straight to the WebView's own provider. TikTok wraps every
     * WebView's provider in a proxy ({@code WebViewHooker} on 48.1.3) whose delegates send a page
     * from another site to a Custom Tab, so Spotify's sign-in left this dialog for the browser,
     * twice, and the dialog stayed black (#569). The proxy keeps the provider it wraps in a field.
     * False when the WebView isn't wrapped that way, and the caller loads the page as usual.
     */
    static boolean loadPastTikTokHooks(WebView web, WebViewClient client, String url) {
        try {
            Object provider = providerOf(web);
            if (provider == null || !Proxy.isProxyClass(provider.getClass())) return false;
            Object real = wrappedProvider(Proxy.getInvocationHandler(provider));
            if (real == null) {
                Logger.printInfo(() -> "Spotify sign-in: the WebView's wrapper holds no provider, loading through it");
                return false;
            }
            Method setClient = real.getClass().getMethod("setWebViewClient", WebViewClient.class);
            Method load = real.getClass().getMethod("loadUrl", String.class);
            // The provider class comes from the WebView package and needn't be public.
            setClient.setAccessible(true);
            load.setAccessible(true);
            setClient.invoke(real, client);
            load.invoke(real, url);
            Logger.printDebug(() -> "Spotify sign-in page opened past TikTok's WebView hooks");
            return true;
        } catch (Exception | LinkageError ex) {
            Logger.printException(() -> "Spotify sign-in could not reach the WebView's own provider", ex);
            return false;
        }
    }

    /** The WebView's provider, read the way TikTok's own hook reads WebViewFactory when a plain read is refused. */
    private static Object providerOf(WebView web) throws ReflectiveOperationException {
        Field field;
        try {
            field = WebView.class.getDeclaredField("mProvider");
        } catch (NoSuchFieldException refused) {
            Method declaredField = Class.class.getDeclaredMethod("getDeclaredField", String.class);
            field = (Field) declaredField.invoke(WebView.class, "mProvider");
        }
        if (field == null) return null;
        field.setAccessible(true);
        return field.get(web);
    }

    /** The provider a proxy's handler wraps: its {@code real} field, or failing that any field holding a WebViewProvider. */
    static Object wrappedProvider(InvocationHandler handler) throws IllegalAccessException {
        Object found = null;
        for (Class<?> type = handler.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) continue;
                field.setAccessible(true);
                Object value = field.get(handler);
                if (value == null || !isWebViewProvider(value.getClass())) continue;
                if ("real".equals(field.getName())) return value;
                if (found == null) found = value;
            }
        }
        return found;
    }

    private static boolean isWebViewProvider(Class<?> type) {
        for (Class<?> at = type; at != null; at = at.getSuperclass()) {
            for (Class<?> face : at.getInterfaces()) {
                if ("android.webkit.WebViewProvider".equals(face.getName())) return true;
            }
        }
        return false;
    }

    /** Hands {@code reply} to the LoginActivity that asked, the way Android returns a result. */
    static void deliver(Activity activity, Reply reply) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        try {
            Method onResult = Activity.class.getDeclaredMethod("onActivityResult", int.class, int.class, Intent.class);
            onResult.setAccessible(true);
            onResult.invoke(activity, REQUEST_CODE, reply.resultCode, reply.data);
        } catch (Exception ex) {
            Logger.printException(() -> "Spotify web sign-in couldn't return its answer", ex);
        }
    }
}
