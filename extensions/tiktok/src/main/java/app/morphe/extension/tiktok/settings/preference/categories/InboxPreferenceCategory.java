/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.extension.tiktok.settings.preference.categories;

import android.content.Context;
import android.preference.Preference;
import android.preference.PreferenceScreen;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.inbox.AutoStreak;
import app.morphe.extension.tiktok.inbox.InboxKinds;
import app.morphe.extension.tiktok.inbox.KeepUnsent;
import app.morphe.extension.tiktok.inbox.NoticeKinds;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.settings.SettingsStatus;
import app.morphe.extension.tiktok.settings.preference.ChoicePreference;
import app.morphe.extension.tiktok.settings.preference.ClearActivityLogPreference;
import app.morphe.extension.tiktok.settings.preference.ClearKeptMessagesPreference;
import app.morphe.extension.tiktok.settings.preference.ClockTimePreference;
import app.morphe.extension.tiktok.settings.preference.InputTextPreference;
import app.morphe.extension.tiktok.settings.preference.NoticeKindChecklistPreference;
import app.morphe.extension.tiktok.settings.preference.RebuildMessageSearchPreference;
import app.morphe.extension.tiktok.settings.preference.SectionHeadingPreference;
import app.morphe.extension.tiktok.settings.preference.SendStreakNowPreference;
import app.morphe.extension.tiktok.settings.preference.ShowActivityLogPreference;
import app.morphe.extension.tiktok.settings.preference.TogglePreference;

@SuppressWarnings("deprecation")
public final class InboxPreferenceCategory extends ConditionalPreferenceCategory {
    public InboxPreferenceCategory(Context context, PreferenceScreen screen) {
        super(context, screen);
        setTitle("Inbox");
    }

    /** Whether this page has anything on it. The row into it asks the same question. */
    public static boolean isAvailable() {
        return SettingsStatus.inboxFilterEnabled
                || SettingsStatus.hideSuggestedAccountsEnabled
                || SettingsStatus.hideInboxStoriesEnabled
                || SettingsStatus.inboxOnThisDayEnabled
                || SettingsStatus.inboxSuggestedLivesEnabled
                || SettingsStatus.inboxSuggestedStoriesEnabled
                || SettingsStatus.inboxWidgetGuideEnabled
                || SettingsStatus.inboxThoughtsEnabled
                || SettingsStatus.storyTrayLayoutEnabled
                || SettingsStatus.storyRingColorEnabled
                || SettingsStatus.chatDeclutterEnabled
                || SettingsStatus.expandActivityListEnabled
                || SettingsStatus.bundleActivityLikesEnabled
                || SettingsStatus.splitActivityListEnabled
                || SettingsStatus.notificationControlsEnabled
                || SettingsStatus.keepUnsentEnabled
                || SettingsStatus.suggestedVideoPushBlockEnabled
                || SettingsStatus.autoStreakEnabled
                || SettingsStatus.hideReadReceiptsEnabled
                || SettingsStatus.dmTranslationPreviewEnabled
                || SettingsStatus.receivedDmTranslationPreviewEnabled
                || SettingsStatus.badgeKindsEnabled
                || SettingsStatus.activityLogEnabled;
    }

    @Override
    public boolean getSettingsStatus() {
        return isAvailable();
    }

