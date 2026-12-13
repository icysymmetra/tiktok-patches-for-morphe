/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.search;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowManager;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

/**
 * What the search pages built while `Hide search rewards` was on, for the export (#522).
 *
 * <p>The points card in #522 shows on a Vietnam account and never on ours, so the only way to
 * learn what builds it is the reporter's own export. With `Hide search rewards` and `Log
 * diagnostics` both on, every search window, and TikTok's search page inside its main window, is
 * walked once it settles, and each view TikTok put there is kept once: its class, its resource
 * entry name, the template a Lynx or web view loads
 * (its place and the channel and bundle that name it, never its host or query), and whether it
 * was shown, hidden, or removed by the switch. No text, content description or user data is
 * read, and the export still runs every line through the redactor.
 */
public final class SearchRewardsCensus implements LogBufferManager.ReportSection {
    static final String TITLE = "SEARCH PAGE";
    /** How long a search window has to settle after its last layout before it is walked. */
    static final long SETTLE_MS = 700L;
    static final int MAX_ENTRIES = 300;
    static final int MAX_VIEWS_PER_WALK = 4_000;
    static final int MAX_DEPTH = 64;
    static final int MAX_TEMPLATE = 240;

    /** Words a rewards widget's class, id or template tends to carry. */
    private static final String[] REWARD_WORDS = {"coin", "reward", "point", "task", "incentive", "pendant",
            "bubble", "coupon", "bonus", "gift", "banner", "floating", "egg", "marketing", "earn", "cash"};
    /** The query parameters of a Lynx or web address that name its template, and nothing else. */
    private static final Set<String> TEMPLATE_PARAMETERS =
            new HashSet<>(Arrays.asList("surl", "a_surl", "url", "channel", "bundle"));
    /** Getters a Lynx, Spark or web view answers with the address it loads, tried in order. */
    private static final String[] TEMPLATE_GETTERS = {"getTemplateUrl", "getSchema", "getUrl"};
    private static final Method NO_GETTER;

    static {
        Method none = null;
        try {
            none = Object.class.getMethod("toString");
        } catch (NoSuchMethodException impossible) {
            // Object always has toString.
        }
        NO_GETTER = none;
    }

    private static final SearchRewardsCensus INSTANCE = new SearchRewardsCensus();
    private static final Map<String, Entry> ENTRIES = new LinkedHashMap<>();
    private static final Map<Class<?>, Method> GETTERS = new ConcurrentHashMap<>();
    private static final Map<Activity, Watcher> WATCHERS = new WeakHashMap<>();
    private static WeakReference<Application> registeredOn = new WeakReference<>(null);
    private static volatile boolean registered;
    private static int notListed;
    private static int rewardsAsked;
    private static int rewardsLoaded;
    private static int shopCoinsRemoved;

    private static final class Entry {
        final String line;
        final boolean rewardLike;
        String state;
        int walks;

        Entry(String line, boolean rewardLike) {
            this.line = line;
            this.rewardLike = rewardLike;
        }
    }

    private static final Application.ActivityLifecycleCallbacks CALLBACKS =
            new Application.ActivityLifecycleCallbacks() {
                @Override public void onActivityResumed(Activity activity) {
                    if (isSearchWindow(activity) && recording()) watch(activity);
                }

                @Override public void onActivityPaused(Activity activity) {
                    Watcher watcher = WATCHERS.remove(activity);
                    if (watcher != null) watcher.stop(true);
                }

                @Override public void onActivityDestroyed(Activity activity) {
                    Watcher watcher = WATCHERS.remove(activity);
                    if (watcher != null) watcher.stop(false);
                }

                @Override public void onActivityCreated(Activity activity, Bundle state) { }
                @Override public void onActivityStarted(Activity activity) { }
                @Override public void onActivityStopped(Activity activity) { }
                @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
            };

