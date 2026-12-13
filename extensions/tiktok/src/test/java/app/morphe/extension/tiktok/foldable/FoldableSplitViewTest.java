package app.morphe.extension.tiktok.foldable;

import static org.junit.Assert.*;
import android.content.pm.ApplicationInfo;
import android.content.res.Configuration;
import android.preference.ListPreference;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.seen.SeenVideoHistory;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.categories.ExtensionPreferenceCategory;
import org.junit.Before;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {28, 30}, qualifiers = "w700dp-h900dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class FoldableSplitViewTest {
    /**
     * The newest API above, and the only run that publishes a picture.
     *
     * <p>Both runs used to write foldable-settings.png, so which one ended up in assets depended
     * on which finished last. Guarded at the call site rather than by pinning the method to one
     * API, which would give up the API 28 run of everything else the case asserts.
     */
    private static final int PUBLISHED_CAPTURE_SDK = 30;

    public static class TestActivity extends android.preference.PreferenceActivity {
        @Override public void onCreate(android.os.Bundle state) {
            // TikTok's manifest has supportsRtl; without it no view turns right to left. Set
            // before the window resolves its direction, which it keeps.
            getApplicationInfo().flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
            setTheme(android.R.style.Theme_Material_NoActionBar);
            super.onCreate(state);
        }
        boolean multiWindow, pictureInPicture;
        @Override public boolean isInMultiWindowMode() { return multiWindow; }
        @Override public boolean isInPictureInPictureMode() { return pictureInPicture; }
    }
    @Before public void setup() {
        Utils.setContext(RuntimeEnvironment.getApplication());
        Utils.setActivity(null);
        Settings.FOLDABLE_SPLIT_VIEW.save(false);
        Settings.FOLDABLE_SPLIT_VIEW_MIN_WIDTH_DP.save(600);
        Settings.FOLDABLE_SPLIT_VIEW_PANEL_SIDE.save(FoldableSplitView.SIDE_TIKTOK);
        Settings.FOLDABLE_SPLIT_VIEW_PANEL_WIDTH.save(0);
    }
    @After public void tearDown() {
        SettingsStatus.foldableSplitViewEnabled = false;
        SettingsStatus.splitPanelSideEnabled = false;
        SettingsStatus.splitPanelWidthEnabled = false;
        FoldableSplitView.forgetForTests();
        Utils.setActivity(null);
    }

    private static Configuration width(TestActivity activity, int dp) {
        Configuration configuration = new Configuration(activity.getResources().getConfiguration());
        configuration.screenWidthDp = dp;
        return configuration;
    }

    /** A report says whether TikTok asked at all, which a phone that never splits can't show. */
    @Test public void everyAnswerTikTokGetsGoesIntoHookStatus() {
        HookStatus.clear();
        Settings.FOLDABLE_SPLIT_VIEW.save(true);
        Settings.FOLDABLE_SPLIT_VIEW_MIN_WIDTH_DP.save(320);
        try (var owner = Robolectric.buildActivity(TestActivity.class).setup()) {
            TestActivity activity = owner.get();
            Utils.setActivity(activity);
            assertTrue(FoldableSplitView.shouldForceContainer());
            assertTrue(FoldableSplitView.shouldForce(activity, width(activity, 700)));
            assertTrue(String.join(" ", HookStatus.report()).contains(FoldableSplitView.FAMILY));
        } finally {
            HookStatus.clear();
        }
    }

    /**
     * TikTok's server sends 1, and the feed then registers its split container only on a
     * tablet, so a wide phone window never split. With the switch off TikTok's value stands.
     */
    @Test public void theFeedRegistersItsContainerWhateverTheServerSaysOnlyWithTheSwitchOn() {
        HookStatus.clear();
        try {
            assertEquals(1L, FoldableSplitView.splitContainerInit(1L));
            assertEquals(-1L, FoldableSplitView.splitContainerInit(-1L));
            Settings.FOLDABLE_SPLIT_VIEW.save(true);
            assertEquals(-1L, FoldableSplitView.splitContainerInit(1L));
            assertEquals(-1L, FoldableSplitView.splitContainerInit(0L));
            assertTrue(String.join(" ", HookStatus.report()).contains(FoldableSplitView.FAMILY));
        } finally {
            HookStatus.clear();
        }
    }

    public static class InsetBoundsActivity extends TestActivity {
        boolean metricsUnavailable;
        int metricsReads;
        int metricsAllowed = Integer.MAX_VALUE;
        int windowDp = 620;
        /** A navigation bar down the right side, inside the window's bounds. */
        int barDp;
        @Override public android.view.WindowManager getWindowManager() {
            android.view.WindowManager original = super.getWindowManager();
            return (android.view.WindowManager) java.lang.reflect.Proxy.newProxyInstance(
                    android.view.WindowManager.class.getClassLoader(),
                    new Class<?>[] { android.view.WindowManager.class }, (proxy, method, arguments) -> {
                        if (method.getName().equals("getCurrentWindowMetrics")) {
                            if (++metricsReads > metricsAllowed || metricsUnavailable) {
                                throw new IllegalStateException("window metrics unavailable");
                            }
                            float density = getResources().getDisplayMetrics().density;
                            int width = Math.round(windowDp * density);
                            return new android.view.WindowMetrics(new android.graphics.Rect(0, 0, width, width),
                                    new android.view.WindowInsets.Builder().setInsetsIgnoringVisibility(
                                            android.view.WindowInsets.Type.systemBars(),
                                            android.graphics.Insets.of(0, 0, Math.round(barDp * density), 0)).build());
                        }
                        return method.invoke(original, arguments);
                    });
        }
    }

    /** Window bounds include bars that the configuration width leaves out on API 30, so they come off. */
    @Test @Config(sdk = 30, qualifiers = "w599dp-h900dp")
    public void theWindowWidthLeavesOutTheBarsLikeTheConfigurationWidth() {
        Settings.FOLDABLE_SPLIT_VIEW.save(true);
        java.util.List<android.app.Activity> rebuilt = new java.util.ArrayList<>();
        FoldableSplitView.recreator = rebuilt::add;
        try (var owner = Robolectric.buildActivity(InsetBoundsActivity.class).setup()) {
            InsetBoundsActivity activity = owner.get();
            activity.barDp = 21;
            Utils.setActivity(activity);
            Configuration configuration = new Configuration(activity.getResources().getConfiguration());
            assertEquals(599, configuration.screenWidthDp);
            assertFalse(FoldableSplitView.shouldForce(activity, configuration));
            assertFalse("the container used bounds that the live split check cannot use",
                    FoldableSplitView.shouldForceContainer());
            FoldableSplitView.onConfigurationChanged(activity, configuration);
            assertEquals(0, rebuilt.size());

            // A supplied new configuration still wins while the old activity window is narrow.
            configuration.screenWidthDp = 600;
            assertTrue(FoldableSplitView.shouldForce(activity, configuration));
            FoldableSplitView.onConfigurationChanged(activity, configuration);
            assertEquals(java.util.Collections.singletonList(activity), rebuilt);
        }
    }

    @Test @Config(sdk = 30, qualifiers = "w599dp-h900dp")
    public void theMetricsFallbackAlsoRecordsTheWidthOfTheBuiltContainer() {
        Settings.FOLDABLE_SPLIT_VIEW.save(true);
        java.util.List<android.app.Activity> rebuilt = new java.util.ArrayList<>();
        FoldableSplitView.recreator = rebuilt::add;
        try (var owner = Robolectric.buildActivity(InsetBoundsActivity.class).setup()) {
            InsetBoundsActivity activity = owner.get();
            Utils.setActivity(activity);
            Configuration original = new Configuration(activity.getResources().getConfiguration());
            try {
                activity.getResources().getConfiguration().screenWidthDp = 0;
                assertTrue(FoldableSplitView.shouldForceContainer());
                FoldableSplitView.onConfigurationChanged(activity, width(activity, 620));
                assertEquals("a metrics-wide build was recorded as narrow", 0, rebuilt.size());
                FoldableSplitView.onConfigurationChanged(activity, width(activity, 599));
                assertEquals(java.util.Collections.singletonList(activity), rebuilt);
            } finally {
                activity.getResources().getConfiguration().setTo(original);
            }
        }
    }

    @Test @Config(sdk = 30, qualifiers = "w599dp-h900dp")
    public void anUnavailableWidthDoesNotRecordOrRebuildANativeContainer() {
        Settings.FOLDABLE_SPLIT_VIEW.save(true);
        java.util.List<android.app.Activity> rebuilt = new java.util.ArrayList<>();
        FoldableSplitView.recreator = rebuilt::add;
        try (var owner = Robolectric.buildActivity(InsetBoundsActivity.class).setup()) {
            InsetBoundsActivity activity = owner.get();
            Utils.setActivity(activity);
            Configuration original = new Configuration(activity.getResources().getConfiguration());
            try {
                activity.getResources().getConfiguration().screenWidthDp = 0;
                activity.metricsUnavailable = true;
                assertFalse(FoldableSplitView.shouldForceContainer());
                FoldableSplitView.onConfigurationChanged(activity, width(activity, 620));
                assertEquals("an unavailable width was recorded as narrow", 0, rebuilt.size());

                activity.metricsUnavailable = false;
                assertTrue(FoldableSplitView.shouldForceContainer());
                activity.metricsUnavailable = true;
                FoldableSplitView.onConfigurationChanged(activity, width(activity, 0));
                assertEquals("an unavailable width became a crossing", 0, rebuilt.size());
                FoldableSplitView.onConfigurationChanged(activity, width(activity, 599));
                assertEquals(java.util.Collections.singletonList(activity), rebuilt);
            } finally {
                activity.getResources().getConfiguration().setTo(original);
            }
        }
    }
    @Test @Config(sdk = 30, qualifiers = "w599dp-h900dp")
    public void aContainerUsesOneWidthReadForItsDecisionAndBuildRecord() {
        Settings.FOLDABLE_SPLIT_VIEW.save(true);
        java.util.List<android.app.Activity> rebuilt = new java.util.ArrayList<>();
        FoldableSplitView.recreator = rebuilt::add;
        try (var owner = Robolectric.buildActivity(InsetBoundsActivity.class).setup()) {
            InsetBoundsActivity activity = owner.get();
            Utils.setActivity(activity);
            Configuration original = new Configuration(activity.getResources().getConfiguration());
            try {
                activity.getResources().getConfiguration().screenWidthDp = 0;
                activity.metricsReads = 0;
                activity.metricsAllowed = 1;
                assertTrue(FoldableSplitView.shouldForceContainer());
                FoldableSplitView.onConfigurationChanged(activity, width(activity, 599));
                assertEquals("the forced-wide build lost its real narrow crossing",
                        java.util.Collections.singletonList(activity), rebuilt);
                assertEquals("the decision and build record must share one width", 1, activity.metricsReads);
            } finally {
                activity.getResources().getConfiguration().setTo(original);
            }
        }
    }

    /**
     * TikTok keeps the width its process started with in the configuration its activities
     * report, so the activity built again for a wider window still said 384 dp, the container
     * check said no, and comments opened over the video (#398). The window says what it is.
     */
    @Test @Config(sdk = 30, qualifiers = "w384dp-h823dp")
    public void theFeedBuiltAgainForAWiderWindowGetsTheSplitContainer() {
        Settings.FOLDABLE_SPLIT_VIEW.save(true);
        java.util.List<android.app.Activity> rebuilt = new java.util.ArrayList<>();
        FoldableSplitView.recreator = rebuilt::add;
        try (var owner = Robolectric.buildActivity(InsetBoundsActivity.class).setup()) {
            InsetBoundsActivity activity = owner.get();
            Utils.setActivity(activity);
            activity.windowDp = 711;
            assertEquals(384, activity.getResources().getConfiguration().screenWidthDp);
            assertTrue(FoldableSplitView.shouldForceContainer());
            assertTrue("the container splits when TikTok asks without a configuration",
                    FoldableSplitView.shouldForce(activity, null));
            // Recorded wide, so the next fold is a crossing.
            FoldableSplitView.onConfigurationChanged(activity, width(activity, 384));
            assertEquals(java.util.Collections.singletonList(activity), rebuilt);
        }
    }

    /** The other way round: started unfolded, the activity built again for the folded window. */
    @Test @Config(sdk = 30, qualifiers = "w711dp-h823dp")
    public void theFeedBuiltAgainForANarrowerWindowKeepsCommentsOverTheVideo() {
        Settings.FOLDABLE_SPLIT_VIEW.save(true);
        try (var owner = Robolectric.buildActivity(InsetBoundsActivity.class).setup()) {
            InsetBoundsActivity activity = owner.get();
            Utils.setActivity(activity);
            activity.windowDp = 384;
            assertEquals(711, activity.getResources().getConfiguration().screenWidthDp);
            assertFalse(FoldableSplitView.shouldForceContainer());
            assertFalse(FoldableSplitView.shouldForce(activity, null));
        }
    }

    /** Opened folded, then unfolded with TikTok still open: issue #26. */
    @Test public void aWindowThatCrossesTheThresholdBuildsTheFeedAgainOncePerCrossing() {
        Settings.FOLDABLE_SPLIT_VIEW.save(true);
        Settings.FOLDABLE_SPLIT_VIEW_MIN_WIDTH_DP.save(800);
        java.util.List<android.app.Activity> rebuilt = new java.util.ArrayList<>();
        FoldableSplitView.recreator = rebuilt::add;
        try (var owner = Robolectric.buildActivity(TestActivity.class).setup()) {
            TestActivity activity = owner.get();
            Utils.setActivity(activity);
            // TikTok builds the comment containers once, for the 700 dp window it starts in.
            assertFalse(FoldableSplitView.shouldForceContainer());

            FoldableSplitView.onConfigurationChanged(activity, width(activity, 760));
            assertEquals("a change on the same side built the feed again", 0, rebuilt.size());

            FoldableSplitView.onConfigurationChanged(activity, width(activity, 900));
            assertEquals(java.util.Collections.singletonList(activity), rebuilt);
            // The same crossing reported again, as an unfold passes through several sizes.
            FoldableSplitView.onConfigurationChanged(activity, width(activity, 900));
            FoldableSplitView.onConfigurationChanged(activity, width(activity, 950));
            assertEquals("one crossing built the feed twice", 1, rebuilt.size());
        }
    }

    /**
     * The rebuild let Hide seen videos take the video on screen out of the lists TikTok reads
     * again, so the feed came back on another video (issue #26, second report).
     */
    @Test public void theRebuildKeepsTheVideoThatWasPlaying() {
        Settings.FOLDABLE_SPLIT_VIEW.save(true);
        Settings.FOLDABLE_SPLIT_VIEW_MIN_WIDTH_DP.save(800);
        Settings.HIDE_SEEN_VIDEOS.save(true);
        java.util.List<android.app.Activity> rebuilt = new java.util.ArrayList<>();
        FoldableSplitView.recreator = rebuilt::add;
        try (var owner = Robolectric.buildActivity(TestActivity.class).setup()) {
            TestActivity activity = owner.get();
            Utils.setActivity(activity);
            assertFalse(FoldableSplitView.shouldForceContainer());
            SeenVideoHistory.onPlayProgressChange("42", 5000, 10000);
            assertTrue("watched long enough to be seen", SeenVideoHistory.shouldHide("42"));

            FoldableSplitView.onConfigurationChanged(activity, width(activity, 900));
            assertEquals(1, rebuilt.size());
            assertFalse("the video on screen was filtered out of the rebuilt feed", SeenVideoHistory.shouldHide("42"));
        } finally {
            SeenVideoHistory.clear();
        }
    }

    @Test public void theContainersWereBuiltOnTheFirstAnswerWhateverTikTokAsksLater() {
        Settings.FOLDABLE_SPLIT_VIEW.save(true);
        Settings.FOLDABLE_SPLIT_VIEW_MIN_WIDTH_DP.save(800);
        java.util.List<android.app.Activity> rebuilt = new java.util.ArrayList<>();
        FoldableSplitView.recreator = rebuilt::add;
        try (var owner = Robolectric.buildActivity(TestActivity.class).setup()) {
            TestActivity activity = owner.get();
            Utils.setActivity(activity);
            assertFalse(FoldableSplitView.shouldForceContainer());
            // TikTok asks again from its layout and playback paths once the window is wide; the
            // containers it built at the start are still the folded ones.
            Settings.FOLDABLE_SPLIT_VIEW_MIN_WIDTH_DP.save(600);
            assertTrue(FoldableSplitView.shouldForceContainer());
            FoldableSplitView.onConfigurationChanged(activity, width(activity, 900));
            assertEquals(java.util.Collections.singletonList(activity), rebuilt);
        }
    }

    @Test public void foldingBackIsACrossingToo() {
        Settings.FOLDABLE_SPLIT_VIEW.save(true);
        java.util.List<android.app.Activity> rebuilt = new java.util.ArrayList<>();
        FoldableSplitView.recreator = rebuilt::add;
        try (var owner = Robolectric.buildActivity(TestActivity.class).setup()) {
            TestActivity activity = owner.get();
            Utils.setActivity(activity);
            // Started unfolded, so the split containers were built.
            assertTrue(FoldableSplitView.shouldForceContainer());
            FoldableSplitView.onConfigurationChanged(activity, width(activity, 380));
            assertEquals(java.util.Collections.singletonList(activity), rebuilt);
        }
    }

    @Test public void aSwitchTurnedOnMidSessionAppliesAtTheNextStartNotTheNextResize() {
        Settings.FOLDABLE_SPLIT_VIEW.save(false);
        Settings.FOLDABLE_SPLIT_VIEW_MIN_WIDTH_DP.save(800);
        java.util.List<android.app.Activity> rebuilt = new java.util.ArrayList<>();
        FoldableSplitView.recreator = rebuilt::add;
        try (var owner = Robolectric.buildActivity(TestActivity.class).setup()) {
            TestActivity activity = owner.get();
            Utils.setActivity(activity);
            // TikTok built its containers with the switch off, which is no split decision.
            assertFalse(FoldableSplitView.shouldForceContainer());

            Settings.FOLDABLE_SPLIT_VIEW.save(true);
            FoldableSplitView.onConfigurationChanged(activity, width(activity, 900));
            assertEquals("the feed was built again for a switch that applies at the next start", 0, rebuilt.size());

            // The control: asked again with the switch on, the 700 dp window is recorded as the
            // narrow side of 800 dp, and the next crossing counts.
            assertFalse(FoldableSplitView.shouldForceContainer());
            FoldableSplitView.onConfigurationChanged(activity, width(activity, 900));
            assertEquals(java.util.Collections.singletonList(activity), rebuilt);
        }
    }

    @Test public void aThresholdEditedMidSessionAppliesAtTheNextStartNotTheNextResize() {
        Settings.FOLDABLE_SPLIT_VIEW.save(true);
        Settings.FOLDABLE_SPLIT_VIEW_MIN_WIDTH_DP.save(800);
        java.util.List<android.app.Activity> rebuilt = new java.util.ArrayList<>();
        FoldableSplitView.recreator = rebuilt::add;
        try (var owner = Robolectric.buildActivity(TestActivity.class).setup()) {
            TestActivity activity = owner.get();
            Utils.setActivity(activity);
            assertFalse(FoldableSplitView.shouldForceContainer());

            // The containers were built for an 800 dp threshold; 760 dp crosses only the new one.
            Settings.FOLDABLE_SPLIT_VIEW_MIN_WIDTH_DP.save(600);
            FoldableSplitView.onConfigurationChanged(activity, width(activity, 760));
            assertEquals("the feed was built again for a threshold that applies at the next start", 0, rebuilt.size());

            // The control: a crossing of the recorded threshold still counts.
            FoldableSplitView.onConfigurationChanged(activity, width(activity, 900));
            assertEquals(java.util.Collections.singletonList(activity), rebuilt);
        }
    }

    @Test public void nothingIsBuiltAgainWithTheSwitchOffBesideOtherAppsOrForAnActivityThatNeverAsked() {
        Settings.FOLDABLE_SPLIT_VIEW.save(true);
        java.util.List<android.app.Activity> rebuilt = new java.util.ArrayList<>();
        FoldableSplitView.recreator = rebuilt::add;
        try (var owner = Robolectric.buildActivity(TestActivity.class).setup();
             var other = Robolectric.buildActivity(TestActivity.class).setup()) {
            TestActivity activity = owner.get();
            Utils.setActivity(activity);
            // Built wide, so every change below lands on the other side; only what stands in
            // the way keeps each from building the feed again.
            assertTrue(FoldableSplitView.shouldForceContainer());

            // The switch applies at the next start, as its row says, not at the next resize.
            Settings.FOLDABLE_SPLIT_VIEW.save(false);
            FoldableSplitView.onConfigurationChanged(activity, width(activity, 380));
            Settings.FOLDABLE_SPLIT_VIEW.save(true);

            // A window beside another app is TikTok's own business.
            activity.multiWindow = true;
            FoldableSplitView.onConfigurationChanged(activity, width(activity, 380));
            activity.multiWindow = false;
            activity.pictureInPicture = true;
            FoldableSplitView.onConfigurationChanged(activity, width(activity, 380));
            activity.pictureInPicture = false;

            // An activity TikTok never asked about built no comment containers.
            FoldableSplitView.onConfigurationChanged(other.get(), width(other.get(), 380));
            FoldableSplitView.onConfigurationChanged(null, width(activity, 380));
            assertEquals(0, rebuilt.size());

            // The control: the same change on the activity that asked, with nothing in the way.
            FoldableSplitView.onConfigurationChanged(activity, width(activity, 380));
            assertEquals(java.util.Collections.singletonList(activity), rebuilt);
        }
    }
    @Test public void explicitWidthControlsBothSidesOfThresholdAndRespectsWindowModes() {
        try (var owner = Robolectric.buildActivity(TestActivity.class).setup()) {
            TestActivity activity = owner.get();
            Configuration configuration = new Configuration(activity.getResources().getConfiguration());
            configuration.screenWidthDp = 700;
            assertFalse(FoldableSplitView.shouldForce(activity, configuration));
            Settings.FOLDABLE_SPLIT_VIEW.save(true);
            assertTrue(FoldableSplitView.shouldForce(activity, configuration));
            configuration.screenWidthDp = 599;
            assertFalse(FoldableSplitView.shouldForce(activity, configuration));
            configuration.screenWidthDp = 600;
            assertTrue(FoldableSplitView.shouldForce(activity, configuration));
            activity.multiWindow = true;
            assertFalse(FoldableSplitView.shouldForce(activity, configuration));
            activity.multiWindow = false;
            activity.pictureInPicture = true;
            assertFalse(FoldableSplitView.shouldForce(activity, configuration));
            activity.pictureInPicture = false;
            activity.finish();
            assertFalse(FoldableSplitView.shouldForce(activity, configuration));
        }
    }
    /** Puts a window mode on a configuration the way the system does, through the framework's own setter. */
    private static void windowingMode(Configuration configuration, String setter, int mode) throws Exception {
        Object window = Configuration.class.getField("windowConfiguration").get(configuration);
        window.getClass().getMethod(setter, int.class).invoke(window, mode);
    }

    private static final int FULLSCREEN = 1, SPLIT_SCREEN_PRIMARY = 3, FREEFORM = 5;

    @Test public void onlyAFreeformWindowIsADesktopWindow() throws Exception {
        Configuration configuration = new Configuration();
        assertFalse(FoldableSplitView.isDesktopWindow(configuration));
        windowingMode(configuration, "setWindowingMode", FREEFORM);
        assertTrue(FoldableSplitView.isDesktopWindow(configuration));
        windowingMode(configuration, "setWindowingMode", SPLIT_SCREEN_PRIMARY);
        assertFalse(FoldableSplitView.isDesktopWindow(configuration));
        windowingMode(configuration, "setWindowingMode", FULLSCREEN);
        assertFalse(FoldableSplitView.isDesktopWindow(configuration));
        assertFalse(FoldableSplitView.isDesktopWindow(null));
        // A full-screen app on a desktop display carries the display's freeform beside its own mode.
        Object window = Configuration.class.getField("windowConfiguration").get(configuration);
        boolean displayMode = java.util.Arrays.stream(window.getClass().getMethods())
                .anyMatch(method -> method.getName().equals("setDisplayWindowingMode"));
        if (displayMode) {
            windowingMode(configuration, "setDisplayWindowingMode", FREEFORM);
            assertTrue(configuration.toString().contains("mDisplayWindowingMode=freeform"));
            assertFalse(FoldableSplitView.isDesktopWindow(configuration));
        }
    }

    @Test public void aDesktopWindowSplitsByItsWidthAndIsBuiltAgainWhenResizedAcross() throws Exception {
        Settings.FOLDABLE_SPLIT_VIEW.save(true);
        java.util.List<android.app.Activity> rebuilt = new java.util.ArrayList<>();
        FoldableSplitView.recreator = rebuilt::add;
        try (var owner = Robolectric.buildActivity(TestActivity.class).setup()) {
            TestActivity activity = owner.get();
            Utils.setActivity(activity);
            // A Googlebook's TikTok window reports multi-window like split screen does (#405).
            activity.multiWindow = true;
            assertFalse(FoldableSplitView.shouldForce(activity, width(activity, 900)));

            windowingMode(activity.getResources().getConfiguration(), "setWindowingMode", FREEFORM);
            assertTrue(FoldableSplitView.shouldForce(activity, width(activity, 900)));
            assertFalse(FoldableSplitView.shouldForce(activity, width(activity, 599)));
            assertTrue(FoldableSplitView.shouldForceContainer());

            // Dragged narrower than the threshold, the feed is built again for comments over the video.
            FoldableSplitView.onConfigurationChanged(activity, width(activity, 380));
            assertEquals(java.util.Collections.singletonList(activity), rebuilt);

            // Picture in picture still leaves the comments to TikTok, desktop window or not.
            activity.pictureInPicture = true;
            assertFalse(FoldableSplitView.shouldForce(activity, width(activity, 900)));
        }
    }

    @Test public void containerUsesCurrentActivityAndNeverRecreatesIt() {
        Settings.FOLDABLE_SPLIT_VIEW.save(true);
        assertFalse(FoldableSplitView.shouldForceContainer());
        try (var owner = Robolectric.buildActivity(TestActivity.class).setup()) {
            var activity = owner.get();
            Utils.setActivity(activity);
            assertTrue(FoldableSplitView.shouldForceContainer());
            Settings.FOLDABLE_SPLIT_VIEW_MIN_WIDTH_DP.save(800);
            assertFalse(FoldableSplitView.shouldForceContainer());
            Settings.FOLDABLE_SPLIT_VIEW_MIN_WIDTH_DP.save(600);
            activity.multiWindow = true;
            assertFalse(FoldableSplitView.shouldForceContainer());
            assertFalse(activity.isChangingConfigurations());
        }
        Utils.setActivity(null);
    }
    @Test public void controlsAreReachableAndWidthInputIsBounded() throws Exception {
        try (var owner = Robolectric.buildActivity(TestActivity.class).setup()) {
            var activity = owner.get();
            Utils.setContext(activity);
            Utils.setIsDarkModeEnabled(true);
            SettingsStatus.foldableSplitViewEnabled = true;
            var screen = activity.getPreferenceManager().createPreferenceScreen(activity);
            new ExtensionPreferenceCategory(activity, screen);
            assertNotNull(screen.findPreference("foldable_split_view"));
            var width = (app.morphe.extension.tiktok.settings.preference.NumberInputPreference) screen.findPreference("foldable_split_view_min_width_dp");
            width.setValue("-1");
            assertEquals("320", width.getValue());
            width.setValue("600");
            activity.setPreferenceScreen(screen);
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            if (android.os.Build.VERSION.SDK_INT == PUBLISHED_CAPTURE_SDK) {
                app.morphe.extension.tiktok.UiCapture.save(
                        activity.getWindow().getDecorView(), "foldable-settings.png");
            }
        }
    }

    /**
     * Comment panel width (#589): a share of the window's width in place of TikTok's, and only
     * while the split is on for this window. TikTok's breakpoints answer 0 for a window under
     * 800 dp on its longer side, and a picked width stands there too.
     */
    @Test @Config(sdk = {28, 30}, qualifiers = "w700dp-h900dp-xhdpi")
    public void thePanelTakesThePickedShareOfTheWindowOnlyWhileTheSplitIsOn() {
        try (var owner = Robolectric.buildActivity(TestActivity.class).setup()) {
            TestActivity activity = owner.get();
            Utils.setActivity(activity);
            Settings.FOLDABLE_SPLIT_VIEW_PANEL_WIDTH.save(40);
            assertEquals("the switch is off", 700, FoldableSplitView.panelWidth(700));
            Settings.FOLDABLE_SPLIT_VIEW.save(true);
            // 40 percent of 700 dp at two pixels a dp.
            assertEquals(560, FoldableSplitView.panelWidth(700));
            assertEquals(560, FoldableSplitView.panelWidth(0));
            // Read through the row's range, whatever a backup or an older build stored (#589):
            // 1 percent left an 18 px panel and 80 a video too narrow for TikTok's top tabs.
            assertEquals("the row and Default settings stop where the panel does",
                    FoldableSplitView.MOST_PANEL_PERCENT, Settings.FOLDABLE_SPLIT_VIEW_PANEL_WIDTH.maximum());
            Settings.FOLDABLE_SPLIT_VIEW_PANEL_WIDTH.save(95);
            assertEquals("the video keeps a column", 910, FoldableSplitView.panelWidth(700));
            Settings.FOLDABLE_SPLIT_VIEW_PANEL_WIDTH.save(1);
            assertEquals("the comments keep a column", 490, FoldableSplitView.panelWidth(700));
            Settings.FOLDABLE_SPLIT_VIEW_PANEL_WIDTH.save(0);
            assertEquals("no width picked", 700, FoldableSplitView.panelWidth(700));
            Settings.FOLDABLE_SPLIT_VIEW_PANEL_WIDTH.save(40);
            Settings.FOLDABLE_SPLIT_VIEW_MIN_WIDTH_DP.save(800);
            assertEquals("narrower than the threshold", 700, FoldableSplitView.panelWidth(700));
            Settings.FOLDABLE_SPLIT_VIEW_MIN_WIDTH_DP.save(600);
            activity.multiWindow = true;
            assertEquals("beside other apps", 700, FoldableSplitView.panelWidth(700));
            activity.multiWindow = false;
            Utils.setActivity(null);
            assertEquals("no activity", 700, FoldableSplitView.panelWidth(700));
        }
    }

    /**
     * TikTok's split as its constructor leaves it (layout fn8 on 48.1.3): the video's frame,
     * full size, holding the feed, which TikTok narrows to make room, and the comments panel laid
     * at the end. Laid out at a fixed size once it's on screen.
     */
    private static final class Split {
        static final int WIDTH = 1000, PANEL = 300, FEED = 400;
        final FrameLayout drawer, frame, panel;
        final View feed;
        final TextView comment;

        Split(TestActivity activity) {
            drawer = new FrameLayout(activity);
            frame = new FrameLayout(activity);
            feed = new View(activity);
            frame.addView(feed, new FrameLayout.LayoutParams(FEED, ViewGroup.LayoutParams.MATCH_PARENT));
            panel = new FrameLayout(activity);
            comment = new TextView(activity);
            panel.addView(comment);
            drawer.addView(frame, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            drawer.addView(panel, new FrameLayout.LayoutParams(PANEL, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END));
        }

        Split show(TestActivity activity) {
            // In a holder that reads the app's direction, as a window's root view does, so an
            // inherited direction is the app's. A preference activity's own content has to stay,
            // so the split goes beside it.
            FrameLayout window = new FrameLayout(activity);
            window.setLayoutDirection(activity.getResources().getConfiguration().getLayoutDirection());
            window.addView(drawer, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            activity.addContentView(window, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            drawer.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY));
            drawer.layout(0, 0, WIDTH, 900);
            return this;
        }

        int feedLeft() {
            return frame.getLeft() + feed.getLeft();
        }

        void assertCommentsOnTheRight(String why) {
            assertEquals(why, WIDTH - PANEL, panel.getLeft());
            assertEquals(why, 0, feedLeft());
        }

        void assertCommentsOnTheLeft(String why) {
            assertEquals(why, 0, panel.getLeft());
            assertEquals(why, WIDTH - FEED, feedLeft());
        }
    }

    /** Comment panel side (#589) on an app that reads left to right, TikTok's panel on the right. */
    @Test public void thePanelGoesLeftWithTheCommentsAndFeedStillReadingLeftToRight() {
        try (var owner = Robolectric.buildActivity(TestActivity.class).setup()) {
            TestActivity activity = owner.get();
            Utils.setActivity(activity);
            Settings.FOLDABLE_SPLIT_VIEW_PANEL_SIDE.save(FoldableSplitView.SIDE_LEFT);
            Split off = new Split(activity);
            FoldableSplitView.placePanel(off.drawer, off.feed);
            off.show(activity).assertCommentsOnTheRight("the switch is off");

            Settings.FOLDABLE_SPLIT_VIEW.save(true);
            Split left = new Split(activity);
            FoldableSplitView.placePanel(left.drawer, left.feed);
            left.show(activity).assertCommentsOnTheLeft("Left");
            assertEquals(View.LAYOUT_DIRECTION_LTR, left.comment.getLayoutDirection());
            assertEquals(View.LAYOUT_DIRECTION_LTR, left.feed.getLayoutDirection());

            Settings.FOLDABLE_SPLIT_VIEW_PANEL_SIDE.save(FoldableSplitView.SIDE_RIGHT);
            Split right = new Split(activity);
            FoldableSplitView.placePanel(right.drawer, right.feed);
            right.show(activity).assertCommentsOnTheRight("Right is TikTok's side here");

            Settings.FOLDABLE_SPLIT_VIEW_PANEL_SIDE.save(FoldableSplitView.SIDE_LEFT);
            Settings.FOLDABLE_SPLIT_VIEW_MIN_WIDTH_DP.save(800);
            Split narrow = new Split(activity);
            FoldableSplitView.placePanel(narrow.drawer, narrow.feed);
            narrow.show(activity).assertCommentsOnTheRight("narrower than the threshold");

            Settings.FOLDABLE_SPLIT_VIEW_MIN_WIDTH_DP.save(600);
            Split elsewhere = new Split(activity);
            FoldableSplitView.placePanel(elsewhere.drawer, new View(activity));
            elsewhere.show(activity).assertCommentsOnTheRight("a feed that isn't in the split");
        }
    }

    /** In a right-to-left language TikTok puts the panel on the left, so Right is the one that moves it. */
    // Arabic, since a left-to-right locale's own direction wins over ldrtl alone.
    @Test @Config(sdk = {28, 30}, qualifiers = "ar-ldrtl-w700dp-h900dp")
    public void thePanelGoesRightWithTheCommentsAndFeedStillReadingRightToLeft() {
        try (var owner = Robolectric.buildActivity(TestActivity.class).setup()) {
            TestActivity activity = owner.get();
            Utils.setActivity(activity);
            Settings.FOLDABLE_SPLIT_VIEW.save(true);
            Split tiktok = new Split(activity);
            FoldableSplitView.placePanel(tiktok.drawer, tiktok.feed);
            tiktok.show(activity).assertCommentsOnTheLeft("TikTok default");

            Settings.FOLDABLE_SPLIT_VIEW_PANEL_SIDE.save(FoldableSplitView.SIDE_RIGHT);
            Split right = new Split(activity);
            FoldableSplitView.placePanel(right.drawer, right.feed);
            right.show(activity).assertCommentsOnTheRight("Right");
            assertEquals(View.LAYOUT_DIRECTION_RTL, right.comment.getLayoutDirection());
            assertEquals(View.LAYOUT_DIRECTION_RTL, right.feed.getLayoutDirection());
        }
    }

    @Test public void thePanelRowsComeWithTheirHooksAndKeepTheirRanges() {
        try (var owner = Robolectric.buildActivity(TestActivity.class).setup()) {
            var activity = owner.get();
            Utils.setContext(activity);
            SettingsStatus.foldableSplitViewEnabled = true;
            var screen = activity.getPreferenceManager().createPreferenceScreen(activity);
            new ExtensionPreferenceCategory(activity, screen);
            assertNull(screen.findPreference("foldable_split_view_panel_side"));
            assertNull(screen.findPreference("foldable_split_view_panel_width"));

            SettingsStatus.splitPanelSideEnabled = true;
            SettingsStatus.splitPanelWidthEnabled = true;
            screen = activity.getPreferenceManager().createPreferenceScreen(activity);
            new ExtensionPreferenceCategory(activity, screen);
            var side = (ListPreference) screen.findPreference("foldable_split_view_panel_side");
            assertArrayEquals(new CharSequence[]{FoldableSplitView.SIDE_TIKTOK, FoldableSplitView.SIDE_RIGHT,
                    FoldableSplitView.SIDE_LEFT}, side.getEntryValues());
            assertEquals(FoldableSplitView.SIDE_TIKTOK, side.getValue());
            var width = (app.morphe.extension.tiktok.settings.preference.NumberInputPreference)
                    screen.findPreference("foldable_split_view_panel_width");
            width.setValue("95");
            assertEquals("65", width.getValue());
            width.setValue("1");
            assertEquals("35", width.getValue());
            width.setValue("0");
            assertEquals("TikTok's width", "0", width.getValue());
            assertTrue(width.getSummary().toString(), width.getSummary().toString().contains("35 to 65"));
        }
    }

    /** Like the other rows under a switch, the split's rows wait for Comments beside the video (#589). */
    @Test public void theSplitRowsFollowCommentsBesideTheVideo() {
        Settings.FOLDABLE_SPLIT_VIEW.save(false);
        assertFalse(Settings.FOLDABLE_SPLIT_VIEW_MIN_WIDTH_DP.isAvailable());
        assertFalse(Settings.FOLDABLE_SPLIT_VIEW_PANEL_SIDE.isAvailable());
        assertFalse(Settings.FOLDABLE_SPLIT_VIEW_PANEL_WIDTH.isAvailable());
        Settings.FOLDABLE_SPLIT_VIEW.save(true);
        assertTrue(Settings.FOLDABLE_SPLIT_VIEW_MIN_WIDTH_DP.isAvailable());
        assertTrue(Settings.FOLDABLE_SPLIT_VIEW_PANEL_SIDE.isAvailable());
        assertTrue(Settings.FOLDABLE_SPLIT_VIEW_PANEL_WIDTH.isAvailable());
    }

    /**
     * What TikTok lays over the whole window beside the split, as its watchers of the panel's
     * width leave them (#589): the tab bar along the bottom (X/0UsG on 48.0.4), a seek layer it
     * narrows (MainPageSeekAssem.kr) and the seek bar it gives an end margin (X/065h, through
     * X/03ED's margin helper). Each takes the width the way the patched code hands it over.
     */
    private static final class Overlay {
        final FrameLayout window;
        final View tabBar, layer, seekBar;

        Overlay(TestActivity activity) {
            window = new FrameLayout(activity);
            window.setLayoutDirection(activity.getResources().getConfiguration().getLayoutDirection());
            tabBar = add(activity, 50);
            layer = add(activity, 20);
            seekBar = add(activity, 10);
            activity.addContentView(window, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            // On screen and laid out once, so each view reads the app's direction before TikTok
            // first moves it.
            layOut();
        }

        private void layOut() {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
            window.measure(View.MeasureSpec.makeMeasureSpec(Split.WIDTH, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY));
            window.layout(0, 0, Split.WIDTH, 900);
        }

        private View add(TestActivity activity, int height) {
            View view = new View(activity);
            window.addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height,
                    Gravity.BOTTOM | Gravity.START));
            return view;
        }

        Overlay hears(int panel) {
            ViewGroup.MarginLayoutParams bar = (ViewGroup.MarginLayoutParams) tabBar.getLayoutParams();
            if (FoldableSplitView.panelRoom(bar) != panel) {
                FoldableSplitView.givePanelRoom(bar, panel);
                tabBar.setLayoutParams(bar);
            }

            // The margin helper with only the end given, relative: absolute first, then end.
            ViewGroup.MarginLayoutParams seek = (ViewGroup.MarginLayoutParams) seekBar.getLayoutParams();
            if (window.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL) seek.leftMargin = panel;
            else seek.rightMargin = panel;
            seek.setMarginEnd(panel);
            seekBar.setLayoutParams(seek);
            FoldableSplitView.movePanelRoom(seekBar);

            java.util.List<View> layers = java.util.Arrays.asList(layer, null);
            FoldableSplitView.besidePanel(panel, layers);
            for (View view : layers) {
                if (view == null) continue;
                view.getLayoutParams().width = panel == 0 ? ViewGroup.LayoutParams.MATCH_PARENT : Split.WIDTH - panel;
                view.requestLayout();
            }
            layOut();
            return this;
        }

        void assertSpans(String why, int left, int right) {
            for (View view : new View[]{tabBar, layer, seekBar}) {
                String which = why + (view == tabBar ? ": tab bar" : view == layer ? ": seek layer" : ": seek bar");
                assertEquals(which, left, view.getLeft());
                assertEquals(which, right, view.getRight());
            }
        }
    }

    /**
     * With the comments moved left, TikTok's tab bar and seek bar kept their room for the panel at
     * the right: the bar covered the comment box, its Create button sat on "Add comment", and the
     * video column's foot was empty (#589). They sit under the video now.
     */
    @Test public void withTheCommentsOnTheLeftTheTabBarAndSeekBarSitUnderTheVideo() {
        try (var owner = Robolectric.buildActivity(TestActivity.class).setup()) {
            TestActivity activity = owner.get();
            Utils.setActivity(activity);
            Settings.FOLDABLE_SPLIT_VIEW.save(true);
            Split tiktok = new Split(activity);
            FoldableSplitView.placePanel(tiktok.drawer, tiktok.feed);
            new Overlay(activity).hears(Split.PANEL)
                    .assertSpans("TikTok's side", 0, Split.WIDTH - Split.PANEL);

            Settings.FOLDABLE_SPLIT_VIEW_PANEL_SIDE.save(FoldableSplitView.SIDE_LEFT);
            Split left = new Split(activity);
            FoldableSplitView.placePanel(left.drawer, left.feed);
            left.show(activity).assertCommentsOnTheLeft("Left");
            Overlay moved = new Overlay(activity);
            moved.hears(Split.PANEL).assertSpans("Left", Split.PANEL, Split.WIDTH);
            moved.hears(Split.PANEL / 2).assertSpans("the panel sliding", Split.PANEL / 2, Split.WIDTH);
            moved.hears(0).assertSpans("the panel closed", 0, Split.WIDTH);
            moved.hears(Split.PANEL).assertSpans("open again", Split.PANEL, Split.WIDTH);

            // A window too narrow for the split builds none, so nothing keeps room at the start.
            Settings.FOLDABLE_SPLIT_VIEW_MIN_WIDTH_DP.save(800);
            FoldableSplitView.shouldForceContainer();
            new Overlay(activity).hears(Split.PANEL)
                    .assertSpans("no split", 0, Split.WIDTH - Split.PANEL);
        }
    }

    /** In Arabic TikTok's panel is on the left, so Right is the side whose room moves. */
    @Test @Config(sdk = {28, 30}, qualifiers = "ar-ldrtl-w700dp-h900dp")
    public void withTheCommentsOnTheRightInArabicTheTabBarAndSeekBarSitUnderTheVideo() {
        try (var owner = Robolectric.buildActivity(TestActivity.class).setup()) {
            TestActivity activity = owner.get();
            Utils.setActivity(activity);
            Settings.FOLDABLE_SPLIT_VIEW.save(true);
            Split tiktok = new Split(activity);
            FoldableSplitView.placePanel(tiktok.drawer, tiktok.feed);
            new Overlay(activity).hears(Split.PANEL)
                    .assertSpans("TikTok's side", Split.PANEL, Split.WIDTH);

            Settings.FOLDABLE_SPLIT_VIEW_PANEL_SIDE.save(FoldableSplitView.SIDE_RIGHT);
            Split right = new Split(activity);
            FoldableSplitView.placePanel(right.drawer, right.feed);
            right.show(activity).assertCommentsOnTheRight("Right");
            new Overlay(activity).hears(Split.PANEL)
                    .assertSpans("Right", 0, Split.WIDTH - Split.PANEL);
        }
    }
}
