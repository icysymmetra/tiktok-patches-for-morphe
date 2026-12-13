/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.interaction;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.reflect.Field;
import java.text.DateFormat;
import java.text.NumberFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.tiktok.blockauthor.Reflect;
import app.morphe.extension.tiktok.feed.AuthorRegion;
import app.morphe.extension.tiktok.profile.ProfileBackground;
import app.morphe.extension.tiktok.publishdate.AlwaysShowPublishDatePatch;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.ScreenColors;
import app.morphe.extension.tiktok.settings.preference.SettingsUi;

/**
 * Account facts: what TikTok's own account model already holds about a profile, shown from a
 * button on the profile's share sheet beside the copy buttons. Nothing is fetched. The fields
 * are filled from the profile response (create_time, region, account_region, language,
 * pay_grade, aweme_count, favoriting_count, collect_count, forward_count, unique_id_modify_time,
 * nick_name_modify_ts, secret, has_open_favorite and sec_uid, has_open_favorite being what the
 * profile's own tab pager reads to show the liked videos tab) and read by their real names. pay_grade becomes the model's userHonor, whose level is the
 * gifter level LIVE shows; nothing in TikTok's own screens reads it off this model (#487).
 * A date, name or level the server didn't send says Unknown rather than guessing. secret and
 * has_open_favorite can't say that, so they only get a line when they're true. When the
 * profile's model lacks the join date, region or language, the same account's author model on
 * one of the videos behind the sheet gives it. A join date no model holds comes from the
 * account's ID, whose top 32 bits are the time TikTok made it.
 *
 * The links to the profile picture at each size, to the profile cover and to the banner come last,
 * read from the same model's avatar, cover_url and profile background addresses (Profile cover
 * hides the cover and the banner alike), and the gifter points beside the level come from
 * pay_grade's now_diamond, next_diamond and total_diamond_count. TikTok's app reads none of those
 * three itself on 48.0.2, so they're shown as sent, and only when above zero. The model has no
 * device or OS field. A tap on any value copies just that value (#549).
 *
 * 48.1.3 builds the profile's model from a new profile response that carries uid, sec_uid and the
 * register time but no pay_grade or region, so the gifter level falls back to honor_info's level
 * on a video's author model, shown without points, and the numeric user ID gets a line of its
 * own beside the SecUID (#581).
 *
 * Hide lines in Account facts leaves chosen lines off, and Account facts in rounded bars draws
 * each line as a bar of its own. The level's line also carries now_diamond over next_diamond
 * while the account is short of the next level (#549).
 */
public final class AccountFacts {
    static final String SHOW_FACTS = "Account facts";
    static final String FACTS_COPIED = "Account facts copied";
    static final String VALUE_COPIED = "Copied to the clipboard";
    static final String UNKNOWN = "Unknown (TikTok didn't send it)";
    static final String ALL_HIDDEN =
            "Every line is hidden. Clear some boxes under Hide lines in Account facts in Metra settings.";
    /** Tags on a bar's two texts, so the colors can be put back after the dialog's styling. */
    static final String BAR_LABEL = "account_facts_bar_label";
    static final String BAR_VALUE = "account_facts_bar_value";
    static final String LINE_COPY = "account_facts_line_copy";
    static final String COPY_ALL = "Copy all";
    /** Each size of the profile picture: its line, then the model's getter and field. */
    private static final String[][] PICTURES = {
            {"Profile picture (small)", "getAvatarThumb", "avatarThumb"},
            {"Profile picture (medium)", "getAvatarMedium", "avatarMedium"},
            {"Profile picture (large)", "getAvatarLarger", "avatarLarger"},
    };
    /** A seconds value past this is really milliseconds; it's the year 5138 in seconds. */
    private static final long LARGEST_SECONDS = 100_000_000_000L;
    static final String AWEME = "com.ss.android.ugc.aweme.feed.model.Aweme";
    /** Enough other models of one account, about two pages of its grid; the first that holds a fact gives it. */
    private static final int MOST_COPIES = 64;

    private AccountFacts() {
    }

    static boolean enabled() {
        return SettingsStatus.copyIdsEnabled && Settings.ACCOUNT_FACTS.get();
    }

    /** One line of the sheet: its label, which is a key, and its value in the phone's words. */
    static final class Fact {
        final String label;
        final String value;

