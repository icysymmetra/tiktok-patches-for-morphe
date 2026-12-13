/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.profile;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.tiktok.blockauthor.BlockAuthorOverlay;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.download.ScrollLoader;
import app.morphe.extension.tiktok.profile.FollowLists.Account;
import app.morphe.extension.tiktok.profile.FollowLists.Format;
import app.morphe.extension.tiktok.profile.FollowLists.Kind;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.FollowListExportPreference;

/**
 * Export on anyone's Followers and Following lists (#549): a button over the list saves the
 * accounts the list holds as a CSV or JSON file, the way Export followers and following saves
 * your own.
 *
 * <p>Nothing here asks TikTok for anything. The accounts are read out of the list's own rows, the
 * ones TikTok loaded to draw it. When the settings ask for more than it holds, the list is
 * scrolled by {@link ScrollLoader}, so TikTok's own load-more fetches the next pages at a
 * person's pace, the same requests a thumb on the list would make. The load ends when TikTok's
 * own list says it has no more, so a list shorter than the count is saved as whole, though the
 * suggested accounts under it keep it scrolling. A private list shows nobody,
 * so nobody is saved. A CAPTCHA (TikTok's anti-crawler event, or anything taking the screen's
 * focus), TikTok's error page for the list, leaving the list and Stop all end the loading at
 * once, and whatever was loaded by then is saved with a note that the file is partial.
 *
 * <p>Only rows of the kind TikTok's follow list cell binds are read, so suggested accounts shown
 * in the same list stay out of the file.
 */
public final class FollowListExport {
    /** Marks the button, which sits in the screen's content view. */
    static final String PILL_TAG = "hushfeed_follow_list_export";
    /** The diagnostic report's name for these hooks. */
    static final String HOOK_FAMILY = "Follow list export";
    /** The follow list's account cell; the one row type it holds is the one read. */
    static final String RELATION_CELL =
            "com.ss.android.ugc.profile.business.ur.following.ui.viewholder.assem.RelationUserCellAssem";
    private static final String USER_CLASS = "com.ss.android.ugc.aweme.profile.model.User";
    /** The base class of TikTok's list view models, the Followers and Following lists' among them. */
    static final String LIST_VIEW_MODEL = "AssemListViewModel";

    /** Why a running export was told to stop. */
    enum Halt { TAPPED, CHECK, ERROR }

    /** A Followers or Following screen TikTok made: the screen, its view and which list it is. */
    static final class Screen {
        final WeakReference<Object> fragment;
        final WeakReference<View> view;
        final Kind kind;

        Screen(@Nullable Object fragment, View view, Kind kind) {
            this.fragment = new WeakReference<>(fragment);
            this.view = new WeakReference<>(view);
            this.kind = kind;
        }
    }

    /** The button, which remembers the screen it was last shown for. */
    static final class Pill extends TextView {
        @Nullable Screen screen;

        Pill(Context context) {
            super(context);
        }
    }

    /** Main thread only, like the rest of this class's state. */
    private static final List<Screen> SCREENS = new ArrayList<>();
    private static final Map<Class<?>, List<Field>> LIST_FIELDS = new ConcurrentHashMap<>();
    private static final Map<Class<?>, List<Method>> STATE_GETTERS = new ConcurrentHashMap<>();
    @Nullable private static Run running;
    private static volatile boolean itemLooked;
    @Nullable private static volatile Class<?> itemClass;
    /** The last result or refusal shown, for the tests. */
    @Nullable static volatile String lastSaid;

    private FollowListExport() {
    }

    static boolean enabled() {
        return SettingsStatus.advancedDownloadsEnabled && Settings.FOLLOW_LIST_EXPORT_BUTTON.get();
    }

    /** From the top of TikTok's Followers screen's onViewCreated, with the screen and its view. */
    public static void onFollowersView(@Nullable Object fragment, @Nullable View view) {
        attach(fragment, view, Kind.FOLLOWERS);
    }

    /** From the top of TikTok's Following screen's onViewCreated, with the screen and its view. */
    public static void onFollowingView(@Nullable Object fragment, @Nullable View view) {
        attach(fragment, view, Kind.FOLLOWING);
    }

    /** From the top of either screen's anti-crawler event: TikTok wants a check, so loading stops. */
    public static void onAntiCrawler() {
        haltRun(Halt.CHECK);
    }

    /** From the top of either screen's error page. */
    public static void onListError() {
        haltRun(Halt.ERROR);
    }

