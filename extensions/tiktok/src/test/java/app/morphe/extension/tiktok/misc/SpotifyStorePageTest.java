package app.morphe.extension.tiktok.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.Dialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;

import com.spotify.sdk.android.auth.AuthorizationRequest;
import com.spotify.sdk.android.auth.LoginActivity;

import app.morphe.extension.shared.Utils;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowPackageManager;

/**
 * The Spotify SDK's last route on TikTok 48.1.3 (#569): when the installed Spotify app isn't
 * signed with Spotify's certificate, a patched or re-signed one, the SDK's SSO route gives up and
 * its Play Store route ({@code X/1nt6}) opens Spotify's store page from LoginActivity through
 * TikTok's startActivity wrapper, then finishes LoginActivity with an empty answer. With a Spotify
 * app installed, that page is swapped for Spotify's sign-in page, and the answer reaches
 * LoginActivity the way the Spotify app's would.
 */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 28)
public class SpotifyStorePageTest {
    private static final String CLIENT = "949ee5eac701483299bde049ac493baf";
    private static final String REDIRECT = "https://www.tiktok.com/third-party-oauth-redirect/music/spotify";
    private static final Uri STORE_PAGE = Uri.parse("https://play.google.com/store/apps/details?id=com.spotify.music");

    private ActivityController<LoginActivity> controller;

    @Before public void setUp() {
        Utils.setContext(RuntimeEnvironment.getApplication());
    }

    @After public void tearDown() {
        Dialog open = ShadowDialog.getLatestDialog();
        if (open != null && open.isShowing()) open.dismiss();
        if (controller != null) controller.pause().stop().destroy();
    }

    /** The request TikTok's Add to Spotify builds: a code for its client, no state. */
    private static AuthorizationRequest request(String responseType) {
        return new AuthorizationRequest(CLIENT, responseType, REDIRECT, null,
                new String[]{"user-library-modify", "playlist-modify-public"}, false, "tiktok_save");
    }

    /** LoginActivity as TikTok starts it: the request in a bundle under EXTRA_AUTH_REQUEST. */
    private LoginActivity login(AuthorizationRequest request) {
        Intent started = new Intent(RuntimeEnvironment.getApplication(), LoginActivity.class);
        if (request != null) {
            Bundle bundle = new Bundle();
            bundle.putParcelable("request", request);
            started.putExtra("EXTRA_AUTH_REQUEST", bundle);
        }
        controller = Robolectric.buildActivity(LoginActivity.class, started).setup();
        return controller.get();
    }

    /** A Spotify build that takes the SDK's sign-in hand-off, the way the phone would list it. */
    private static void install(String app) throws Exception {
        ComponentName sso = new ComponentName(app, "com.spotify.sso.AuthorizationActivity");
        ShadowPackageManager packages = shadowOf(RuntimeEnvironment.getApplication().getPackageManager());
        packages.addActivityIfNotPresent(sso);
        IntentFilter filter = new IntentFilter(SpotifyWebLogin.START_AUTH_FLOW);
        filter.addCategory(Intent.CATEGORY_DEFAULT);
        packages.addIntentFilterForActivity(sso, filter);
    }

    private static Intent storePage(Uri page) {
        return new Intent(Intent.ACTION_VIEW, page).setPackage("com.android.vending");
    }

    private static WebView page() {
        Dialog dialog = ShadowDialog.getLatestDialog();
        assertNotNull("no sign-in page opened", dialog);
        assertTrue(dialog.isShowing());
        View content = ((ViewGroup) dialog.findViewById(android.R.id.content)).getChildAt(0);
        assertTrue("the page isn't a WebView: " + content, content instanceof WebView);
        return (WebView) content;
    }

    @Test
    public void spotifysStorePageIsKnownInBothItsForms() {
        assertTrue(SpotifyWebLogin.isSpotifyStorePage(storePage(STORE_PAGE)));
        assertTrue(SpotifyWebLogin.isSpotifyStorePage(storePage(Uri.parse("market://details?id=com.spotify.music&referrer=x"))));
        assertFalse(SpotifyWebLogin.isSpotifyStorePage(storePage(Uri.parse("https://play.google.com/store/apps/details?id=com.spotify.lite"))));
        assertFalse(SpotifyWebLogin.isSpotifyStorePage(storePage(Uri.parse("https://play.google.com/store/search?q=com.spotify.music"))));
        assertFalse(SpotifyWebLogin.isSpotifyStorePage(storePage(Uri.parse("https://example.com/store/apps/details?id=com.spotify.music"))));
        assertFalse(SpotifyWebLogin.isSpotifyStorePage(new Intent(Intent.ACTION_SEND, STORE_PAGE)));
        assertFalse(SpotifyWebLogin.isSpotifyStorePage(null));
    }

    @Test
    public void theSpotifyBuildIsFoundTheWayTheSdkLooksForIt() throws Exception {
        assertNull(SpotifyWebLogin.installedSpotify(RuntimeEnvironment.getApplication().getPackageManager()));
        install("com.spotify.music.partners");
        assertEquals("com.spotify.music.partners",
                SpotifyWebLogin.installedSpotify(RuntimeEnvironment.getApplication().getPackageManager()));
    }

