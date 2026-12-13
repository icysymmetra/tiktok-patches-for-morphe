package com.spotify.sdk.android.auth;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/**
 * Test fixture for the Spotify SDK's LoginActivity as TikTok 48.1.3 carries it: it keeps a sign-in
 * client ({@code X/1nfJ}, field {@code LL}) whose {@code LJ} is the LoginActivity a finished route
 * closes, sets that field in onCreate and again in onActivityResult, and keeps every result it's
 * handed.
 */
public class LoginActivity extends Activity {
    public static final String _pnsPageId = "page";

    /** The SDK's sign-in client: the activity it was built with, and the one it finishes. */
    public static final class Client {
        public final Activity LIZ;
        public boolean LIZIZ;
        public LoginActivity LJ;

        Client(Activity activity) {
            LIZ = activity;
        }

        /** What a route's completion does: set the result and finish, if it still has a LoginActivity. */
        public void complete() {
            LIZIZ = false;
            if (LJ != null) {
                LJ.setResult(Activity.RESULT_OK, new Intent().putExtra("EXTRA_AUTH_RESPONSE", new Bundle()));
                LJ.finish();
                LJ = null;
            }
        }
    }

    public final Client LL = new Client(this);
    public int results;
    public int requestCode;
    public int resultCode;
    public Intent data;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LL.LJ = this;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        results++;
        this.requestCode = requestCode;
        this.resultCode = resultCode;
        this.data = data;
        LL.LJ = this;
    }
}