    /**
     * Walks one search window each time it settles, until it pauses, or one search page that
     * lives inside another window each time it settles, while it is attached.
     */
    private static final class Watcher implements ViewTreeObserver.OnGlobalLayoutListener,
            View.OnAttachStateChangeListener, Runnable {
        private final WeakReference<Activity> activity;
        private final View root;
        /** The page's name for a page inside another window; null for a search window of its own. */
        private final String page;
        private boolean posted;

        Watcher(Activity activity, View root, String page) {
            this.activity = new WeakReference<>(activity);
            this.root = root;
            this.page = page;
        }

        void start() {
            if (page == null) {
                listen();
                return;
            }
            // A page arrives before it is attached; its window's layouts reach it from then on.
            root.addOnAttachStateChangeListener(this);
            if (root.isAttachedToWindow()) listen();
        }

        private void listen() {
            root.getViewTreeObserver().addOnGlobalLayoutListener(this);
            settle();
        }

        @Override public void onViewAttachedToWindow(View view) {
            listen();
        }

        @Override public void onViewDetachedFromWindow(View view) {
            stop(true);
        }

        @Override public void onGlobalLayout() {
            settle();
        }

        private void settle() {
            if (posted || !recording()) return;
            posted = true;
            root.postDelayed(this, SETTLE_MS);
        }

        @Override public void run() {
            posted = false;
            walkNow();
        }

        void stop(boolean walkLast) {
            root.removeCallbacks(this);
            posted = false;
            ViewTreeObserver observer = root.getViewTreeObserver();
            if (observer.isAlive()) observer.removeOnGlobalLayoutListener(this);
            if (walkLast) walkNow();
        }

        private void walkNow() {
            try {
                if (!recording()) return;
                Activity window = activity.get();
                if (page == null) {
                    if (window == null) return;
                    String name = window.getClass().getSimpleName();
                    walk(name, root);
                    for (View popup : popupsOf(window, root)) walk(name + " popup", popup);
                    return;
                }
                if (!root.isShown()) return;
                walk(page, root);
                // The rest of the window (the feed under the page) only where it looks like a
                // reward, which is how a pendant floating over the page would show up.
                View decor = root.getRootView();
                if (decor != root) walk(page + " window", decor, root);
                for (View popup : popupsOf(window, decor)) walk(page + " popup", popup);
            } catch (Throwable failure) {
                Logger.printException(() -> "Could not record the search page", failure);
            }
        }
    }

    private SearchRewardsCensus() {
    }

    /**
     * From TikTok's main window's onCreate: follows the windows TikTok opens after it, so a search
     * window is walked when it resumes. Touches no view.
     */
    public static void install(Activity activity) {
        try {
            Application application = activity == null ? null : activity.getApplication();
            if (application == null || registeredOn.get() == application) return;
            registeredOn = new WeakReference<>(application);
            application.registerActivityLifecycleCallbacks(CALLBACKS);
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not follow the search windows", failure);
        }
    }

    /**
     * From TikTok's search page's onViewCreated (#522): the search box, what shows under it before
     * you type and, as its child, the results. Since 48.1.3 that page lives inside TikTok's main
     * window instead of a window of its own, so the window census above never walked it. It is
     * walked each time it settles while attached, with the popups over it and whatever in the
     * rest of its window looks like a reward. A page inside a search window is left to that
     * window's own walk. Touches no view.
     */
    public static void watchSearchPage(Object page, View root) {
        try {
            if (page == null || root == null || !SearchSuggestions.shouldHideRewards()) return;
            Activity window = activityOf(root.getContext());
            if (window != null && isSearchWindow(window)) return;
            new Watcher(window, root, page.getClass().getSimpleName()).start();
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not follow the search page", failure);
        }
    }

