/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 *
 * Built on icysymmetra/tiktok-patches-for-morphe (GPL-3.0).
 */
package app.morphe.extension.tiktok.inbox;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.SignedInUser;
import app.morphe.extension.tiktok.settings.L10n;
import app.morphe.extension.tiktok.settings.Settings;

/**
 * Keeps a message in the chat when the other person unsends it, marks it as unsent, and removes
 * the kept ones when asked.
 *
 * <p>TikTok's recall updater is handed the id of the message, the uid of whoever recalled it and
 * the message body. When that is somebody else and the switch is on, the patch has the updater
 * return as if it had applied the recall, so the message is left as it was, and this class
 * writes down what the updater was handed. A recall by the signed-in account is applied as
 * usual, so unsending your own message still works.
 *
 * <p>When the recall carries no id, or neither TikTok nor its chat service says who is signed in,
 * there is no telling whose recall it is, so it is applied. Keeping a message you meant to unsend
 * would be worse than missing one.
 *
 * <p>An unsend can also reach a stored message without a recall, most often after the phone has
 * been offline: as the message's newer extensions, which say it was unsent, or as a refresh that
 * saves the server's unsent copy over the stored one. Each of those is caught at its own step, by
 * the same rule of whose unsend it was. A message sent and unsent while TikTok wasn't syncing
 * arrives already unsent, and is caught as TikTok builds it from the server's copy, when that copy
 * still holds what was sent.
 *
 * <p>Clearing hands each written-down recall to the updater again, with the guard stood down, so
 * TikTok does what it would have done at the time: the message becomes the usual notice that it
 * was unsent.
 */
public final class KeepUnsent {
    /** Where a test or the settings page hears how a clear went. */
    public interface Report {
        void done(String message);
    }

    private static final String MESSAGE_BODY_TYPE = "com.bytedance.im.core.proto.MessageBody";

    /** The extension keys TikTok's message reads to say it was unsent, and who unsent it. */
    private static final String IS_RECALLED = "s:is_recalled";
    private static final String RECALLED = "s:recalled";
    private static final String RECALL_UID = "s:recall_uid";

    /** True on the thread that is replaying a recall, so the guard lets it through. */
    private static final ThreadLocal<Boolean> REPLAYING = new ThreadLocal<>();

    /** What {@link #arriving} saw of the message TikTok's converter is building on this thread: whether its stored copy was unsent, and the server's copy. */
    private static final ThreadLocal<Object[]> ARRIVING = new ThreadLocal<>();
    /** Ids of messages whose arrival already unsent was logged, so a chat that syncs again doesn't repeat the line. */
    private static final Set<Long> ARRIVALS_LOGGED = new HashSet<>();

    /** The newest recall updater TikTok made. It is a small object, so holding it until the app closes is fine. */
    private static volatile Object updater;
    /** The IM SDK's core object, which the updater works through. TikTok makes it as it starts. */
    private static volatile Object im;
    private static volatile Method getMsgId;
    /** The chat service's uid getter, for when TikTok's account service doesn't answer yet. */
    private static volatile Method coreUid;
    private static volatile boolean selfUnknownLogged;

    private KeepUnsent() {}

    /** Called when TikTok makes its recall updater, so a later clear has one to hand recalls to. */
    public static void updaterCreated(Object created) {
        if (created != null) updater = created;
    }

    /** Called when TikTok makes its IM SDK core object, so a clear can make a recall updater after a restart. */
    public static void imCreated(Object created) {
        if (created != null) im = created;
    }

    /**
     * True when this recall should be skipped, leaving the message in the chat.
     *
     * @param recallUid the uid of the account that recalled the message, or null or empty when
     *                  the recall doesn't say
     */
    public static boolean shouldKeep(Object recallUpdater, String serverId, String recallUid, Object body, int type) {
        try {
            return decide(recallUpdater, serverId, recallUid, body, type);
        } catch (Throwable error) {
            // Anything unexpected leaves TikTok to apply the recall as it always did.
            return false;
        }
    }