    @Test
    public void theRequestComesBackOutOfTheSdksParcel() {
        Intent handOff = SpotifyWebLogin.handOffFrom(request("code"));
        assertEquals(SpotifyWebLogin.START_AUTH_FLOW, handOff.getAction());
        assertEquals(CLIENT, handOff.getStringExtra("CLIENT_ID"));
        assertEquals("code", handOff.getStringExtra("RESPONSE_TYPE"));
        assertEquals(REDIRECT, handOff.getStringExtra("REDIRECT_URI"));
        assertNull(handOff.getStringExtra("STATE"));
        assertEquals(2, handOff.getStringArrayExtra("SCOPES").length);

        Uri page = SpotifyWebLogin.authorizePage(handOff);
        assertNotNull(page);
        assertEquals(CLIENT, page.getQueryParameter("client_id"));
        assertEquals(REDIRECT, page.getQueryParameter("redirect_uri"));
        assertEquals("user-library-modify playlist-modify-public", page.getQueryParameter("scope"));
    }

    @Test
    public void withoutASpotifyAppTheStorePageOpensAsBefore() {
        LoginActivity login = login(request("code"));
        assertFalse(SpotifyWebLogin.signInInsteadOfStore(login, storePage(STORE_PAGE)));
        assertSame("the SDK's client lost its LoginActivity", login, login.LL.LJ);
        assertNull(ShadowDialog.getLatestDialog());
    }

    @Test
    public void onlyLoginActivitysStorePageIsTaken() throws Exception {
        install("com.spotify.music");
        ActivityController<Activity> other = Robolectric.buildActivity(Activity.class).setup();
        try {
            assertFalse(SpotifyWebLogin.signInInsteadOfStore(other.get(), storePage(STORE_PAGE)));
        } finally {
            other.pause().stop().destroy();
        }
        LoginActivity login = login(request("code"));
        assertFalse(SpotifyWebLogin.signInInsteadOfStore(login, storePage(Uri.parse("https://play.google.com/store/apps/details?id=com.zhiliaoapp.musically"))));
        assertFalse(SpotifyWebLogin.signInInsteadOfStore(login, null));
        assertFalse(SpotifyWebLogin.signInInsteadOfStore(null, storePage(STORE_PAGE)));
        assertSame(login, login.LL.LJ);
        assertNull(ShadowDialog.getLatestDialog());
    }

    @Test
    public void aRequestThePageCantServeKeepsTheStorePage() throws Exception {
        install("com.spotify.music");
        LoginActivity token = login(request("token"));
        assertFalse(SpotifyWebLogin.signInInsteadOfStore(token, storePage(STORE_PAGE)));
        assertSame(token, token.LL.LJ);
        controller.pause().stop().destroy();

        LoginActivity bare = login(null);
        assertFalse(SpotifyWebLogin.signInInsteadOfStore(bare, storePage(STORE_PAGE)));
        assertNull(ShadowDialog.getLatestDialog());
    }

    @Test
    public void aTurnedDownSpotifyGetsTheSignInPageAndTheCodeReachesLoginActivity() throws Exception {
        install("com.spotify.music");
        LoginActivity login = login(request("code"));

        assertTrue(SpotifyWebLogin.signInInsteadOfStore(login, storePage(STORE_PAGE)));
        WebView web = page();
        Uri loaded = Uri.parse(shadowOf(web).getLastLoadedUrl());
        assertEquals("https://accounts.spotify.com/authorize", loaded.buildUpon().clearQuery().build().toString());
        assertEquals(CLIENT, loaded.getQueryParameter("client_id"));
        assertEquals("code", loaded.getQueryParameter("response_type"));
        assertEquals(REDIRECT, loaded.getQueryParameter("redirect_uri"));

        // The store route completes right after the store page is out; it must not close the page's LoginActivity.
        assertNull(login.LL.LJ);
        login.LL.complete();
        assertFalse("the store route's empty answer closed LoginActivity", login.isFinishing());

        shadowOf(web).getWebViewClient().onPageStarted(web, REDIRECT + "?code=AQBcode", null);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, login.results);
        assertEquals(SpotifyWebLogin.REQUEST_CODE, login.requestCode);
        assertEquals(Activity.RESULT_OK, login.resultCode);
        Bundle reply = login.data.getParcelableExtra("REPLY");
        assertNotNull(reply);
        assertEquals("AQBcode", reply.getString("AUTHORIZATION_CODE"));

        // onActivityResult gave the client its LoginActivity back, so the SDK can finish it with the code.
        assertSame(login, login.LL.LJ);
        login.LL.complete();
        assertTrue(login.isFinishing());
    }

    @Test
    public void closingThePageStillClosesLoginActivity() throws Exception {
        install("com.spotify.music");
        LoginActivity login = login(request("code"));
        assertTrue(SpotifyWebLogin.signInInsteadOfStore(login, storePage(STORE_PAGE)));
        login.LL.complete();

        ShadowDialog.getLatestDialog().dismiss();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, login.results);
        assertEquals(Activity.RESULT_CANCELED, login.resultCode);
        assertSame(login, login.LL.LJ);
    }
}