        Fact(String label, String value) {
            this.label = label;
            this.value = value;
        }
    }

    /** The sheet's lines for {@code user}, in the order they show. */
    static List<Fact> of(Object user, Locale locale, TimeZone zone) {
        return of(user, Collections.emptyList(), locale, zone);
    }

    /**
     * The sheet's lines for {@code user}, with a join date, region or language it lacks taken
     * from the first of {@code copies} that has it. Copies are other models of the same account.
     */
    static List<Fact> of(Object user, List<Object> copies, Locale locale, TimeZone zone) {
        List<Object> sources = new ArrayList<>(copies.size() + 1);
        sources.add(user);
        sources.addAll(copies);
        List<Fact> facts = new ArrayList<>();
        // 47.4.3 renamed the boxed join time to _createTime.
        Long joined = seconds(sources, "_createTime", "createTime", "registerTime");
        if (joined == null) joined = madeAt(Reflect.string(user, "getUid", "uid"));
        facts.add(new Fact("Joined", date(joined, locale, zone)));
        String region = text(sources, "region");
        facts.add(new Fact("Region", country(region, locale)));
        String accountRegion = text(sources, "accountRegion");
        if (accountRegion != null && !accountRegion.equalsIgnoreCase(region)) {
            facts.add(new Fact("Account region", country(accountRegion, locale)));
        }
        facts.add(new Fact("Language", language(text(sources, "language"), locale)));
        Object honor = honor(sources);
        // 48.1.3 builds the profile's model from its new profile response, which has no pay_grade,
        // so the level read Unknown on every profile (#581). A feed video's author model still
        // carries honor_info, the same LIVE level with no points, so then the level stands alone.
        String level = level(honor == null ? liveHonorLevel(sources)
                : Integer.valueOf(((Number) Reflect.readField(honor, "level")).intValue()), locale);
        // now_diamond, next_diamond and total_diamond_count: plain longs, so one left out reads 0.
        Object points = Reflect.readField(honor, "currentDiamond");
        String progress = progress(points, Reflect.readField(honor, "nextDiamond"), locale);
        facts.add(new Fact("Gifter level", progress == null ? level : level + " (" + progress + ")"));
        addCount(facts, "Gifter points", points, locale);
        addCount(facts, "Gifter points for the next level", Reflect.readField(honor, "nextDiamond"), locale);
        Object total = Reflect.readField(honor, "totalDiamond");
        if (!(total instanceof Number && points instanceof Number
                && ((Number) total).longValue() == ((Number) points).longValue())) {
            addCount(facts, "Gifter points in total", total, locale);
        }
        // The counts are plain ints on the model, so one the server left out reads 0 and gets no
        // line. They come from the profile's own model only: a video's author model carries the
        // counts of whenever that video was served, or none (#487).
        addCount(facts, "Posts", Reflect.readField(user, "awemeCount"), locale);
        String liked = count(Reflect.readField(user, "favoritingCount"), locale);
        boolean likesPublic = Boolean.TRUE.equals(Reflect.readField(user, "hasOpenFavorite"));
        if (liked != null || likesPublic) {
            String isPublic = L10n.t("Public");
            facts.add(new Fact("Liked videos",
                    liked == null ? isPublic : likesPublic ? liked + " (" + isPublic + ")" : liked));
        }
        addCount(facts, "Favorites", Reflect.readField(user, "collectCount"), locale);
        // forward_count, which the model calls repostCount.
        addCount(facts, "Reposts", Reflect.readField(user, "repostCount"), locale);
        // A video's author model has unique_id_modify_time set to when the response was made
        // (Login2 47.4.3: 73 models of different accounts shared one second), so the change
        // dates come from the profile's own model only. Nothing here or in TikTok's client drops
        // an old change: the JSON adapter copies the two keys as they came, so a change date
        // missing for an older rename is the profile response leaving it out (#487).
        facts.add(new Fact("Username last changed",
                date(seconds(Reflect.readField(user, "uniqueIdModifyTime")), locale, zone)));
        facts.add(new Fact("Display name last changed",
                date(seconds(Reflect.readField(user, "nickNameModifyTs")), locale, zone)));
        // A plain boolean on the model, so one the server left out reads false. Only true is a
        // fact, and false leaves its line out. 47.4.3 renamed secret to isSecret.
        Object secret = Reflect.readField(user, "isSecret");
        if (secret == null) secret = Reflect.readField(user, "secret");
        if (Boolean.TRUE.equals(secret)) {
            facts.add(new Fact("Private account", L10n.t("Yes")));
        }
        // Last, as they're long and only useful copied: the numeric ID the Copy user ID button
        // copies, then the SecUID (#581).
        String uid = text(sources, "uid");
        facts.add(new Fact("User ID", uid == null ? L10n.t(UNKNOWN) : uid));
        String secUid = text(sources, "secUid");
        facts.add(new Fact("SecUID", secUid == null ? L10n.t(UNKNOWN) : secUid));
        for (String[] picture : PICTURES) {
            String link = link(sources, picture[1], picture[2]);
            facts.add(new Fact(picture[0], link == null ? L10n.t(UNKNOWN) : link));
        }
        // Not every account has a cover, so a missing one gets no line.
        String cover = coverLink(sources);
        if (cover != null) facts.add(new Fact("Profile cover", cover));
        // The banner some accounts set, TikTok's profile background picture, apart from the cover (#549).
        for (Object source : sources) {
            String banner = ProfileBackground.bannerUrl(source);
            if (banner != null) {
                facts.add(new Fact("Profile banner", banner));
                break;
            }
        }
        return facts;
    }