    private static boolean decide(Object recallUpdater, String serverId, String recallUid, Object body, int type) {
        if (Boolean.TRUE.equals(REPLAYING.get())) return false;
        if (!Settings.KEEP_UNSENT_MESSAGES.get()) return false;
        if (serverId == null || serverId.isEmpty() || recallUid == null || recallUid.isEmpty()) return false;
        String self = self();
        if (self == null || self.equals(recallUid)) return false;
        updaterCreated(recallUpdater);
        try {
            KeptUnsentStore.add(new KeptUnsentStore.Entry(serverId, recallUid, type, encode(body), System.currentTimeMillis(), describe(recallUpdater)));
        } catch (Throwable error) {
            // Not writing it down only costs the mark and the clear. The message is still kept.
        }
        return true;
    }

    /**
     * The extensions TikTok's ext updater is about to give a stored message, without the keys that
     * make it read as unsent, when someone else unsent it and the switch is on. Anything else gets
     * the extensions back as they came.
     *
     * <p>An unsend doesn't always arrive as a recall. After the phone has been offline TikTok can
     * send the message's newer extensions instead, and a message reads as unsent from its
     * extensions alone, so the recall updater never hears of it (#568).
     */
    public static Map<?, ?> keepExtUpdate(Map<?, ?> ext, Object message, Object body) {
        try {
            if (ext == null || !marksUnsent(ext) || !mayKeep(message)) return ext;
            String recaller = unsentByAnotherPerson(ext, message);
            if (recaller == null) return ext;
            writeDown(message, recaller, body);
            Map<Object, Object> kept = new LinkedHashMap<>(ext);
            kept.remove(IS_RECALLED);
            kept.remove(RECALLED);
            kept.remove(RECALL_UID);
            return kept;
        } catch (Throwable error) {
            return ext;
        }
    }

    /**
     * What TikTok's refresh hands on to be saved: the stored message in place of the server's
     * copy, when that copy is one someone else unsent and the stored one isn't yet, while the
     * switch is on. Anything else gets the result back as it came.
     *
     * <p>A refresh has TikTok fetch the message again and save the server's copy over the stored
     * one, which after an unsend is the unsent copy, so this is the second way an unsend can miss
     * the recall updater (#568). The callback holds the stored message, so saving that one again
     * leaves the chat as it was.
     */
    public static Object keepRefreshed(Object callback, Object result) {
        try {
            if (callback == null || !(result instanceof List) || ((List<?>) result).isEmpty()) return result;
            Object fetched = ((List<?>) result).get(0);
            if (fetched == null || !Boolean.TRUE.equals(call(fetched, "isRecalled"))) return result;
            Object stored = fieldHolding(callback, fetched.getClass());
            if (stored == null || !mayKeep(stored)) return result;
            Object ext = call(fetched, "getExt");
            String recaller = unsentByAnotherPerson(ext instanceof Map ? (Map<?, ?>) ext : Collections.emptyMap(), stored);
            if (recaller == null) return result;
            writeDown(stored, recaller, fieldNamed(callback, MESSAGE_BODY_TYPE));
            List<Object> kept = new ArrayList<>((List<?>) result);
            kept.set(0, stored);
            return kept;
        } catch (Throwable error) {
            return result;
        }
    }

    /**
     * Called as TikTok's converter starts on a message from the server: whether the stored copy, if
     * there is one, was unsent already, and the server's copy, for {@link #keepArrived} to read once
     * the message is built. The converter writes the server's copy into the stored message itself,
     * so by then the stored copy can no longer be told apart.
     */
    public static void arriving(Object stored, Object body) {
        try {
            if (Boolean.TRUE.equals(REPLAYING.get()) || !Settings.KEEP_UNSENT_MESSAGES.get()) {
                ARRIVING.remove();
                return;
            }
            boolean storedUnsent = stored != null && Boolean.TRUE.equals(call(stored, "isRecalled"));
            ARRIVING.set(new Object[] {storedUnsent, body});
        } catch (Throwable error) {
            ARRIVING.remove();
        }
    }