    private static Activity activityOf(Context context) {
        for (int depth = 0; context != null && depth < 8; depth++) {
            if (context instanceof Activity) return (Activity) context;
            if (!(context instanceof ContextWrapper)) return null;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }

    /**
     * The coin pendant over Shop's search results (EcSearchCoinAssem), handed over first thing in
     * its onViewCreated. TikTok's shopping module builds it from its own config, so none of the
     * search rewards services the switch withholds is asked first.
     */
    public static void hideShopSearchCoin(View view) {
        try {
            if (view == null || !SearchSuggestions.shouldHideRewards()) return;
            view.setVisibility(View.GONE);
            if (!recording()) return;
            synchronized (ENTRIES) {
                shopCoinsRemoved++;
            }
            note("Shop search", view, "removed by Hide search rewards");
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not hide Shop search's coin pendant", failure);
        }
    }

    /** One answer of a rewards service getter: whether TikTok had its rewards module loaded. */
    static void rewardsModuleAsked(boolean loaded) {
        try {
            if (!recording()) return;
            synchronized (ENTRIES) {
                rewardsAsked++;
                if (loaded) rewardsLoaded++;
            }
            register();
        } catch (Throwable ignored) {
            // A count missed beats a rewards getter that throws.
        }
    }

    static boolean recording() {
        return SearchSuggestions.shouldHideRewards() && BaseSettings.DEBUG.get();
    }

    /** TikTok's search windows: the search page, Shop's search and the other search screens. */
    static boolean isSearchWindow(Activity activity) {
        String name = activity.getClass().getName();
        return name.contains(".search.") || name.endsWith("SearchActivity");
    }

    private static void watch(Activity activity) {
        if (WATCHERS.containsKey(activity) || activity.getWindow() == null) return;
        Watcher watcher = new Watcher(activity, activity.getWindow().getDecorView(), null);
        WATCHERS.put(activity, watcher);
        watcher.start();
    }

    /** Keeps each view under {@code root} once, by what it is. Main thread only. */
    static void walk(String page, View root) {
        walk(page, root, null);
    }

    /**
     * With {@code skip}, the branch already walked is left out and only the shown views whose
     * names look like a reward are kept.
     */
    private static void walk(String page, View root, View skip) {
        if (root == null || !recording()) return;
        Resources resources = root.getResources();
        int[] budget = {MAX_VIEWS_PER_WALK};
        Set<String> seenThisWalk = new HashSet<>();
        visit(page, root, 0, resources, budget, seenThisWalk, skip);
    }

    private static void visit(String page, View view, int depth, Resources resources, int[] budget,
                              Set<String> seenThisWalk, View skip) {
        if (view == skip || budget[0]-- <= 0) return;
        record(page, view, resources, seenThisWalk, skip != null);
        if (!(view instanceof ViewGroup) || depth + 1 >= MAX_DEPTH) return;
        ViewGroup group = (ViewGroup) view;
        for (int index = 0; index < group.getChildCount(); index++) {
            View child = group.getChildAt(index);
            if (child != null) visit(page, child, depth + 1, resources, budget, seenThisWalk, skip);
        }
    }

    private static void record(String page, View view, Resources resources, Set<String> seenThisWalk,
                               boolean rewardsOnly) {
        String type = view.getClass().getName();
        String entry = entryName(view, resources);
        String template = template(view);
        // A framework leaf with no name of its own (a text, an icon, a spacer) says nothing about
        // which widget it sits in; the widget around it is kept instead.
        if (entry == null && template == null && isFramework(type) && !(view instanceof ViewGroup)) return;
        boolean rewardLike = rewardLike(type) || rewardLike(entry) || rewardLike(template);
        boolean shown = view.isShown();
        if (rewardsOnly && !(rewardLike && shown)) return;
        StringBuilder line = new StringBuilder(page).append(": ").append(type);
        if (entry != null) line.append(" #").append(entry);
        if (template != null) line.append(" template ").append(template);
        put(line.toString(), rewardLike, shown ? "shown" : "hidden", seenThisWalk);
    }

    private static void note(String page, View view, String state) {
        String line = page + ": " + view.getClass().getName();
        String entry = entryName(view, view.getResources());
        if (entry != null) line += " #" + entry;
        put(line, true, state, null);
    }

    private static void put(String line, boolean rewardLike, String state, Set<String> seenThisWalk) {
        synchronized (ENTRIES) {
            Entry entry = ENTRIES.get(line);
            if (entry == null) {
                if (ENTRIES.size() >= MAX_ENTRIES) {
                    notListed++;
                    return;
                }
                entry = new Entry(line, rewardLike);
                ENTRIES.put(line, entry);
            }
            // A view the switch removed stays removed in the report, whatever a later walk saw.
            if (entry.state == null || !entry.state.startsWith("removed")) entry.state = state;
            if (seenThisWalk == null || seenThisWalk.add(line)) entry.walks++;
        }
        register();
    }

    private static void register() {
        if (registered) return;
        registered = true;
        LogBufferManager.registerReportSection(INSTANCE);
    }

    @Override
    public String title() {
        return TITLE;
    }

    @Override
    public List<String> lines() {
        List<String> lines = new ArrayList<>();
        synchronized (ENTRIES) {
            if (rewardsAsked > 0) {
                lines.add("Rewards module asked for " + times(rewardsAsked) + ", loaded " + rewardsLoaded
                        + " of them, answered not loaded each time");
            }
            if (shopCoinsRemoved > 0) lines.add("Shop search coin pendant removed " + times(shopCoinsRemoved));
            if (ENTRIES.isEmpty()) return lines;
            lines.add("Each view once: class, resource name, template; never its text. "
                    + "Reward-like names first.");
            for (boolean rewardLike : new boolean[]{true, false}) {
                for (Entry entry : ENTRIES.values()) {
                    if (entry.rewardLike != rewardLike) continue;
                    lines.add(entry.line + ", " + entry.state
                            + (entry.walks > 1 ? ", seen in " + entry.walks + " walks" : ""));
                }
            }
            if (notListed > 0) lines.add("(" + notListed + " more views not listed)");
        }
        return lines;
    }

    private static String times(int count) {
        return count + (count == 1 ? " time" : " times");
    }

    /** The windows a search page opened over itself: a popup, a bubble, a sheet. API 29 and up. */
    private static List<View> popupsOf(Activity activity, View decor) {
        List<View> popups = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 29) {
            Set<android.os.IBinder> owners = new HashSet<>();
            android.os.IBinder token = activity == null || activity.getWindow() == null
                    ? null : activity.getWindow().getAttributes().token;
            if (token != null) owners.add(token);
            if (decor.getWindowToken() != null) owners.add(decor.getWindowToken());
            for (View root : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                if (root == decor || !root.isShown()) continue;
                ViewGroup.LayoutParams params = root.getLayoutParams();
                if (!(params instanceof WindowManager.LayoutParams)) continue;
                WindowManager.LayoutParams window = (WindowManager.LayoutParams) params;
                if (window.type != WindowManager.LayoutParams.TYPE_BASE_APPLICATION
                        && owners.contains(window.token)) {
                    popups.add(root);
                }
            }
        }
        return popups;
    }