    /** The sheet as text, one "label: value" line per fact, which is also what Copy copies. */
    static String format(List<Fact> facts) {
        StringBuilder text = new StringBuilder();
        for (Fact fact : facts) {
            if (text.length() > 0) text.append('\n');
            text.append(L10n.t(fact.label)).append(": ").append(fact.value);
        }
        return text.toString();
    }

    /**
     * The sheet as shown: the same lines as {@link #format}, with each value drawn as a link that
     * copies just that value when tapped.
     */
    static CharSequence sheet(List<Fact> facts) {
        SpannableStringBuilder text = new SpannableStringBuilder();
        for (Fact fact : facts) {
            if (text.length() > 0) text.append('\n');
            text.append(L10n.t(fact.label)).append(": ");
            int start = text.length();
            text.append(fact.value);
            text.setSpan(new CopyValue(fact.value), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return text;
    }

    /** One line's value, copied on its own when tapped. */
    static final class CopyValue extends ClickableSpan {
        final String value;

        CopyValue(String value) {
            this.value = value;
        }

        @Override
        public void onClick(View widget) {
            if (GestureActions.copyToClipboard(L10n.t("TikTok account facts"), value)) {
                Utils.showToastShort(L10n.t(VALUE_COPIED));
            }
        }

        @Override
        public void updateDrawState(TextPaint paint) {
            // A text view with no link color would draw the value invisible.
            if (paint.linkColor != 0) paint.setColor(paint.linkColor);
            paint.setUnderlineText(false);
        }
    }

    /** From the facts button: the sheet over whatever screen is showing. */
    static void show(Object user) {
        try {
            Activity activity = Utils.getVisibleActivity();
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
            List<Object> copies = copiesOnScreen(activity.getWindow().getDecorView(), user);
            List<Fact> facts = shown(of(user, copies, Locale.getDefault(), TimeZone.getDefault()));
            String text = format(facts);
            String handle = Reflect.string(user, "getUniqueId", "uniqueId");
            SettingsUi.syncDarkMode(activity);
            boolean bars = Settings.ACCOUNT_FACTS_BARS.get();
            // Show the value before copying: a Copy button on each line and the sheet at the bottom.
            boolean sheetMode = CopySheet.enabled();
            boolean views = (bars || sheetMode) && !facts.isEmpty();
            AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                    .setTitle(handle == null ? L10n.t(SHOW_FACTS) : "@" + handle)
                    .setPositiveButton(L10n.t("Close"), null);
            if (facts.isEmpty()) {
                builder.setMessage(L10n.t(ALL_HIDDEN));
            } else {
                if (views) {
                    ScrollView scroll = new ScrollView(activity);
                    scroll.addView(lines(activity, facts, bars, sheetMode));
                    builder.setView(scroll);
                } else {
                    builder.setMessage(sheet(facts));
                }
                builder.setNeutralButton(L10n.t(sheetMode ? COPY_ALL : "Copy"), (ignored, which) -> {
                    if (GestureActions.copyToClipboard(L10n.t("TikTok account facts"), text)) {
                        Utils.showToastShort(L10n.t(FACTS_COPIED));
                    }
                });
            }
            AlertDialog dialog = builder.create();
            dialog.setOnShowListener(ignored -> {
                SettingsUi.styleStandardAlertDialog(dialog);
                if (views && dialog.getWindow() != null) tintBars(dialog.getWindow().getDecorView());
                else linkValues(dialog.findViewById(android.R.id.message));
                if (sheetMode) CopySheet.atTheBottom(dialog);
            });
            dialog.show();
        } catch (Throwable error) {
            Logger.printException(() -> "Could not show the account facts", error);
        }
    }

    /** Lets taps on the sheet's message reach the value under them. */
    static void linkValues(@Nullable View message) {
        if (message instanceof TextView) {
            ((TextView) message).setMovementMethod(LinkMovementMethod.getInstance());
        }
    }

    /** A Unix time in seconds, or null for nothing or zero. A milliseconds value is turned into seconds. */
    @Nullable
    static Long seconds(@Nullable Object value) {
        if (!(value instanceof Number)) return null;
        long raw = ((Number) value).longValue();
        if (raw <= 0) return null;
        return raw > LARGEST_SECONDS ? raw / 1000L : raw;
    }

    /** When TikTok made the account with this ID, in Unix seconds, or null for an ID that carries no time. */
    @Nullable
    static Long madeAt(@Nullable String uid) {
        long seconds = AlwaysShowPublishDatePatch.fromId(uid, System.currentTimeMillis());
        return seconds > 0 ? seconds : null;
    }

    /**
     * pay_grade in the first model holding it with a level, or null when none does. A level of 0
     * is what the server sent and is shown as it came.
     */
    @Nullable
    static Object honor(List<Object> sources) {
        for (Object source : sources) {
            Object honor = Reflect.readField(source, "userHonor");
            if (Reflect.readField(honor, "level") instanceof Number) return honor;
        }
        return null;
    }

    /**
     * honor_info's level in the first model holding one above 0, or null: the LIVE gifter level a
     * feed video's author model carries, with no points beside it (#581). TikTok fills an empty
     * honor_info with level 0, so a 0 here says nothing and isn't shown.
     */
    @Nullable
    static Integer liveHonorLevel(List<Object> sources) {
        for (Object source : sources) {
            Object level = Reflect.readField(Reflect.readField(source, "honorStruct"), "level");
            if (level instanceof Number && ((Number) level).intValue() > 0) return ((Number) level).intValue();
        }
        return null;
    }

    /** The first web address any source holds under the getter or field, or null. */
    @Nullable
    private static String link(List<Object> sources, String getter, String field) {
        for (Object source : sources) {
            String link = link(Reflect.property(source, getter, field));
            if (link != null) return link;
        }
        return null;
    }

    /** The first address in cover_url's first picture that has one, from the first source holding it. */
    @Nullable
    private static String coverLink(List<Object> sources) {
        for (Object source : sources) {
            Object covers = Reflect.property(source, "getCoverUrls", "coverUrls");
            if (!(covers instanceof List)) continue;
            for (Object cover : new ArrayList<>((List<?>) covers)) {
                String link = link(cover);
                if (link != null) return link;
            }
        }
        return null;
    }

    /** The first https address in an address model's url list, or null. */
    @Nullable
    static String link(@Nullable Object address) {
        Object urls = Reflect.property(address, "getUrlList", "urlList");
        if (!(urls instanceof List)) return null;
        for (Object url : new ArrayList<>((List<?>) urls)) {
            if (url instanceof String && "https".equalsIgnoreCase(Uri.parse((String) url).getScheme())) {
                return (String) url;
            }
        }
        return null;
    }

    /**
     * How far the account is toward its next gifter level, "1,500 / 2,000": pay_grade's
     * now_diamond over next_diamond. Null unless both came and the points are short of the next
     * level's. The profile model carries no start of the current level (TikTok's LIVE model maps
     * this_grade_min_diamond to a retired key on 48.0.2 and never reads it), so there's no share
     * of the level to give as a percent.
     */
    @Nullable
    static String progress(@Nullable Object points, @Nullable Object next, Locale locale) {
        if (!(points instanceof Number) || !(next instanceof Number)) return null;
        long have = ((Number) points).longValue();
        long need = ((Number) next).longValue();
        if (have <= 0 || need <= have) return null;
        NumberFormat digits = NumberFormat.getIntegerInstance(locale);
        return digits.format(have) + " / " + digits.format(need);
    }

    /** The switch that leaves {@code label}'s line off the sheet, or null for a line none hides. */
    @Nullable
    static BooleanSetting hiddenBy(String label) {
        switch (label) {
            case "Joined": return Settings.ACCOUNT_FACTS_HIDE_JOINED;
            case "Region":
            case "Account region": return Settings.ACCOUNT_FACTS_HIDE_REGION;
            case "Language": return Settings.ACCOUNT_FACTS_HIDE_LANGUAGE;
            case "Gifter level": return Settings.ACCOUNT_FACTS_HIDE_GIFTER_LEVEL;
            case "Gifter points":
            case "Gifter points for the next level":
            case "Gifter points in total": return Settings.ACCOUNT_FACTS_HIDE_GIFTER_POINTS;
            case "Posts": return Settings.ACCOUNT_FACTS_HIDE_POSTS;
            case "Liked videos": return Settings.ACCOUNT_FACTS_HIDE_LIKED;
            case "Favorites": return Settings.ACCOUNT_FACTS_HIDE_FAVORITES;
            case "Reposts": return Settings.ACCOUNT_FACTS_HIDE_REPOSTS;
            case "Username last changed": return Settings.ACCOUNT_FACTS_HIDE_USERNAME_CHANGE;
            case "Display name last changed": return Settings.ACCOUNT_FACTS_HIDE_NAME_CHANGE;
            case "Private account": return Settings.ACCOUNT_FACTS_HIDE_PRIVATE;
            case "User ID": return Settings.ACCOUNT_FACTS_HIDE_USER_ID;
            case "SecUID": return Settings.ACCOUNT_FACTS_HIDE_SEC_UID;
            case "Profile cover":
            case "Profile banner": return Settings.ACCOUNT_FACTS_HIDE_COVER;
            default: return label.startsWith("Profile picture (") ? Settings.ACCOUNT_FACTS_HIDE_PICTURES : null;
        }
    }

    /** The lines Hide lines in Account facts leaves on the sheet, in their order. */
    static List<Fact> shown(List<Fact> facts) {
        List<Fact> shown = new ArrayList<>(facts.size());
        for (Fact fact : facts) {
            BooleanSetting hide = hiddenBy(fact.label);
            if (hide == null || !hide.get()) shown.add(fact);
        }
        return shown;
    }

    /**
     * The lines as rounded bars, the line's name small over its value, for Account facts in
     * rounded bars. A tap on a bar copies its value, as a tap on a plain line's value does.
     */
    static LinearLayout bars(Context context, List<Fact> facts) {
        return lines(context, facts, true, false);
    }

    /**
     * The lines as views, each its name small over its value: in rounded bars, or plain rows
     * with a little room between them. With {@code copyButtons} each line ends in a Copy button
     * of its own, for Show the value before copying.
     */
    static LinearLayout lines(Context context, List<Fact> facts, boolean rounded, boolean copyButtons) {
        LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        int side = inset(context);
        list.setPadding(side, SettingsUi.dp(context, 4), side, SettingsUi.dp(context, 4));
        for (Fact fact : facts) list.addView(line(context, fact, rounded, copyButtons));
        return list;
    }

    private static View line(Context context, Fact fact, boolean rounded, boolean copyButton) {
        ScreenColors colors = ScreenColors.current();
        LinearLayout line = new LinearLayout(context);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout words = new LinearLayout(context);
        words.setOrientation(LinearLayout.VERTICAL);
        TextView label = SettingsUi.text(context, L10n.t(fact.label), SettingsUi.TEXT_CAPTION,
                colors.summary, Typeface.NORMAL);
        label.setTag(BAR_LABEL);
        TextView value = SettingsUi.text(context, fact.value, SettingsUi.TEXT_BODY, colors.title, Typeface.NORMAL);
        value.setTag(BAR_VALUE);
        words.addView(label);
        words.addView(value);
        line.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (copyButton) {
            TextView copy = new TextView(context);
            copy.setText(L10n.t("Copy"));
            copy.setTag(LINE_COPY);
            SettingsUi.styleTextAction(copy, true);
            copy.setOnClickListener(new CopyValue(fact.value)::onClick);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMarginStart(SettingsUi.dp(context, 8));
            line.addView(copy, params);
        }
        int down = SettingsUi.dp(context, rounded ? 10 : 4);
        if (rounded) {
            int across = SettingsUi.dp(context, 14);
            line.setPaddingRelative(across, down, copyButton ? SettingsUi.dp(context, 4) : across, down);
            line.setBackground(SettingsUi.pressAndFocusOver(context, SettingsUi.RADIUS_SETTINGS_FIELD,
                    barFill(context)));
            // No description of its own: TalkBack reads a clickable row's texts, name then value.
            line.setFocusable(true);
            line.setOnClickListener(new CopyValue(fact.value)::onClick);
            SettingsUi.markAsButton(line);
        } else {
            line.setPadding(0, down, 0, down);
        }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = SettingsUi.dp(context, rounded ? 6 : 2);
        line.setLayoutParams(params);
        return line;
    }

    /** A bar's fill: the card color in a rounded frame with the settings rows' outline. */
    static GradientDrawable barFill(Context context) {
        ScreenColors colors = ScreenColors.current();
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(colors.card);
        fill.setCornerRadius(SettingsUi.dp(context, SettingsUi.RADIUS_SETTINGS_FIELD));
        fill.setStroke(Math.max(1, SettingsUi.dp(context, 1)), colors.outline);
        return fill;
    }

    /**
     * Puts the lines' own colors back. The dialog's styling paints every text it finds in the
     * title color, which took the quieter shade off each line's name and the accent off Copy.
     */
    static void tintBars(View view) {
        ScreenColors colors = ScreenColors.current();
        if (view instanceof TextView && BAR_LABEL.equals(view.getTag())) {
            ((TextView) view).setTextColor(SettingsUi.enabledTextColors(colors.summary));
        } else if (view instanceof TextView && BAR_VALUE.equals(view.getTag())) {
            ((TextView) view).setTextColor(SettingsUi.enabledTextColors(colors.title));
        } else if (view instanceof TextView && LINE_COPY.equals(view.getTag())) {
            ((TextView) view).setTextColor(SettingsUi.enabledTextColors(colors.accent));
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) tintBars(group.getChildAt(i));
        }
    }

    /** The theme's dialog content inset, the one an AlertDialog's title uses; 24dp when unset. */
    static int inset(Context context) {
        TypedValue value = new TypedValue();
        if (context.getTheme().resolveAttribute(android.R.attr.dialogPreferredPadding, value, true)
                && value.type == TypedValue.TYPE_DIMENSION) {
            return TypedValue.complexToDimensionPixelSize(value.data, context.getResources().getDisplayMetrics());
        }
        return SettingsUi.dp(context, 24);
    }

    /** A count above zero in the phone's digits, or null for zero, below zero or no number. */
    @Nullable
    static String count(@Nullable Object value, Locale locale) {
        if (!(value instanceof Number)) return null;
        long count = ((Number) value).longValue();
        return count > 0 ? NumberFormat.getIntegerInstance(locale).format(count) : null;
    }

    private static void addCount(List<Fact> facts, String label, @Nullable Object value, Locale locale) {
        String count = count(value, locale);
        if (count != null) facts.add(new Fact(label, count));
    }

    static String level(@Nullable Integer level, Locale locale) {
        return level == null ? L10n.t(UNKNOWN) : NumberFormat.getIntegerInstance(locale).format(level);
    }

    static String date(@Nullable Long seconds, Locale locale, TimeZone zone) {
        if (seconds == null) return L10n.t(UNKNOWN);
        DateFormat format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale);
        format.setTimeZone(zone);
        return format.format(new Date(seconds * 1000L));
    }