    /**
     * Called on the message TikTok just built from the server's copy, before it is saved: when that
     * copy says someone else unsent it, the stored copy wasn't unsent already and the switch is on,
     * the keys that make it read as unsent come off, so the message shows like any other.
     *
     * <p>This is the unsend none of the other steps see: the message was sent and unsent while
     * TikTok wasn't syncing, so the phone's first copy of it is an unsent one (#568). It only
     * shows when the server's copy still holds what was sent. One with no text left stays unsent,
     * since an empty bubble would be worse than the notice. Either way it is logged once, by the
     * names of the content's fields and never their values.
     */
    public static void keepArrived(Object message) {
        Object[] arrival = ARRIVING.get();
        ARRIVING.remove();
        if (arrival == null || message == null || Boolean.TRUE.equals(arrival[0])) return;
        try {
            Object ext = call(message, "getExt");
            if (!(ext instanceof Map) || !marksUnsent((Map<?, ?>) ext)) return;
            String recaller = unsentByAnotherPerson((Map<?, ?>) ext, message);
            if (recaller == null) return;
            Object content = call(message, "getContent");
            String text = content instanceof String ? (String) content : null;
            boolean held = holdsWhatWasSent(text);
            logArrival(message, text, held);
            if (!held) return;
            Map<Object, Object> kept = new LinkedHashMap<>((Map<?, ?>) ext);
            kept.remove(IS_RECALLED);
            kept.remove(RECALLED);
            kept.remove(RECALL_UID);
            message.getClass().getMethod("setExt", Map.class).invoke(message, kept);
            writeDown(message, recaller, arrival[1]);
        } catch (Throwable error) {
            // Anything unexpected leaves the message as TikTok built it.
        }
    }

    /** True when a message's content still holds something to show: a JSON object with fields, and its text when it has a text field. */
    static boolean holdsWhatWasSent(String content) {
        if (content == null) return false;
        try {
            JSONObject json = new JSONObject(content.trim());
            if (json.length() == 0) return false;
            return !json.has("text") || !json.optString("text", "").trim().isEmpty();
        } catch (Throwable notJson) {
            return false;
        }
    }

    private static void logArrival(Object message, String content, boolean held) {
        try {
            long id = ((Number) call(message, "getMsgId")).longValue();
            synchronized (ARRIVALS_LOGGED) {
                if (ARRIVALS_LOGGED.size() > 500) ARRIVALS_LOGGED.clear();
                if (!ARRIVALS_LOGGED.add(id)) return;
            }
            String fields = fieldNamesOf(content);
            Logger.printInfo(() -> "Keep unsent: a message arrived already unsent, "
                    + (held ? "with what was sent, so it stays in the chat" : "with nothing left to show, so it stays unsent")
                    + " (content fields: " + fields + ")");
        } catch (Throwable ignored) {
            // A missing log line changes nothing in the chat.
        }
    }

    /** The names of the content's fields, sorted, or what the content is when it isn't a JSON object. */
    static String fieldNamesOf(String content) {
        if (content == null) return "none";
        try {
            JSONObject json = new JSONObject(content.trim());
            List<String> names = new ArrayList<>();
            for (java.util.Iterator<String> it = json.keys(); it.hasNext(); ) names.add(it.next());
            Collections.sort(names);
            // String.join is API 26.
            StringBuilder joined = new StringBuilder();
            for (String name : names) joined.append(joined.length() == 0 ? "" : ", ").append(name);
            return names.isEmpty() ? "empty" : joined.toString();
        } catch (Throwable notJson) {
            return content.trim().isEmpty() ? "empty" : "not JSON";
        }
    }

    /** True when a kept unsend may be written for this stored message: the switch is on, it isn't a clear's replay, and the message isn't unsent already. */
    private static boolean mayKeep(Object message) throws Exception {
        if (message == null || Boolean.TRUE.equals(REPLAYING.get()) || !Settings.KEEP_UNSENT_MESSAGES.get()) return false;
        Object stored = call(message, "getExt");
        return !(stored instanceof Map && marksUnsent((Map<?, ?>) stored));
    }