    private static void haltRun(Halt why) {
        HookStatus.bound(HOOK_FAMILY, why == Halt.CHECK ? "anti-crawler event" : "error page");
        Utils.runOnMainThreadNowOrLater(() -> {
            Run run = running;
            if (run != null) run.halt(why);
        });
    }

    static void attach(@Nullable Object fragment, @Nullable View view, Kind kind) {
        try {
            if (view == null || !enabled()) return;
            HookStatus.bound(HOOK_FAMILY, kind == Kind.FOLLOWERS ? "Followers screen" : "Following screen");
            for (int index = SCREENS.size() - 1; index >= 0; index--) {
                View shown = SCREENS.get(index).view.get();
                if (shown == null) SCREENS.remove(index);
                else if (shown == view) return;
            }
            SCREENS.add(new Screen(fragment, view, kind));
            view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View attached) {
                    attached.post(() -> watch(attached));
                }

                @Override public void onViewDetachedFromWindow(View detached) {
                }
            });
            if (view.isAttachedToWindow()) view.post(() -> watch(view));
        } catch (Throwable failure) {
            Logger.printException(() -> "Follow list export: could not watch the list screen", failure);
        }
    }

    /** Puts the button in the screen's content view, once, and keeps it to the list on screen. */
    private static void watch(View view) {
        try {
            Activity activity = activityOf(view.getContext());
            ViewGroup content = activity == null ? null : activity.findViewById(android.R.id.content);
            if (content == null) return;
            if (content.findViewWithTag(PILL_TAG) == null) {
                Pill pill = pill(activity);
                FrameLayout.LayoutParams place = new FrameLayout.LayoutParams(-2, -2,
                        Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
                WindowInsets insets = content.getRootWindowInsets();
                place.bottomMargin = dp(activity, 24) + (insets == null ? 0 : insets.getSystemWindowInsetBottom());
                content.addView(pill, place);
                ViewTreeObserver observer = content.getViewTreeObserver();
                observer.addOnGlobalLayoutListener(() -> refresh(activity));
                observer.addOnScrollChangedListener(() -> refresh(activity));
            }
            refresh(activity);
        } catch (Throwable failure) {
            Logger.printException(() -> "Follow list export: could not add the button", failure);
        }
    }

    private static Pill pill(Activity activity) {
        Pill pill = new Pill(activity);
        pill.setTag(PILL_TAG);
        pill.setVisibility(View.GONE);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        pill.setTypeface(Typeface.DEFAULT_BOLD);
        pill.setTextColor(0xFFFFFFFF);
        pill.setSingleLine(true);
        pill.setGravity(Gravity.CENTER);
        pill.setMinHeight(dp(activity, 44));
        int across = dp(activity, 20);
        int down = dp(activity, 10);
        pill.setPadding(across, down, across, down);
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xFFFE2C55);
        background.setCornerRadius(dp(activity, 22));
        pill.setBackground(background);
        pill.setElevation(dp(activity, 6));
        pill.setOnClickListener(tapped -> tapped((Pill) tapped));
        return pill;
    }

    /**
     * Shows the button while a list it watches is on screen, as Stop with the count while that
     * screen's export runs, and hides it otherwise. Only what changed is set, since this runs on
     * every layout and a set text lays the screen out again.
     */
    static void refresh(Activity activity) {
        ViewGroup content = activity.findViewById(android.R.id.content);
        View found = content == null ? null : content.findViewWithTag(PILL_TAG);
        if (!(found instanceof Pill)) return;
        Pill pill = (Pill) found;
        Run run = running;
        Screen screen = null;
        String text = null;
        if (run != null && run.activity.get() == activity) {
            text = L10n.f(activity, "%1$s (%2$s)", L10n.t(activity, "Stop"),
                    NumberFormat.getIntegerInstance().format(run.accounts.size()));
        } else if (enabled()) {
            screen = screenShown(activity);
            if (screen != null) text = format() == Format.JSON
                    ? L10n.t(activity, "Export JSON") : L10n.t(activity, "Export CSV");
        }
        pill.screen = screen;
        int visibility = text == null ? View.GONE : View.VISIBLE;
        if (pill.getVisibility() != visibility) pill.setVisibility(visibility);
        if (text != null && !TextUtils.equals(pill.getText(), text)) pill.setText(text);
    }

    @Nullable
    private static Screen screenShown(Activity activity) {
        for (Screen screen : SCREENS) {
            View view = screen.view.get();
            if (view != null && view.isAttachedToWindow() && view.isShown()
                    && activityOf(view.getContext()) == activity && ScrollLoader.mostlyOnScreen(view)) {
                return screen;
            }
        }
        return null;
    }

    static void tapped(Pill pill) {
        Activity activity = activityOf(pill.getContext());
        if (activity == null) return;
        Run run = running;
        if (run != null) {
            if (run.activity.get() == activity) run.halt(Halt.TAPPED);
            else Utils.showToastShort(L10n.t("A list is already being read"));
            return;
        }
        Screen screen = pill.screen;
        if (screen != null) start(activity, screen);
    }

    static Format format() {
        return "json".equals(Settings.FOLLOW_LIST_EXPORT_FORMAT.get()) ? Format.JSON : Format.CSV;
    }

    /** Main thread: saves what is loaded, or loads up to the count asked for first. */
    static void start(Activity activity, Screen screen) {
        try {
            View root = screen.view.get();
            View list = root == null ? null : listOf(root);
            List<Account> loaded = list == null ? new ArrayList<>() : accounts(list);
            int wanted = Math.max(0, Settings.FOLLOW_LIST_EXPORT_COUNT.get());
            Logger.printInfo(() -> "Follow list export asked for: " + screen.kind + ", " + wanted
                    + " accounts, " + loaded.size() + " loaded");
            if (loaded.isEmpty()) {
                // A private list, an empty one, or one still loading: nothing to read, nothing asked for.
                lastSaid = L10n.t("No accounts are showing in this list");
                Utils.showToastLong(L10n.t("No accounts are showing in this list"));
                return;
            }
            Object fragment = screen.fragment.get();
            String owner = ownerName(fragment);
            Format format = format();
            // A list shorter than the count asked for, with TikTok saying it has no more, is whole.
            if (wanted == 0 || loaded.size() >= wanted || Boolean.FALSE.equals(hasMore(fragment))) {
                finish(activity, screen.kind, format, owner, loaded, FollowLists.End.DONE, wanted);
                return;
            }
            Run run = new Run(activity, screen.kind, format, owner, wanted, fragment, list, loaded);
            running = run;
            Utils.showToastShort(L10n.t("Loading more of the list"));
            run.loader = ScrollLoader.start(activity, list, wanted, run::count, run::atEnd, run::ended);
            refresh(activity);
        } catch (Throwable failure) {
            running = null;
            Logger.printException(() -> "Follow list export could not start", failure);
            say(activity, L10n.t(activity, "Couldn't read the list. Try again in a moment."));
        }
    }

    /** One export loading more of its list. */
    static final class Run {
        final WeakReference<Activity> activity;
        final Kind kind;
        final Format format;
        final String owner;
        final int wanted;
        final WeakReference<Object> fragment;
        final WeakReference<View> list;
        /** The most accounts the list has held during the run. */
        List<Account> accounts;
        @Nullable ScrollLoader loader;
        @Nullable Halt halt;

        Run(Activity activity, Kind kind, Format format, String owner, int wanted, @Nullable Object fragment,
                View list, List<Account> loaded) {
            this.activity = new WeakReference<>(activity);
            this.kind = kind;
            this.format = format;
            this.owner = owner;
            this.wanted = wanted;
            this.fragment = new WeakReference<>(fragment);
            this.list = new WeakReference<>(list);
            this.accounts = loaded;
        }

        /** TikTok's list says it has no more to load. */
        boolean atEnd() {
            return Boolean.FALSE.equals(hasMore(fragment.get()));
        }

        int count() {
            View view = list.get();
            if (view != null) {
                List<Account> now = accounts(view);
                if (now.size() >= accounts.size()) accounts = now;
            }
            Activity shown = activity.get();
            if (shown != null) refresh(shown);
            return accounts.size();
        }

        void halt(Halt why) {
            if (halt == null) halt = why;
            ScrollLoader load = loader;
            if (load != null) load.stop();
        }

        void ended(ScrollLoader.End end, int count) {
            if (running == this) running = null;
            FollowLists.End result = FollowLists.End.DONE;
            switch (end) {
                case LIST_END:
                    break;
                case BOTTOM:
                    View view = list.get();
                    result = bottomEnd(hasMore(fragment.get()), view != null && view.canScrollVertically(1));
                    break;
                case COVERED:
                    result = FollowLists.End.STOPPED;
                    Utils.showToastLong(L10n.t("Stopped. Something opened over the list."));
                    break;
                case LEFT:
                    result = FollowLists.End.STOPPED;
                    Utils.showToastLong(L10n.t("Stopped because you left the list"));
                    break;
                case STOPPED:
                    if (halt == Halt.CHECK) {
                        result = FollowLists.End.STOPPED;
                        Utils.showToastLong(L10n.t("Stopped. TikTok asked for a check."));
                    } else if (halt == Halt.ERROR) {
                        result = FollowLists.End.FAILED;
                        Utils.showToastLong(L10n.t("Stopped. TikTok showed an error."));
                    } else {
                        result = FollowLists.End.STOPPED;
                    }
                    break;
                default:
                    break;
            }
            Activity shown = activity.get();
            if (shown != null) refresh(shown);
            finish(shown, kind, format, owner, accounts, result, wanted);
        }
    }

    /**
     * How a load that ran out of new rows ended. TikTok's own word wins: with nothing more to load
     * the list is whole, with more it stopped answering. Without its word, a list that still
     * scrolls had a page that never came.
     */
    static FollowLists.End bottomEnd(@Nullable Boolean more, boolean stillScrolls) {
        boolean partial = more != null ? more : stillScrolls;
        return partial ? FollowLists.End.FAILED : FollowLists.End.DONE;
    }

    /**
     * TikTok's own word on whether the list has more to load, or null when it can't be read. The
     * screen's list view model keeps it in its state's payload, set from each page's answer: the
     * flag its own load-more checks and logs as "hasMore". Those names are renamed in every build,
     * so the flag is found by its shape, the one object in the payload that holds nothing but a
     * yes or no. Main thread.
     */
    @Nullable
    static Boolean hasMore(@Nullable Object fragment) {
        if (fragment == null) return null;
        try {
            for (Object value : fieldValues(fragment)) {
                Object model = listModel(value);
                Boolean more = model == null ? null : hasMoreIn(model);
                if (more != null) {
                    HookStatus.bound(HOOK_FAMILY, "list end flag");
                    return more;
                }
            }
        } catch (RuntimeException unreadable) {
            Logger.printInfo(() -> "Follow list export couldn't read whether the list has more", unreadable);
        }
        return null;
    }

    /** The screen's list view model, when {@code value} is one or a lazy that has already made one. */
    @Nullable
    private static Object listModel(@Nullable Object value) {
        if (value == null || value instanceof View || value instanceof Context || platform(value.getClass())) return null;
        if (isListModel(value.getClass())) return value;
        // Read only a view model already made: asking a lazy for one it hasn't made would make it.
        if (!Boolean.TRUE.equals(Reflect.invoke(value, "isInitialized"))) return null;
        Object made = Reflect.invoke(value, "getValue");
        return made != null && isListModel(made.getClass()) ? made : null;
    }

    private static boolean isListModel(Class<?> type) {
        for (Class<?> current = type; current != null && current != Object.class; current = current.getSuperclass()) {
            if (LIST_VIEW_MODEL.equals(current.getSimpleName())) return true;
        }
        return false;
    }

    /**
     * The flag in the view model's state. Its state getter has two shapes beside a list one of the
     * same name, so each is asked until one answers with a payload.
     */
    @Nullable
    private static Boolean hasMoreIn(Object model) {
        for (Method getter : stateGetters(model.getClass())) {
            Object state;
            try {
                state = getter.invoke(model);
            } catch (ReflectiveOperationException | RuntimeException unreadable) {
                continue;
            }
            Boolean more = flagIn(Reflect.invoke(state, "getPayload"));
            if (more != null) return more;
        }
        return null;
    }

    private static List<Method> stateGetters(Class<?> type) {
        List<Method> getters = STATE_GETTERS.get(type);
        if (getters != null) return getters;
        getters = new ArrayList<>();
        for (Class<?> current = type; current != null && current != Object.class; current = current.getSuperclass()) {
            for (Method method : current.getDeclaredMethods()) {
                if (!"getState".equals(method.getName()) || method.getParameterTypes().length != 0
                        || method.getReturnType().isPrimitive() || Modifier.isStatic(method.getModifiers())) continue;
                try {
                    method.setAccessible(true);
                    getters.add(method);
                } catch (RuntimeException closed) {
                    // Left out: a getter that can't be opened can't be asked either.
                }
            }
        }
        STATE_GETTERS.put(type, getters);
        return getters;
    }

    /** The payload's has-more flag: the one object it holds whose only field is a yes or no. */
    @Nullable
    static Boolean flagIn(@Nullable Object payload) {
        if (payload == null || platform(payload.getClass())) return null;
        Boolean found = null;
        for (Object held : fieldValues(payload)) {
            if (held == null || platform(held.getClass())) continue;
            Field only = onlyField(held.getClass());
            if (only == null || only.getType() != boolean.class) continue;
            if (found != null) return null;
            try {
                found = only.getBoolean(held);
            } catch (IllegalAccessException | RuntimeException unreadable) {
                return null;
            }
        }
        return found;
    }

    /** The one instance field {@code type} and its superclasses hold, opened, or null. */
    @Nullable
    private static Field onlyField(Class<?> type) {
        Field only = null;
        for (Class<?> current = type; current != null && current != Object.class; current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) continue;
                if (only != null) return null;
                only = field;
            }
        }
        if (only == null) return null;
        try {
            only.setAccessible(true);
        } catch (RuntimeException closed) {
            return null;
        }
        return only;
    }

    /**
     * Saves the accounts on a thread of its own and shows how it went. A list longer than the
     * count asked for is cut to it, and the note says so.
     */
    static void finish(@Nullable Activity activity, Kind kind, Format format, String owner,
            List<Account> accounts, FollowLists.End end, int wanted) {
        List<Account> kept = accounts;
        FollowLists.End said = end;
        if (wanted > 0 && accounts.size() > wanted) {
            kept = new ArrayList<>(accounts.subList(0, wanted));
            if (end == FollowLists.End.DONE) said = FollowLists.End.CAPPED;
        }
        FollowLists.Result result = new FollowLists.Result(kept, said);
        Context app = Utils.getContext();
        if (app == null && activity != null) app = activity.getApplicationContext();
        Context writer = app;
        WeakReference<Activity> shown = new WeakReference<>(activity);
        boolean started = writer != null && Utils.runOnOwnThread("Metra-follow-list-export", () -> {
            String message;
            try {
                message = FollowListExportPreference.saveShown(writer, kind, format, owner, result, wanted);
            } catch (Throwable failure) {
                Logger.printException(() -> "Follow list export could not save", failure);
                message = L10n.t(writer, "The file couldn't be saved. Try again.");
            }
            String text = message;
            Logger.printInfo(() -> "Follow list export ended: " + result.end + " with "
                    + result.accounts.size() + " accounts. " + text.replace('\n', ' '));
            Utils.runOnMainThread(() -> say(shown.get(), text));
        });
        if (!started) say(activity, L10n.t("The file couldn't be saved. Try again."));
    }

    private static void say(@Nullable Activity activity, String message) {
        lastSaid = message;
        ViewGroup root = activity == null || activity.isFinishing() || activity.isDestroyed()
                ? null : activity.findViewById(android.R.id.content);
        BlockAuthorOverlay.showNoticeBanner(root, message);
    }

    /** The list under the screen's view holding the most accounts, or null when none holds any. */
    @Nullable
    static View listOf(View root) {
        View best = null;
        int most = 0;
        for (View list : ScrollLoader.listsShown(root)) {
            int count = accounts(list).size();
            if (count > most) {
                most = count;
                best = list;
            }
        }
        return best;
    }

    /** The accounts a list holds, in its order, each once. */
    static List<Account> accounts(View list) {
        Map<String, Account> accounts = new LinkedHashMap<>();
        for (Object row : rowsOf(Reflect.invoke(list, "getAdapter"))) {
            Object user = userIn(row);
            String uid = Reflect.string(user, "getUid", "uid");
            if (uid == null || accounts.containsKey(uid)) continue;
            accounts.put(uid, new Account(uid, text(user, "getUniqueId", "uniqueId"),
                    text(user, "getNickname", "nickname"), text(user, "getSecUid", "secUid"),
                    number(Reflect.property(user, "getFollowStatus", "followStatus")),
                    number(Reflect.property(user, "getFollowerStatus", "followerStatus"))));
        }
        return new ArrayList<>(accounts.values());
    }

    /** A row's account, when the row is one the follow list cell draws. */
    @Nullable
    static Object userIn(@Nullable Object row) {
        if (row == null) return null;
        Class<?> item = relationItem(row.getClass().getClassLoader());
        if (item != null && !item.isInstance(row)) return null;
        return FollowStatus.userOf(row);
    }

    /**
     * The rows the adapter draws: of the lists it holds, or its fields hold one step down, the one
     * with the most accounts in it. The fields are TikTok's own, renamed in every build, so they
     * are found by their type.
     */
    static List<?> rowsOf(@Nullable Object adapter) {
        if (adapter == null) return Collections.emptyList();
        List<?> best = Collections.emptyList();
        int most = 0;
        List<List<?>> lists = new ArrayList<>();
        for (Object value : fieldValues(adapter)) {
            if (value instanceof List) {
                lists.add((List<?>) value);
            } else if (value != null && !(value instanceof View) && !(value instanceof Context) && !platform(value.getClass())) {
                for (Object inner : fieldValues(value)) if (inner instanceof List) lists.add((List<?>) inner);
            }
        }
        for (List<?> list : lists) {
            List<?> copy;
            try {
                copy = new ArrayList<>(list);
            } catch (RuntimeException changing) {
                continue;
            }
            int count = 0;
            for (Object row : copy) if (userIn(row) != null) count++;
            if (count > most) {
                most = count;
                best = copy;
            }
        }
        return best;
    }

    private static List<Object> fieldValues(Object owner) {
        List<Object> values = new ArrayList<>();
        for (Field field : fieldsOf(owner.getClass())) {
            try {
                values.add(field.get(owner));
            } catch (Throwable unreadable) {
                // A field that can't be read holds no rows of ours.
            }
        }
        return values;
    }

    private static List<Field> fieldsOf(Class<?> type) {
        List<Field> fields = LIST_FIELDS.get(type);
        if (fields != null) return fields;
        fields = new ArrayList<>();
        for (Class<?> current = type; current != null && current != Object.class; current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                Class<?> held = field.getType();
                if (Modifier.isStatic(field.getModifiers()) || held.isPrimitive() || held.isArray()
                        || held == String.class) continue;
                try {
                    field.setAccessible(true);
                    fields.add(field);
                } catch (Throwable closed) {
                    // Left out: a field that can't be opened can't be read either.
                }
            }
        }
        LIST_FIELDS.put(type, fields);
        return fields;
    }

    private static boolean platform(Class<?> type) {
        String name = type.getName();
        return name.startsWith("java.") || name.startsWith("javax.") || name.startsWith("android.")
                || name.startsWith("kotlin.");
    }

    /**
     * The row type the follow list cell binds: the one type among the cell's own fields that holds
     * an account. Null when the cell can't be found or holds two, and then every row with an
     * account is read.
     */
    @Nullable
    static Class<?> relationItem(@Nullable ClassLoader loader) {
        if (itemLooked) return itemClass;
        Class<?> found = null;
        try {
            Class<?> cell = Class.forName(RELATION_CELL, false, loader);
            for (Field field : cell.getDeclaredFields()) {
                Class<?> type = field.getType();
                if (type == cell || type.isPrimitive() || type.isArray() || platform(type) || !holdsUser(type)) continue;
                if (found != null && found != type) {
                    found = null;
                    break;
                }
                found = type;
            }
        } catch (Throwable missing) {
            found = null;
        }
        Class<?> item = found;
        if (item == null) Logger.printInfo(() -> "Follow list export found no follow list row type, so it reads every account row");
        itemClass = item;
        itemLooked = true;
        return item;
    }

    private static boolean holdsUser(Class<?> type) {
        for (Class<?> current = type; current != null && current != Object.class; current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (USER_CLASS.equals(field.getType().getName())) return true;
            }
        }
        return false;
    }

    /**
     * The name the file goes by: the list owner's @username, or their user ID when the screen's
     * account isn't the one the list was opened for.
     */
    static String ownerName(@Nullable Object fragment) {
        Object user = fragment == null ? null : FollowStatus.userOf(fragment);
        Object arguments = Reflect.invoke(fragment, "getArguments");
        String uid = arguments instanceof Bundle ? ((Bundle) arguments).getString("uid", "") : "";
        String userUid = Reflect.string(user, "getUid", "uid");
        String handle = Reflect.string(user, "getUniqueId", "uniqueId");
        if (handle != null && (uid.isEmpty() || uid.equals(userUid))) return handle;
        return uid;
    }

    private static String text(Object user, String getter, String field) {
        String value = Reflect.string(user, getter, field);
        return value == null ? "" : value;
    }

    private static int number(@Nullable Object value) {
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }

    @Nullable
    private static Activity activityOf(@Nullable Context context) {
        for (Context current = context; current instanceof ContextWrapper; current = ((ContextWrapper) current).getBaseContext()) {
            if (current instanceof Activity) return (Activity) current;
        }
        return null;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static void resetForTests() {
        Run run = running;
        running = null;
        if (run != null && run.loader != null) run.loader.stop();
        SCREENS.clear();
        itemLooked = false;
        itemClass = null;
        lastSaid = null;
    }
}