    /** A region code with its country's name in the phone's language: "Germany (DE)", or "Germany (DEU)" with three letters picked (#592). */
    static String country(@Nullable String code, Locale locale) {
        if (code == null) return L10n.t(UNKNOWN);
        String upper = code.toUpperCase(Locale.ROOT);
        String name = new Locale("", upper).getDisplayCountry(locale);
        // A code with no country behind it (ZZ, or a user-assigned one) gets the same generic
        // "Unknown Region" the platform gives ZZ, in the phone's language. That says nothing
        // about the account, so the code is shown as it came.
        String generic = new Locale("", "ZZ").getDisplayCountry(locale);
        return name.isEmpty() || name.equalsIgnoreCase(upper) || name.equals(generic)
                ? upper : name + " (" + AuthorRegion.letters(upper) + ")";
    }

    /** A language tag with its name in the phone's language: "German (de)". */
    static String language(@Nullable String tag, Locale locale) {
        if (tag == null) return L10n.t(UNKNOWN);
        String name = Locale.forLanguageTag(tag.replace('_', '-')).getDisplayName(locale);
        return name.isEmpty() || name.equalsIgnoreCase(tag) ? tag : name + " (" + tag + ")";
    }

    @Nullable
    private static String text(@Nullable Object value) {
        if (value == null) return null;
        String text = value.toString().trim();
        return text.isEmpty() ? null : text;
    }