    @Override
    public void addPreferences(Context context) {
        if (SettingsStatus.hideReadReceiptsEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Hide read receipts",
                    "Stops TikTok telling people you've read their messages. Your own unread badges still clear "
                            + "as usual.",
                    Settings.HIDE_READ_RECEIPTS
            ));
        }
        if (SettingsStatus.receivedDmTranslationPreviewEnabled) {
            addPreference(new TogglePreference(context, "Received message translation",
                    "Preview a translation from a received text message's menu. The original message stays unchanged.",
                    Settings.RECEIVED_DM_TRANSLATION_PREVIEW));
        }
        if (SettingsStatus.dmTranslationPreviewEnabled) {
            addPreference(new TogglePreference(context, "DM translation preview",
                    "Preview a translation of your draft before sending it.",
                    Settings.DM_TRANSLATION_PREVIEW));
        }
        if (SettingsStatus.badgeKindsEnabled) {
            addPreference(new NoticeKindChecklistPreference(context, "badge_kind_checklist",
                    "Leave out of the Inbox badge",
                    "Pick which notifications the Inbox badge and the bubble over it don't count. They still "
                            + "show in your Inbox. This applies the next time a count comes in.",
                    Settings.BADGE_HIDDEN_KINDS, NoticeKinds.BADGE_KINDS));
        }
        if (SettingsStatus.inboxFilterEnabled) {
            addPreference(new TogglePreference(context, "Search loaded activity",
                    "Search Activity notifications already loaded on this screen. Loading more pauses while you search.",
                    Settings.INBOX_LOADED_SEARCH));
            if (SettingsStatus.inboxFilterTabsEnabled) {
                addPreference(new TogglePreference(context, "Show inbox filters",
                        "Adds the Main, Requests, Unread and Starred tabs above your chats, the ones TikTok "
                                + "gives creator accounts.",
                        Settings.SHOW_INBOX_FILTERS));
            }
            if (SettingsStatus.pinMoreChatsEnabled) {
                addPreference(new TogglePreference(context, "Pin more chats",
                        "Lifts the app's limit on pinned chats in the Inbox, usually 5, so you can pin more.",
                        Settings.PIN_MORE_CHATS));
            }
            if (SettingsStatus.messageSearchRebuildEnabled) {
                addPreference(new RebuildMessageSearchPreference(context));
            }
            addPreference(new SectionHeadingPreference(context, "Rows"));
            addPreference(new NoticeKindChecklistPreference(context, "inbox_kind_checklist",
                    "Keep out of the Inbox",
                    "Pick which notifications never show in your Inbox. Their rows leave the Inbox, the "
                            + "Activity page leaves them out of every list but their own tab, and the Inbox "
                            + "badge stops counting them.",
                    Settings.INBOX_HIDDEN_KINDS, InboxKinds.OFFERED));
            addPreference(new TogglePreference(
                    context,
                    "Hide new followers",
                    "The New followers row leaves the top of the Inbox. The accounts still follow you.",
                    Settings.HIDE_INBOX_NEW_FOLLOWERS
            ));
            addPreference(new TogglePreference(
                    context,
                    "Hide activity",
                    "The Activity row of likes and comments on your posts leaves the Inbox. Notifications about them still arrive.",
                    Settings.HIDE_INBOX_ACTIVITY
            ));
            addPreference(new TogglePreference(
                    context,
                    "Hide archive",
                    "The Archive row leaves the Inbox. Archived chats are kept.",
                    Settings.HIDE_INBOX_ARCHIVE
            ));
            addPreference(new TogglePreference(
                    context,
                    "Hide Find your contacts",
                    "The Contacts row with its Find button leaves the Inbox. Your phone's contacts permission isn't changed.",
                    Settings.HIDE_INBOX_CONTACTS
            ));
            addPreference(new TogglePreference(
                    context,
                    "Hide the Tako chat",
                    "The Tako assistant's conversation leaves the Inbox list. The Tako bubble on the feed has its own switch under Feed tabs.",
                    Settings.HIDE_INBOX_TAKO
            ));
            addPreference(new TogglePreference(
                    context,
                    "Hide TikTok Shop",
                    "Shop order updates and coupon messages no longer take up rows in the Inbox. Your orders are unchanged.",
                    Settings.HIDE_INBOX_SHOP
            ));
            addPreference(new TogglePreference(
                    context,
                    "Hide Bulletin board",
                    "The Bulletin board rows TikTok adds to the Inbox leave the list. Chats and the other rows stay where they are.",
                    Settings.HIDE_INBOX_BULLETIN_BOARDS
            ));
            addPreference(new TogglePreference(
                    context,
                    "Hide message requests",
                    "The Message requests row leaves the Inbox. Requests keep arriving and wait there until you turn this off.",
                    Settings.HIDE_INBOX_MESSAGE_REQUESTS
            ));
            addPreference(new TogglePreference(
                    context,
                    "Hide conversations",
                    "Hide every direct message conversation. Leaves the Inbox empty apart from "
                            + "whatever else is still turned on.",
                    Settings.HIDE_INBOX_CONVERSATIONS
            ));
            addPreference(new TogglePreference(
                    context,
                    "Hide the add people icon",
                    "The add people icon leaves the Inbox header. Only the shortcut goes, so friend suggestions elsewhere are unchanged.",
                    Settings.HIDE_INBOX_ADD_PEOPLE
            ));
            addPreference(new TogglePreference(
                    context,
                    "Hide the Inbox search button",
                    "Hide the magnifying glass at the top of Inbox. Search on the feed and in comments is unchanged.",
                    Settings.HIDE_INBOX_SEARCH
            ));
            addPreference(new TogglePreference(
                    context,
                    "Hide activity status",
                    "The activity status control leaves the Inbox header. Whether others see you as active is unchanged.",
                    Settings.HIDE_INBOX_ACTIVITY_STATUS
            ));
            if (SettingsStatus.groupChatBannerEnabled) {
                addPreference(new TogglePreference(
                        context,
                        "Hide the group chat prompt",
                        "The banner at the top of the Inbox that invites you to start a group chat stops showing. Groups you're already in are unchanged.",
                        Settings.HIDE_INBOX_GROUP_CHAT_BANNER
                ));
            }
            addPreference(new InputTextPreference(
                    context,
                    "Hide rows by title",
                    "Separate the titles of any other Inbox rows you want to hide with commas, "
                            + "spelled exactly. Use this for anything not listed above.",
                    Settings.HIDE_INBOX_CUSTOM_TITLES
            ));
        }
        if (SettingsStatus.inboxFilterEnabled || SettingsStatus.hideInboxStoriesEnabled) {
        addPreference(new TogglePreference(
                context,
                "Hide stories tray",
                "The row of story avatars across the top of the Inbox goes. Stories still play from the feed and from profiles.",
                Settings.HIDE_INBOX_STORIES
        ));
        }
        if (SettingsStatus.inboxOnThisDayEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Hide On this day",
                    "The On this day memory at the front of the stories tray goes, and the stories after it move into its place. Nothing is deleted.",
                    Settings.HIDE_INBOX_ON_THIS_DAY
            ));
        }
        if (SettingsStatus.inboxSuggestedLivesEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Hide LIVEs from accounts you don't follow",
                    "LIVEs from accounts you don't follow leave the stories tray. LIVEs from accounts you follow stay.",
                    Settings.HIDE_INBOX_SUGGESTED_LIVES
            ));
        }
        if (SettingsStatus.inboxSuggestedStoriesEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Hide stories from accounts you don't follow",
                    "Stories from accounts you don't follow leave the stories tray. Stories from accounts you follow stay.",
                    Settings.HIDE_INBOX_SUGGESTED_STORIES
            ));
        }
        if (SettingsStatus.inboxWidgetGuideEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Hide the Widget circle",
                    "The Widget circle at the end of the stories tray goes. TikTok's home screen widget still works.",
                    Settings.HIDE_INBOX_WIDGET_GUIDE
            ));
        }
        if (SettingsStatus.inboxThoughtsEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Hide Thoughts in the Inbox",
                    "The Thoughts circles in the stories tray go, note bubbles and all. Hide Thoughts on profiles covers the bubble above a profile picture.",
                    Settings.HIDE_INBOX_THOUGHTS
            ));
        }
        if (SettingsStatus.storyTrayLayoutEnabled) {
            addPreference(new ChoicePreference(context, "Stories tray shows", Settings.STORY_TRAY_SHOWS,
                    new String[]{"Stories and LIVEs", "Stories only", "LIVEs only"},
                    new String[]{"all", "stories", "lives"})
                    .withNote("The trays at the top of the Inbox and the Following feed. Your own circle always stays."));
            addPreference(new ChoicePreference(context, "Story circle size", Settings.STORY_CIRCLE_SIZE,
                    new String[]{"TikTok's size", "Small", "Large"},
                    new String[]{"tiktok", "small", "large"})
                    .withNote("The circles in the trays at the top of the Inbox and the Following feed. The names under them keep their size."));
        }
        if (SettingsStatus.storyRingColorEnabled) {
            addPreference(new ChoicePreference(context, "Story ring color", Settings.STORY_RING_COLOR,
                    new String[]{"TikTok's color", "TikTok red", "Blue", "Green", "Purple", "Orange", "Teal"},
                    new String[]{"stock", "tiktok", "blue", "green", "purple", "orange", "teal"})
                    .withNote("The ring around a story you haven't watched yet. Rings around stories you've seen stay gray."));
        }
        if (SettingsStatus.inboxFilterEnabled || SettingsStatus.hideSuggestedAccountsEnabled) {
        addPreference(new TogglePreference(
                context,
                "Hide suggested accounts",
                // The Following tab's Trending creators come from Hide suggested accounts alone.
                SettingsStatus.hideSuggestedAccountsEnabled
                        ? "The accounts TikTok suggests you follow no longer take up rows in the Inbox. "
                                + "An empty Following tab no longer shows Trending creators either."
                        : "The accounts TikTok suggests you follow no longer take up rows in the Inbox.",
                Settings.HIDE_INBOX_SUGGESTED_ACCOUNTS
        ));
        }
        if (SettingsStatus.hideSuggestedAccountsEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Keep suggestions on profiles",
                    "The Suggested accounts row under a profile's Follow button still shows, so you can find similar accounts after you follow someone.",
                    Settings.KEEP_PROFILE_SUGGESTED_ACCOUNTS
            ));
        }
        if (SettingsStatus.chatDeclutterEnabled) {
            addPreference(new SectionHeadingPreference(context, "In a chat"));
            addPreference(new TogglePreference(
                    context,
                    "Hide call buttons",
                    "The voice and video call buttons leave the top of a chat. Calls still ring, "
                            + "and the chat details button stays.",
                    Settings.HIDE_CHAT_CALL_BUTTONS
            ));
            addPreference(new TogglePreference(
                    context,
                    "Hide sticker suggestions",
                    "The sticker suggestion banner stops showing in a chat. Your own stickers "
                            + "are still in the sticker picker.",
                    Settings.HIDE_CHAT_STICKER_BANNER
            ));
            addPreference(new TogglePreference(
                    context,
                    "Turn off double tap to react",
                    "A double tap on a message no longer adds a heart to it. A single tap and "
                            + "a long press work as before.",
                    Settings.TURN_OFF_CHAT_DOUBLE_TAP
            ));
            addPreference(new TogglePreference(
                    context,
                    "Turn off swipe to reply",
                    "Swiping a message sideways no longer starts a reply to it. Taps and long "
                            + "presses work as before.",
                    Settings.TURN_OFF_CHAT_SWIPE_REPLY
            ));
            if (SettingsStatus.messageTimesEnabled) {
                addPreference(new TogglePreference(
                        context,
                        "Show message times",
                        "Puts the time each message was sent under it in a chat. TikTok's own "
                                + "timestamps stay where they are.",
                        Settings.SHOW_MESSAGE_TIMES
                ));
            }
            if (SettingsStatus.keepChatPlaceEnabled) {
                addPreference(new TogglePreference(
                        context,
                        "Keep your place in chats",
                        "A chat you've scrolled up in stays where you were when you come back "
                                + "from a video or send a reply. Sending a regular message or "
                                + "tapping the down arrow still takes you to the newest.",
                        Settings.KEEP_CHAT_PLACE
                ));
            }
        }
        if (SettingsStatus.notificationControlsEnabled || SettingsStatus.expandActivityListEnabled
                || SettingsStatus.bundleActivityLikesEnabled
                || SettingsStatus.splitActivityListEnabled
                || SettingsStatus.suggestedVideoPushBlockEnabled) {
            addPreference(new SectionHeadingPreference(context, "Controls"));
        }
        if (SettingsStatus.suggestedVideoPushBlockEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Block suggested video notifications",
                    "Stop the notifications TikTok sends about popular videos it picked for you. "
                            + "Messages, comments, likes, follows and videos from accounts you "
                            + "follow still come through.",
                    Settings.BLOCK_SUGGESTED_VIDEO_NOTIFICATIONS
            ));
        }
        if (SettingsStatus.notificationControlsEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Hide new follower notifications",
                    "Hide the notification saying somebody new followed you before it reaches "
                            + "the drawer. Every other notification is left alone, and the "
                            + "follower still appears in the Inbox.",
                    Settings.HIDE_FOLLOWER_NOTIFICATIONS
            ));
            addPreference(new TogglePreference(
                    context,
                    "Turn off push notifications",
                    "Turns off TikTok's notification service, so nothing it sends reaches your "
                            + "notification shade and it can't wake your phone. You won't hear "
                            + "about new messages until you open TikTok. Notifications hidden "
                            + "while this is on don't come back. Ongoing ones like media "
                            + "controls stay.",
                    Settings.TURN_OFF_PUSH_NOTIFICATIONS
            ));
            addPreference(new TogglePreference(
                    context,
                    "Hide message streaks",
                    "Hide the streak button in a chat and the reminder message that goes "
                            + "with it.",
                    Settings.HIDE_MESSAGE_STREAKS
            ));
            addPreference(new TogglePreference(
                    context,
                    "Hide streak pop-ups",
                    "Stop the streak alerts that slide in over TikTok, the Streak Pet "
                            + "invite in your Inbox, and the streak messages and tips it "
                            + "adds to your chats.",
                    Settings.HIDE_STREAK_POPUPS
            ));
            addPreference(new TogglePreference(
                    context,
                    "Swipe alerts away sideways",
                    "Swipe the alerts that slide in over TikTok, like someone sending you new "
                            + "messages, left or right to close them. Swiping up and tapping work "
                            + "as before.",
                    Settings.SWIPE_IN_APP_ALERTS_AWAY
            ));
        }
        if (SettingsStatus.expandActivityListEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Expand activity list",
                    "Show the whole Activity and New followers lists instead of stopping at a "
                            + "View all button.",
                    Settings.EXPAND_ACTIVITY_LIST
            ));
        }
        if (SettingsStatus.bundleActivityLikesEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Group likes per comment",
                    "Show one row for each comment or video people liked, with everyone who "
                            + "liked it counted, instead of a new row for every few likes. Applies "
                            + "the next time the Likes list loads.",
                    Settings.BUNDLE_ACTIVITY_LIKES
            ));
        }
        if (SettingsStatus.splitActivityListEnabled) {
            addPreference(new TogglePreference(
                    context,
                    "Split the Activity page",
                    "Show your newest comments at the top of the Activity page and likes below, "
                            + "each scrolling on its own. The bar between them swaps the two lists or "
                            + "hides the lower one until you bring it back. Picking another list from "
                            + "Activity still shows just that list. Applies the next time the page opens.",
                    Settings.SPLIT_ACTIVITY_LIST
            ));
        }
        if (SettingsStatus.autoStreakEnabled) {
            addStreakRows(context);
        }
        if (SettingsStatus.keepUnsentEnabled) {
            addKeepUnsentRows(context);
        }
        if (SettingsStatus.activityLogEnabled) {
            addPreference(new SectionHeadingPreference(context, "Activity status"));
            addPreference(new TogglePreference(
                    context,
                    "Keep an activity log",
                    "Keeps the times TikTok shows people in your inbox as active, on this phone only, "
                            + "so you can look back at them. TikTok only shows this for people who share "
                            + "their activity status with you.",
                    Settings.ACTIVITY_LOG
            ));
            addPreference(new ShowActivityLogPreference(context));
            addPreference(new ClearActivityLogPreference(context));
        }
    }

    private void addStreakRows(Context context) {
        addPreference(new SectionHeadingPreference(context, "Streak"));
        TogglePreference keep = new TogglePreference(
                context,
                "Keep a streak going",
                "Sends one message a day to each person below at the time below, so your streaks keep going on days you don't open TikTok.",
                Settings.AUTO_STREAK
        );
        Runnable refresh = () -> keep.showExtraLine(AutoStreak.statusLine(context));
        refresh.run();
        // Each listener runs before the change is saved, so the work waits for the next turn of
        // the main thread, by which time the setting holds the new value.
        keep.setOnPreferenceChangeListener((preference, value) -> {
            boolean on = Boolean.TRUE.equals(value);
            Utils.runOnMainThread(() -> {
                AutoStreak.settingsChanged(context, on);
                refresh.run();
            });
            return true;
        });
        addPreference(keep);

        InputTextPreference who = new InputTextPreference(
                context,
                "Who to message",
                "Usernames or group chat names, separated by commas or new lines. Each chat must already exist. A group is found by the name your Inbox shows for it.",
                Settings.AUTO_STREAK_RECIPIENT
        ).withFreeTextKeyboard().withNote(value -> AutoStreak.recipientNote(context, value));
        who.setOnPreferenceChangeListener((preference, value) -> {
            String before = Settings.AUTO_STREAK_RECIPIENT.get();
            Utils.runOnMainThread(() -> {
                AutoStreak.recipientChanged(context, before);
                refresh.run();
            });
            return true;
        });
        addPreference(who);

        // A moved time makes one already past today wait for tomorrow.
        Preference.OnPreferenceChangeListener timeMoved = (preference, value) -> {
            Utils.runOnMainThread(() -> {
                AutoStreak.settingsChanged(context, true);
                refresh.run();
            });
            return true;
        };
        ClockTimePreference when = new ClockTimePreference(
                context,
                "When to send",
                "The time of day the message goes out.",
                Settings.AUTO_STREAK_MINUTE
        );
        when.setOnPreferenceChangeListener(timeMoved);
        addPreference(when);

        TogglePreference random = new TogglePreference(
                context,
                "Random time each day",
                "Sends at a different time each day, somewhere between When to send and Latest time.",
                Settings.AUTO_STREAK_RANDOM
        );
        random.setOnPreferenceChangeListener(timeMoved);
        addPreference(random);

        ClockTimePreference latest = new ClockTimePreference(
                context,
                "Latest time",
                "The end of the random window. If it's earlier than When to send, the window runs past midnight.",
                Settings.AUTO_STREAK_LATEST_MINUTE
        );
        latest.setOnPreferenceChangeListener(timeMoved);
        addPreference(latest);

        addPreference(new InputTextPreference(
                context,
                "Message",
                "What gets sent each day.",
                Settings.AUTO_STREAK_MESSAGE
        ));
        addPreference(new SendStreakNowPreference(context, refresh));
    }

    private void addKeepUnsentRows(Context context) {
        addPreference(new SectionHeadingPreference(context, "Unsent messages"));
        TogglePreference keep = new TogglePreference(
                context,
                "Keep unsent messages",
                "When someone unsends a message, it stays in your chat instead of disappearing. "
                        + "Messages you unsend yourself are still removed.",
                Settings.KEEP_UNSENT_MESSAGES
        );
        Runnable refresh = () -> keep.showExtraLine(KeepUnsent.statusLine());
        refresh.run();
        addPreference(keep);
        addPreference(new TogglePreference(
                context,
                "Mark kept messages",
                "Adds (unsent) after the text of a message that was kept, so you can tell it apart "
                        + "from the rest.",
                Settings.MARK_KEPT_UNSENT_MESSAGES
        ));
        addPreference(new ClearKeptMessagesPreference(context, refresh));
    }
}