    private static boolean marksUnsent(Map<?, ?> ext) {
        return "1".equals(ext.get(IS_RECALLED)) || "true".equals(ext.get(RECALLED));
    }

    /**
     * Who unsent the message, when it was somebody other than the signed-in account: the uid the
     * extensions name, else the message's sender, since only the sender can unsend a message.
     * Null when it was the signed-in account, or nobody is signed in to tell.
     */
    private static String unsentByAnotherPerson(Map<?, ?> ext, Object message) throws Exception {
        String self = self();
        if (self == null) return null;
        Object named = ext.get(RECALL_UID);
        String recaller = named instanceof String && !((String) named).isEmpty()
                ? (String) named
                : String.valueOf(call(message, "getSender"));
        return recaller.isEmpty() || "0".equals(recaller) || self.equals(recaller) ? null : recaller;
    }

    /**
     * The signed-in account's uid: TikTok's account service when it answers, else the chat
     * service's own uid. A TikTok that was closed is often started again in the background for a
     * DM, and there the chat service syncs (unsends included) before the account service says
     * anyone is signed in (#596). The chat service can't sync without knowing whose chats they
     * are, so its uid is there whenever an unsend is. Null when neither knows, logged once.
     */
    static String self() {
        String id = SignedInUser.id();
        if (id != null) return id;
        Exception failure = null;
        try {
            Object core = im;
            if (core != null) {
                Method uid = coreUid;
                if (uid == null || !uid.getDeclaringClass().isInstance(core)) {
                    uid = core.getClass().getMethod("getUid");
                    coreUid = uid;
                }
                long value = ((Number) uid.invoke(core)).longValue();
                if (value > 0) return String.valueOf(value);
            }
        } catch (ReflectiveOperationException | RuntimeException ex) {
            failure = ex;
        }
        if (!selfUnknownLogged) {
            selfUnknownLogged = true;
            Logger.printInfo(() -> "Keep unsent: let an unsend through, since neither TikTok nor its chat service "
                    + "said who is signed in yet", failure);
        }
        return null;
    }

    /** Forgets the chat service and updater TikTok made, for a test that stands in for them. */
    static void resetForTests() {
        im = null;
        updater = null;
        coreUid = null;
        selfUnknownLogged = false;
    }

    private static void writeDown(Object message, String recaller, Object body) {
        try {
            Object id = call(message, "getMsgId");
            Object type = call(message, "getMsgType");
            Object made = updater;
            KeptUnsentStore.add(new KeptUnsentStore.Entry(String.valueOf(id), recaller,
                    type instanceof Number ? ((Number) type).intValue() : 0, encode(body),
                    System.currentTimeMillis(), made == null ? "" : describe(made)));
        } catch (Throwable error) {
            // Not writing it down only costs the mark and the clear. The message is still kept.
        }
    }

    private static Object call(Object target, String name) throws Exception {
        return target.getClass().getMethod(name).invoke(target);
    }