    /** The first time any source holds under any of the names, the names tried in order. */
    @Nullable
    private static Long seconds(List<Object> sources, String... names) {
        for (String name : names) {
            for (Object source : sources) {
                Long seconds = seconds(Reflect.readField(source, name));
                if (seconds != null) return seconds;
            }
        }
        return null;
    }

    @Nullable
    private static String text(List<Object> sources, String name) {
        for (Object source : sources) {
            String text = text(Reflect.readField(source, name));
            if (text != null) return text;
        }
        return null;
    }

    /**
     * Other models of {@code user}'s account on the screen behind the share sheet: the authors of
     * the videos in its lists, matched by uid. On 47.4.3 the profile response leaves out
     * create_time, region and language, so the profile's own model (the one the share sheet
     * holds) has none of them, while the author model on each video in the profile's grid has
     * the language, and a feed video's author also has the region (Login2 heap, 2026-10-20).
     */
    static List<Object> copiesOnScreen(@Nullable View root, Object user) {
        List<Object> copies = new ArrayList<>();
        String uid = Reflect.string(user, "getUid", "uid");
        if (root == null || uid == null) return copies;
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        seen.add(user);
        ArrayDeque<View> views = new ArrayDeque<>();
        views.add(root);
        while (!views.isEmpty() && copies.size() < MOST_COPIES) {
            View view = views.poll();
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) views.add(group.getChildAt(i));
                // RecyclerView's adapter, read by name so nothing here needs RecyclerView itself.
                Object adapter = Reflect.readField(view, "mAdapter");
                if (adapter != null) addAuthors(adapter, uid, seen, copies);
            }
        }
        return copies;
    }

    private static boolean isVideo(Class<?> type) {
        for (; type != null && type != Object.class; type = type.getSuperclass()) {
            if (AWEME.equals(type.getName())) return true;
        }
        return false;
    }

    /** The authors matching {@code uid} in every list of videos the adapter holds. */
    private static void addAuthors(Object adapter, String uid, Set<Object> seen, List<Object> copies) {
        for (Class<?> type = adapter.getClass(); type != null && type != Object.class;
             type = type.getSuperclass()) {
            Field[] fields;
            try {
                fields = type.getDeclaredFields();
            } catch (Throwable error) {
                continue;
            }
            for (Field field : fields) {
                if (!List.class.isAssignableFrom(field.getType())) continue;
                List<Object> items = snapshot(adapter, field, seen);
                if (items == null) continue;
                for (Object item : items) {
                    if (item == null || !isVideo(item.getClass())) continue;
                    Object author = Reflect.property(item, "getAuthor", "author");
                    if (author != null && seen.add(author)
                            && uid.equals(Reflect.string(author, "getUid", "uid"))) {
                        copies.add(author);
                        if (copies.size() >= MOST_COPIES) return;
                    }
                }
            }
        }
    }

    /**
     * A copy of the list a field holds, or null when it holds none, can't be read or was already
     * read through another adapter or field.
     */
    @Nullable
    private static List<Object> snapshot(Object owner, Field field, Set<Object> seen) {
        try {
            field.setAccessible(true);
            Object list = field.get(owner);
            return list instanceof List && seen.add(list) ? new ArrayList<>((List<?>) list) : null;
        } catch (Throwable error) {
            Logger.printDebug(() -> "Account facts could not read " + field + ": " + error);
            return null;
        }
    }
}