    private static boolean isFramework(String type) {
        return type.startsWith("android.") || type.startsWith("androidx.")
                || type.startsWith("com.google.android.material.");
    }

    static boolean rewardLike(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        for (String word : REWARD_WORDS) {
            if (lower.contains(word)) return true;
        }
        return false;
    }

    private static String entryName(View view, Resources resources) {
        int id = view.getId();
        if (id == View.NO_ID || resources == null) return null;
        try {
            return resources.getResourceEntryName(id);
        } catch (Resources.NotFoundException generated) {
            // View.generateViewId() and ids set in code have no name.
            return null;
        }
    }

    /** The template a Lynx, Spark or web view loads, described by {@link #describeAddress}. */
    private static String template(View view) {
        Class<?> type = view.getClass();
        String lower = type.getName().toLowerCase(Locale.ROOT);
        if (!(view instanceof android.webkit.WebView) && !lower.contains("lynx") && !lower.contains("spark")
                && !lower.contains("hybrid")) {
            return null;
        }
        Method getter = GETTERS.get(type);
        if (getter == null) {
            getter = NO_GETTER;
            for (String name : TEMPLATE_GETTERS) {
                try {
                    Method found = type.getMethod(name);
                    if (CharSequence.class.isAssignableFrom(found.getReturnType())
                            || Uri.class.isAssignableFrom(found.getReturnType())) {
                        getter = found;
                        break;
                    }
                } catch (NoSuchMethodException | LinkageError | RuntimeException absent) {
                    // The next getter.
                }
            }
            GETTERS.put(type, getter);
        }
        if (getter == NO_GETTER) return null;
        try {
            Object address = getter.invoke(view);
            return address == null ? null : describeAddress(address.toString());
        } catch (ReflectiveOperationException | RuntimeException unreadable) {
            return null;
        }
    }