    /** The first field of the object that can hold a value of this type, other than a plain Object. */
    private static Object fieldHolding(Object owner, Class<?> type) throws IllegalAccessException {
        for (Field field : owner.getClass().getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) continue;
            if (field.getType() == Object.class || !field.getType().isAssignableFrom(type)) continue;
            field.setAccessible(true);
            return field.get(owner);
        }
        return null;
    }

    /** The first field of the object whose declared type has this name. */
    private static Object fieldNamed(Object owner, String typeName) throws IllegalAccessException {
        for (Field field : owner.getClass().getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(field.getModifiers()) || !field.getType().getName().equals(typeName)) continue;
            field.setAccessible(true);
            return field.get(owner);
        }
        return null;
    }

    /**
     * The message's content, with "unsent" after the text when it is one that was kept.
     *
     * <p>Called from the message's own content getter, which the chat draws from, so it has to be
     * quick for every message that was not kept.
     */
    public static String markContent(Object message, String content) {
        if (content == null || !Settings.MARK_KEPT_UNSENT_MESSAGES.get()) return content;
        Set<Long> kept = KeptUnsentStore.ids();
        if (kept.isEmpty()) return content;
        try {
            Method method = getMsgId;
            if (method == null || method.getDeclaringClass() != message.getClass()) {
                method = message.getClass().getMethod("getMsgId");
                getMsgId = method;
            }
            if (!kept.contains(((Number) method.invoke(message)).longValue())) return content;
            JSONObject json = new JSONObject(content);
            // Only text has a text to add to. A video or a sticker is left alone.
            if (!json.has("text")) return content;
            String text = json.optString("text", "");
            String tag = "  " + L10n.t("(unsent)");
            if (text.endsWith(tag)) return content;
            return json.put("text", text + tag).toString();
        } catch (Throwable ignored) {
            return content;
        }
    }

    /** The line under the switch: how many messages are being kept. */
    public static String statusLine() {
        return String.format(L10n.t("Kept so far: %1$d"), KeptUnsentStore.count());
    }

    /** True when a clear has something to remove. */
    public static boolean hasKept() {
        return KeptUnsentStore.count() > 0;
    }

    /**
     * Removes every kept message, by handing each recall back to TikTok's updater, and reports
     * how it went. The work is done off the main thread, and the report comes back on it.
     */
    public static void clearKept(Report report) {
        List<KeptUnsentStore.Entry> pending = KeptUnsentStore.all();
        if (pending.isEmpty()) {
            report.done(L10n.t("Nothing has been kept"));
            return;
        }
        if (updater == null && im == null) {
            report.done(L10n.t("TikTok isn't ready yet. Open your Inbox, then try again."));
            return;
        }
        Thread worker = new Thread(() -> {
            int removed = 0;
            int failed = 0;
            REPLAYING.set(Boolean.TRUE);
            try {
                for (KeptUnsentStore.Entry entry : pending) {
                    try {
                        Object target = updaterFor(entry);
                        Method apply = target == null ? null : applyMethod(target.getClass());
                        if (apply == null) throw new IllegalStateException("no updater");
                        apply.invoke(target, entry.serverId, entry.recallUid, decode(entry.body), entry.type);
                        KeptUnsentStore.remove(entry.serverId);
                        removed++;
                    } catch (Throwable error) {
                        failed++;
                    }
                }
            } finally {
                REPLAYING.remove();
            }
            final String message = failed == 0
                    ? String.format(L10n.t("Removed: %1$d"), removed)
                    : String.format(L10n.t("Removed: %1$d. The other %2$d are still there. Open your Inbox, then try again."), removed, failed);
            Utils.runOnMainThread(() -> report.done(message));
        }, "hushfeed-clear-unsent");
        worker.start();
    }

    /**
     * What the updater was made from, as JSON: its class and its plain values. The IM core object
     * it also holds is not saved, since it is made again every time TikTok starts.
     */
    private static String describe(Object made) {
        try {
            List<Field> fields = new ArrayList<>();
            for (Field field : made.getClass().getDeclaredFields()) {
                if (!java.lang.reflect.Modifier.isStatic(field.getModifiers())) fields.add(field);
            }
            // Comparator.comparing is API 24.
            Collections.sort(fields, (a, b) -> a.getName().compareTo(b.getName()));
            JSONArray ints = new JSONArray();
            JSONObject json = new JSONObject().put("class", made.getClass().getName()).put("ints", ints);
            for (Field field : fields) {
                field.setAccessible(true);
                Object value = field.get(made);
                if (field.getType() == int.class) ints.put(((Number) value).intValue());
                else if (field.getType() == long.class) json.put("long", ((Number) value).longValue());
                else if (field.getType() == String.class) json.put("string", value == null ? "" : value);
                else if (value instanceof Enum) json.put("enum", ((Enum<?>) value).name());
            }
            return json.toString();
        } catch (Throwable ignored) {
            return "";
        }
    }

    /** An updater to hand the entry's recall to: a new one made like the original, else the newest TikTok made. */
    private static Object updaterFor(KeptUnsentStore.Entry entry) {
        Object core = im;
        if (core != null && !entry.updater.isEmpty()) {
            try {
                Object made = make(new JSONObject(entry.updater), core);
                if (made != null) return made;
            } catch (Throwable ignored) {
                // Falls through to the newest updater.
            }
        }
        return updater;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object make(JSONObject json, Object core) throws Exception {
        Class<?> type = Class.forName(json.getString("class"), false, core.getClass().getClassLoader());
        JSONArray ints = json.optJSONArray("ints");
        for (Constructor<?> constructor : type.getDeclaredConstructors()) {
            Class<?>[] parameters = constructor.getParameterTypes();
            Object[] arguments = new Object[parameters.length];
            int nextInt = 0;
            boolean usable = true;
            for (int i = 0; i < parameters.length && usable; i++) {
                Class<?> parameter = parameters[i];
                if (parameter == int.class) {
                    arguments[i] = ints == null ? 0 : ints.optInt(nextInt++, 0);
                } else if (parameter == long.class) {
                    arguments[i] = json.optLong("long", 0L);
                } else if (parameter == String.class) {
                    arguments[i] = json.optString("string", "");
                } else if (parameter.isEnum()) {
                    Object[] constants = parameter.getEnumConstants();
                    String name = json.optString("enum", "");
                    arguments[i] = name.isEmpty() ? constants[0] : Enum.valueOf((Class<Enum>) parameter, name);
                } else if (parameter.isInstance(core)) {
                    arguments[i] = core;
                } else {
                    usable = false;
                }
            }
            if (!usable) continue;
            constructor.setAccessible(true);
            return constructor.newInstance(arguments);
        }
        return null;
    }

    /** The updater's method that applies a recall, found by what it takes, since its name is obfuscated. */
    private static Method applyMethod(Class<?> type) {
        try {
            Class<?> body = Class.forName(MESSAGE_BODY_TYPE, false, type.getClassLoader());
            for (Method method : type.getDeclaredMethods()) {
                Class<?>[] parameters = method.getParameterTypes();
                if (parameters.length == 4 && parameters[0] == String.class && parameters[1] == String.class
                        && parameters[2] == body && parameters[3] == int.class) {
                    method.setAccessible(true);
                    return method;
                }
            }
        } catch (Throwable ignored) {
            // Falls through to no method, which the caller reports.
        }
        return null;
    }

    private static String encode(Object body) {
        if (body == null) return "";
        try {
            Object adapter = body.getClass().getField("ADAPTER").get(null);
            Method encode = adapterMethod(adapter, "encode", Object.class);
            encode.setAccessible(true);
            byte[] bytes = (byte[]) encode.invoke(adapter, body);
            return bytes == null ? "" : Base64.encodeToString(bytes, Base64.NO_WRAP);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static Object decode(String body) throws Exception {
        if (body == null || body.isEmpty()) return null;
        Class<?> type = Class.forName(MESSAGE_BODY_TYPE, false, im != null ? im.getClass().getClassLoader()
                : updater != null ? updater.getClass().getClassLoader() : KeepUnsent.class.getClassLoader());
        Object adapter = type.getField("ADAPTER").get(null);
        Method decode = adapterMethod(adapter, "decode", byte[].class);
        decode.setAccessible(true);
        return decode.invoke(adapter, (Object) Base64.decode(body, Base64.NO_WRAP));
    }

    private static Method adapterMethod(Object adapter, String name, Class<?> parameter) throws NoSuchMethodException {
        for (Class<?> type = adapter.getClass(); type != null; type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                Class<?>[] parameters = method.getParameterTypes();
                if (method.getName().equals(name) && parameters.length == 1 && parameters[0] == parameter) return method;
            }
        }
        throw new NoSuchMethodException(name);
    }
}