    /**
     * A Lynx or web address as its place alone: an app address keeps its page name (lynxview), a
     * web address loses its host, and of the query only the parameters that name the template
     * (surl, url, channel, bundle) are kept, each a place in turn. A segment that holds six digits
     * in a row or starts with @ shows as "*", so no id or handle gets through.
     */
    static String describeAddress(String address) {
        if (address == null || address.trim().isEmpty()) return null;
        String place = address.trim();
        String query = "";
        int fragment = place.indexOf('#');
        if (fragment >= 0) place = place.substring(0, fragment);
        int question = place.indexOf('?');
        if (question >= 0) {
            query = place.substring(question + 1);
            place = place.substring(0, question);
        }
        StringBuilder out = new StringBuilder(placeOf(place));
        for (String pair : query.split("&")) {
            int equals = pair.indexOf('=');
            if (equals <= 0) continue;
            String name = pair.substring(0, equals).toLowerCase(Locale.ROOT);
            if (!TEMPLATE_PARAMETERS.contains(name)) continue;
            String value = Uri.decode(pair.substring(equals + 1));
            for (char end : new char[]{'?', '#'}) {
                int cut = value.indexOf(end);
                if (cut >= 0) value = value.substring(0, cut);
            }
            String described = placeOf(value);
            if (!described.isEmpty()) out.append(' ').append(name).append(' ').append(described);
        }
        String text = out.toString().trim();
        if (text.isEmpty()) return null;
        return text.length() > MAX_TEMPLATE ? text.substring(0, MAX_TEMPLATE) : text;
    }

    private static String placeOf(String address) {
        String rest = address;
        int scheme = address.indexOf("://");
        if (scheme >= 0) {
            String name = address.substring(0, scheme).toLowerCase(Locale.ROOT);
            rest = address.substring(scheme + 3);
            if (name.equals("http") || name.equals("https")) {
                int slash = rest.indexOf('/');
                rest = slash >= 0 ? rest.substring(slash + 1) : "";
            }
        }
        StringBuilder out = new StringBuilder();
        for (String segment : rest.split("/")) {
            if (segment.isEmpty()) continue;
            if (out.length() > 0) out.append('/');
            out.append(segment.startsWith("@") || longDigitRun(segment) || segment.contains("=") ? "*" : segment);
        }
        return out.toString();
    }

    private static boolean longDigitRun(String segment) {
        int run = 0;
        for (int index = 0; index < segment.length(); index++) {
            run = Character.isDigit(segment.charAt(index)) ? run + 1 : 0;
            if (run >= 6) return true;
        }
        return false;
    }

    static SearchRewardsCensus sectionForTests() {
        return INSTANCE;
    }

    static void resetForTests() {
        synchronized (ENTRIES) {
            ENTRIES.clear();
            notListed = 0;
            rewardsAsked = 0;
            rewardsLoaded = 0;
            shopCoinsRemoved = 0;
        }
        for (Watcher watcher : new ArrayList<>(WATCHERS.values())) watcher.stop(false);
        WATCHERS.clear();
        Application application = registeredOn.get();
        if (application != null) application.unregisterActivityLifecycleCallbacks(CALLBACKS);
        registeredOn = new WeakReference<>(null);
    }
}
