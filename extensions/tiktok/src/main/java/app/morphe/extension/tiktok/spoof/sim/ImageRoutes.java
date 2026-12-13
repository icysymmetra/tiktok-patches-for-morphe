/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.spoof.sim;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.json.JSONObject;

/**
 * How TikTok's image loader reached each picture server, for #415. With SIM spoof on, pictures
 * from some hosts stayed grey while the same hosts loaded with spoof off, after both the network
 * stack's SIM and the feed's image server addresses were already kept on the real network. What
 * was left to tell apart lives below the Java image fetcher: which address a fetch connected to
 * and where the loader got it, whether TikTok's route config moved the host, and what the loader
 * said when a fetch failed.
 *
 * <p>Seven hooks feed it, all on names TikTok keeps: every entry the loader's DNS cache and its
 * backup list take (the host, the addresses and which resolver gave them), every route the
 * loader's URL dispatch answers, and every start, answer and early stop of an image request. Addresses never reach the report.
 *
 * <p>This is TikTok's media loader, the video player's native loader that also fetches pictures
 * once a server setting turns it on. Without that setting, or before the player has started it,
 * Fresco's fetches go through TikTok's regular network stack and none of these hooks hear them, so
 * the first line counts what the media loader took against every picture fetch the section saw.
 * Each one gets a letter, so the report can say a failing fetch went to address C and that C
 * came from TikTok's own resolver. URLs are cut down to their hosts, as in the rest of the
 * section. Only picture hosts show, since the loader's DNS cache and route dispatch serve videos
 * too, and the lines go in only with Log diagnostics on.
 */
public final class ImageRoutes {
    static final int HOST_LIMIT = 64;
    static final int ANSWER_LIMIT = 48;
    static final int STOP_LIMIT = 12;
    static final int OUTCOME_LIMIT = 4;
    static final int ADDRESSES_PER_LOOKUP = 8;
    static final int TEXT_LIMIT = 120;
    /** A to Z, then A2 to Z2 and A3 to Z3. */
    static final int LABEL_LIMIT = 78;
    static final String OTHER = "(more)";
    static final String NO_ADDRESS = "no address";
    static final String ANOTHER_ADDRESS = "another address";

    /** The loader's DNS sources, by the type its cache entries carry. */
    static String source(int type) {
        switch (type) {
            case 0: return "the phone's DNS";
            case 1:
            case 2: return "TikTok's HTTPDNS";
            case 3: return "Google's DNS over HTTPS";
            case 4: return "TikTok's custom HTTPDNS";
            case 5: return "the feed's address list";
            case 10: return "addresses TikTok's player passed on";
            case 11: return "the backup address list";
            default: return "source " + type;
        }
    }

    /** The route dispatch's states, in the order TikTok's network stack numbers them. */
    private static final String[] ROUTE_STATES = {
        null, "bad original URL", "network stack not ready", "route lookup timed out", "bad final URL",
        "no route answer", "route dispatch failed", "route lookup not reached",
    };

    private static final Object LOCK = new Object();
    /** Guarded by LOCK. Each address seen, by its letter. */
    private static final Map<String, String> LABELS = new LinkedHashMap<>();
    /** Guarded by LOCK. Which sources named each letter. */
    private static final Map<String, Set<String>> LABEL_SOURCES = new LinkedHashMap<>();
    /** Guarded by LOCK. Every host the image loader was asked for or answered from. */
    private static final Set<String> PICTURE_HOSTS = new LinkedHashSet<>();
    /** Guarded by LOCK. Per host, per source, how many entries, and the letters they named. */
    private static final Map<String, Map<String, Lookup>> LOOKUPS = new LinkedHashMap<>();
    /** Guarded by LOCK. Per original host, what the route dispatch did with it. */
    private static final Map<String, Map<String, long[]>> ROUTES = new LinkedHashMap<>();
    /** Guarded by LOCK. Per host, address and outcome, what the loader answered. */
    private static final Map<String, Answer> ANSWERS = new LinkedHashMap<>();
    /** Guarded by LOCK. Requests that stopped before any answer, by the hosts they asked and why. */
    private static final Map<String, long[]> STOPS = new LinkedHashMap<>();
    /** Guarded by LOCK. Picture requests the media loader started and how they ended, past every cap above. */
    private static long startedRequests;
    private static long loadedAnswers;
    private static long failedAnswers;
    private static long stoppedRequests;
    /** The loader's per-stage times, in the order {@link Answer#longest} keeps them. */
    private static final String[] STAGES = {"DNS", "connect", "TLS", "server wait"};

    private static final Object NO_FIELD = new Object();
    private static final Map<String, Object> FIELDS = new ConcurrentHashMap<>();

    private static final Pattern URL = compiled("(?i)\\b[a-z][a-z0-9+.-]*://([^/\\s?#:,;)\\}\\]\"']+)[^\\s,;)\\}\\]\"']*");
    private static final Pattern IPV4 = compiled("\\b\\d{1,3}(?:\\.\\d{1,3}){3}\\b");
    /** Checked further in {@link #isIpv6}, so a time like 12:30:45 stays as it is. */
    private static final Pattern IPV6 = compiled("(?i)\\b[0-9a-f]{1,4}(?::[0-9a-f]{0,4}){2,7}\\b");
    private static final Pattern SPLIT = compiled("[,;\\s]+");
    private static final Pattern WORTH_READING = compiled("(?i).*(err|msg|reason|fail).*");

    private static final class Lookup {
        long times;
        /** The addresses as the cache took them. They get their letters only when a report is made. */
        final Set<String> addresses = new LinkedHashSet<>();
        String error;
    }

    private static final class Answer {
        long times;
        int status;
        int retries;
        long fastest = -1;
        long slowest = -1;
        String said;
        /** The longest DNS, connect, TLS and server wait seen, in ms, -1 for none. */
        final long[] longest = {-1, -1, -1, -1};

        void add(int status, int retries, long total, long[] stages, String said) {
            times++;
            this.status = status;
            if (retries > this.retries) this.retries = retries;
            if (total >= 0) {
                if (fastest < 0 || total < fastest) fastest = total;
                if (total > slowest) slowest = total;
            }
            for (int i = 0; i < longest.length && i < stages.length; i++) {
                if (stages[i] > longest[i]) longest[i] = stages[i];
            }
            if (said != null && !said.isEmpty()) this.said = said;
        }
    }

    private ImageRoutes() {
    }

    private static Pattern compiled(String regex) {
        try {
            return Pattern.compile(regex);
        } catch (RuntimeException refused) {
            return null;
        }
    }

    /** One entry the image loader's DNS cache takes. Never throws into the loader. */
    public static void resolved(Object host, Object info) {
        remember(host, info, false);
    }

    /** One entry the image loader keeps as a backup for when the cached addresses fail. */
    public static void backedUp(Object host, Object info) {
        remember(host, info, true);
    }

    private static void remember(Object host, Object info, boolean backup) {
        try {
            if (!(host instanceof String) || info == null) return;
            String name = ((String) host).trim().toLowerCase(Locale.ROOT);
            int type = intField(info, "mType", Integer.MIN_VALUE);
            if (name.isEmpty() || type == Integer.MIN_VALUE) return;
            ImageLoads.install();
            String source = (backup ? "a backup entry from " : "") + source(type);
            Object list = field(info, "mIpList");
            Object error = field(info, "mErrorStr");
            synchronized (LOCK) {
                Map<String, Lookup> sources = LOOKUPS.get(name);
                if (sources == null) {
                    if (LOOKUPS.size() >= HOST_LIMIT) return;
                    sources = new LinkedHashMap<>();
                    LOOKUPS.put(name, sources);
                }
                Lookup lookup = sources.get(source);
                if (lookup == null) {
                    lookup = new Lookup();
                    sources.put(source, lookup);
                }
                lookup.times++;
                if (list instanceof String && SPLIT != null) {
                    for (String address : SPLIT.split((String) list)) {
                        if (lookup.addresses.size() >= ADDRESSES_PER_LOOKUP) break;
                        if (isAddress(address)) lookup.addresses.add(address.toLowerCase(Locale.ROOT));
                    }
                }
                if (error instanceof String && !((String) error).trim().isEmpty()) {
                    String text = ((String) error).trim();
                    lookup.error = text.length() <= 4 * TEXT_LIMIT ? text : text.substring(0, 4 * TEXT_LIMIT);
                }
            }
        } catch (Throwable ignored) {
            // A lookup missing from the report beats a loader that throws.
        }
    }

    /** One route the image loader's URL dispatch answered. Never throws into it. */
    public static void dispatched(int state, Object originalUrl, Object finalUrl) {
        try {
            String original = host(originalUrl);
            if (original == null) return;
            ImageLoads.install();
            String moved = host(finalUrl);
            String outcome;
            if (state == 0) {
                outcome = moved == null || moved.equals(original) ? "kept" : "moved to " + moved;
            } else {
                outcome = state > 0 && state < ROUTE_STATES.length ? ROUTE_STATES[state] : "state " + state;
            }
            synchronized (LOCK) {
                Map<String, long[]> outcomes = ROUTES.get(original);
                if (outcomes == null) {
                    if (ROUTES.size() >= HOST_LIMIT) return;
                    outcomes = new LinkedHashMap<>();
                    ROUTES.put(original, outcomes);
                }
                long[] times = outcomes.get(outcome);
                if (times == null) {
                    if (outcomes.size() >= OUTCOME_LIMIT) outcome = OTHER;
                    times = outcomes.get(outcome);
                    if (times == null) {
                        times = new long[1];
                        outcomes.put(outcome, times);
                    }
                }
                times[0]++;
            }
        } catch (Throwable ignored) {
            // A route missing from the report beats a loader that throws.
        }
    }

    /**
     * One picture request handed to the image loader, counted so the report can say which loader
     * carried the pictures and how many requests never got an answer. Never throws into it.
     */
    public static void started(Object request) {
        try {
            if (request == null) return;
            List<String> asked = askedHosts(request);
            if (asked.isEmpty()) return;
            ImageLoads.install();
            synchronized (LOCK) {
                startedRequests++;
                addPictureHosts(asked);
            }
        } catch (Throwable ignored) {
            // A request missing from the count beats a loader that throws.
        }
    }

    /** One answer the image loader gave a request, loaded or failed. Never throws into it. */
    public static void answered(Object request, Object response) {
        try {
            if (request == null || response == null) return;
            List<String> asked = askedHosts(request);
            int code = intField(response, "code", 0);
            Object desc = field(response, "desc");
            Object detail = field(response, "detail");
            String used = detail == null ? null : host(field(detail, "url"));
            Object remote = detail == null ? null : field(detail, "remoteIp");
            int status = detail == null ? -1 : intField(detail, "statusCode", -1);
            int retries = detail == null ? 0 : intField(detail, "retryCount", 0);
            long total = detail == null ? -1 : longField(detail, "totalTime", -1);
            long[] stages = detail == null ? new long[0] : new long[]{longField(detail, "dnsTime", -1),
                longField(detail, "connectTime", -1), longField(detail, "tlsTime", -1), longField(detail, "waitTime", -1)};
            String first = asked.isEmpty() ? used : asked.get(0);
            if (first == null) return;
            ImageLoads.install();
            String endpoint = remote instanceof String ? address((String) remote) : null;
            if (!isAddress(endpoint)) endpoint = null;
            synchronized (LOCK) {
                if (code == 0) loadedAnswers++;
                else failedAnswers++;
                addPictureHosts(asked);
                if (used != null) addPictureHosts(Collections.singletonList(used));
                // Once the answers are full, a new address would get a letter no line names.
                if (ANSWERS.size() >= ANSWER_LIMIT && endpoint != null
                    && !LABELS.containsKey(endpoint.toLowerCase(Locale.ROOT))) return;
                String outcome = code == 0 ? "loaded" : (desc instanceof String && !((String) desc).isEmpty()
                    ? clean((String) desc) + " " : "") + "(code " + code + ")";
                String key = first + (used != null && !used.equals(first) ? ", answered by " + used : "")
                    + " from " + (endpoint == null ? NO_ADDRESS : named(endpoint, null)) + ": " + outcome;
                Answer answer = ANSWERS.get(key);
                if (answer == null) {
                    if (ANSWERS.size() >= ANSWER_LIMIT) return;
                    answer = new Answer();
                    ANSWERS.put(key, answer);
                }
                answer.add(status, retries, total, stages, code == 0 || detail == null ? null
                    : said(field(detail, "extraInfo")));
            }
        } catch (Throwable ignored) {
            // An answer missing from the report beats a loader that throws.
        }
    }

    /** One request the image loader stopped before any answer, a cancel among them. Never throws. */
    public static void stopped(Object request, Object error) {
        try {
            if (request == null) return;
            List<String> asked = askedHosts(request);
            if (asked.isEmpty()) return;
            int code = error == null ? 0 : intField(error, "code", 0);
            Object desc = error == null ? null : field(error, "desc");
            StringBuilder key = new StringBuilder("asking ").append(asked.get(0));
            for (int i = 1; i < asked.size(); i++) key.append(i == 1 ? " then " : ", ").append(asked.get(i));
            key.append(": ").append(desc instanceof String && !((String) desc).isEmpty()
                ? clean((String) desc) + " " : "").append("(code ").append(code).append(')');
            ImageLoads.install();
            synchronized (LOCK) {
                stoppedRequests++;
                addPictureHosts(asked);
                long[] times = STOPS.get(key.toString());
                if (times == null) {
                    if (STOPS.size() >= STOP_LIMIT) return;
                    times = new long[1];
                    STOPS.put(key.toString(), times);
                }
                times[0]++;
            }
        } catch (Throwable ignored) {
            // A stop missing from the report beats a loader that throws.
        }
    }

    /** Guarded by LOCK. Up to {@link #HOST_LIMIT} picture hosts, the first ones seen. */
    private static void addPictureHosts(List<String> hosts) {
        for (String host : hosts) {
            if (PICTURE_HOSTS.size() >= HOST_LIMIT) return;
            PICTURE_HOSTS.add(host);
        }
    }

    /** The hosts of a request's URL list, in the order the loader tries them, each once. */
    private static List<String> askedHosts(Object request) {
        List<String> hosts = new ArrayList<>();
        Object config = field(request, "taskConfig");
        Object urls = config == null ? null : field(config, "urls");
        if (!(urls instanceof List)) return hosts;
        for (Object url : (List<?>) urls) {
            String host = host(url);
            if (host != null && !hosts.contains(host)) hosts.add(host);
            if (hosts.size() >= 4) break;
        }
        return hosts;
    }

    /**
     * The scalar values in the loader's request log whose names speak of an error, as
     * {@code name=value}, with URLs cut to hosts and addresses given their letters. The native
     * loader's log has no schema the Java side reads, so one level of nested objects counts too,
     * as {@code parent.name}: every value under a parent named like an error, or the ones whose own
     * names are.
     */
    private static String said(Object log) {
        if (!(log instanceof JSONObject) || WORTH_READING == null) return null;
        StringBuilder out = new StringBuilder();
        errorValues((JSONObject) log, "", false, true, out, 0);
        if (out.length() == 0) return null;
        return out.length() <= TEXT_LIMIT ? out.toString() : out.substring(0, TEXT_LIMIT - 3) + "...";
    }

    /** Adds up to three error values in total to out, from json and one level below it. Returns how many are in. */
    private static int errorValues(JSONObject json, String prefix, boolean parentSaysError, boolean descend,
                                   StringBuilder out, int kept) {
        Iterator<String> keys = json.keys();
        while (keys.hasNext() && kept < 3) {
            String key = keys.next();
            Object value = json.opt(key);
            boolean saysError = parentSaysError || WORTH_READING.matcher(key).matches();
            if (value instanceof JSONObject) {
                if (descend) kept = errorValues((JSONObject) value, key + ".", saysError, false, out, kept);
                continue;
            }
            if (!saysError) continue;
            if (!(value instanceof String || value instanceof Number || value instanceof Boolean)) continue;
            String text = String.valueOf(value).trim();
            if (text.isEmpty()) continue;
            if (out.length() > 0) out.append(' ');
            out.append(clean(prefix + key)).append('=').append(clean(text));
            kept++;
        }
        return kept;
    }

    /** One line of text with URLs cut to hosts, addresses as letters, and spaces folded. */
    static String clean(String text) {
        if (text == null) return "";
        String out = URL == null ? "" : URL.matcher(text).replaceAll("$1");
        out = letters(out, IPV4);
        out = letters(out, IPV6);
        out = out.replaceAll("\\s+", " ").trim();
        return out.length() <= TEXT_LIMIT ? out : out.substring(0, TEXT_LIMIT - 3) + "...";
    }

    private static String letters(String text, Pattern pattern) {
        if (pattern == null) return text;
        Matcher found = pattern.matcher(text);
        StringBuffer out = new StringBuffer();
        while (found.find()) {
            String address = found.group();
            String kept = pattern == IPV6 && !isIpv6(address) ? address : named(address, null);
            found.appendReplacement(out, Matcher.quoteReplacement(kept));
        }
        found.appendTail(out);
        return out.toString();
    }

    private static boolean isIpv6(String text) {
        int colons = 0;
        for (int i = 0; i < text.length(); i++) if (text.charAt(i) == ':') colons++;
        return colons >= 3 || text.contains("::");
    }

    /** Whether a DNS cache item is an address, IPv4 or IPv6, and nothing else. */
    static boolean isAddress(String text) {
        if (text == null || text.isEmpty() || IPV4 == null || IPV6 == null) return false;
        return IPV4.matcher(text).matches() || (IPV6.matcher(text).matches() && isIpv6(text))
            || (text.startsWith("::") && text.length() > 2 && isIpv6(text));
    }

    /** An endpoint's address without brackets or port. */
    static String address(String endpoint) {
        String value = endpoint.trim();
        if (value.startsWith("[")) {
            int close = value.indexOf(']');
            return close > 0 ? value.substring(1, close) : value.substring(1);
        }
        int colon = value.indexOf(':');
        if (colon > 0 && colon == value.lastIndexOf(':')) return value.substring(0, colon);
        return value;
    }

    /** "address C" for an address with a letter, or "another address" once the letters run out. */
    private static String named(String address, String source) {
        String label = label(address, source);
        return ANOTHER_ADDRESS.equals(label) ? label : "address " + label;
    }

    /** The letter for an address, given on first sight, with the source that named it. */
    private static String label(String address, String source) {
        synchronized (LOCK) {
            String key = address.trim().toLowerCase(Locale.ROOT);
            String label = LABELS.get(key);
            if (label == null) {
                int next = LABELS.size();
                if (next >= LABEL_LIMIT) return ANOTHER_ADDRESS;
                label = (char) ('A' + next % 26) + (next < 26 ? "" : String.valueOf(next / 26 + 1));
                LABELS.put(key, label);
            }
            if (source != null) {
                Set<String> sources = LABEL_SOURCES.get(label);
                if (sources == null) {
                    sources = new LinkedHashSet<>();
                    LABEL_SOURCES.put(label, sources);
                }
                sources.add(source);
            }
            return label;
        }
    }

    /** A URL's host in lowercase, or null. */
    static String host(Object url) {
        if (!(url instanceof String)) return null;
        String value = ((String) url).trim();
        int scheme = value.indexOf("://");
        if (scheme <= 0) return null;
        int start = scheme + 3;
        int end = start;
        while (end < value.length() && "/?#:".indexOf(value.charAt(end)) < 0) end++;
        String host = value.substring(start, end);
        int at = host.lastIndexOf('@');
        if (at >= 0) host = host.substring(at + 1);
        return host.isEmpty() ? null : host.toLowerCase(Locale.ROOT);
    }

    private static Object field(Object owner, String name) {
        Class<?> type = owner.getClass();
        String key = type.getName() + '#' + name;
        Object found = FIELDS.get(key);
        if (found == null) {
            found = NO_FIELD;
            try {
                Field field = type.getField(name);
                if (!Modifier.isStatic(field.getModifiers())) found = field;
            } catch (NoSuchFieldException | SecurityException missing) {
                // Left out of the report.
            }
            FIELDS.put(key, found);
        }
        if (found == NO_FIELD) return null;
        try {
            return ((Field) found).get(owner);
        } catch (ReflectiveOperationException | RuntimeException unreadable) {
            return null;
        }
    }

    private static int intField(Object owner, String name, int otherwise) {
        Object value = field(owner, name);
        return value instanceof Integer ? (Integer) value : otherwise;
    }

    private static long longField(Object owner, String name, long otherwise) {
        Object value = field(owner, name);
        return value instanceof Long ? (Long) value : otherwise;
    }

    /**
     * The report lines, always at least the heading, which loader carried the pictures and the
     * "none" lines, so a phone whose pictures never touched the media loader says so.
     *
     * @param fetches the picture fetches Fresco started since the app started, through either loader
     */
    static List<String> lines(long fetches) {
        List<String> lines = new ArrayList<>();
        synchronized (LOCK) {
            lines.add("Image loader, with Log diagnostics on:");
            lines.add(carrier(fetches));
            // The lookups first, so their addresses have letters before the address lines are written.
            List<String> lookups = new ArrayList<>();
            for (String host : PICTURE_HOSTS) {
                Map<String, Lookup> sources = LOOKUPS.get(host);
                if (sources == null) continue;
                StringBuilder line = new StringBuilder("Lookup ").append(host).append(':');
                boolean firstSource = true;
                for (Map.Entry<String, Lookup> source : sources.entrySet()) {
                    Lookup lookup = source.getValue();
                    line.append(firstSource ? " " : ", ").append(lookup.times)
                        .append(lookup.times == 1 ? " time by " : " times by ").append(source.getKey());
                    if (!lookup.addresses.isEmpty()) {
                        List<String> letters = new ArrayList<>();
                        for (String address : lookup.addresses) letters.add(label(address, source.getKey()));
                        line.append(" (").append(String.join(", ", letters)).append(')');
                    }
                    if (lookup.error != null) line.append(", which said ").append(clean(lookup.error));
                    firstSource = false;
                }
                lookups.add(line.toString());
            }
            for (Map.Entry<String, String> label : LABELS.entrySet()) {
                Set<String> sources = LABEL_SOURCES.get(label.getValue());
                lines.add("Address " + label.getValue() + ": " + (label.getKey().indexOf(':') >= 0 ? "IPv6" : "IPv4")
                    + (sources == null ? ", from no lookup seen here" : ", from " + String.join(" and ", sources)));
            }
            lines.addAll(lookups);
            if (lookups.isEmpty()) lines.add("Lookups: none of the picture hosts went through the loader's DNS cache");
            boolean routed = false;
            for (String host : PICTURE_HOSTS) {
                Map<String, long[]> outcomes = ROUTES.get(host);
                if (outcomes == null) continue;
                routed = true;
                StringBuilder line = new StringBuilder("Route config ").append(host).append(':');
                boolean firstOutcome = true;
                for (Map.Entry<String, long[]> outcome : outcomes.entrySet()) {
                    line.append(firstOutcome ? " " : ", ").append(outcome.getKey()).append(' ')
                        .append(outcome.getValue()[0]).append(outcome.getValue()[0] == 1 ? " time" : " times");
                    firstOutcome = false;
                }
                lines.add(line.toString());
            }
            if (!routed) lines.add("Route config: no picture host went through TikTok's route dispatch");
            for (Map.Entry<String, Answer> entry : ANSWERS.entrySet()) {
                Answer answer = entry.getValue();
                StringBuilder line = new StringBuilder("Loader ").append(entry.getKey()).append(", ")
                    .append(answer.times).append(answer.times == 1 ? " time" : " times");
                if (answer.status >= 0) line.append(", HTTP ").append(answer.status);
                if (answer.retries > 0) line.append(", up to ").append(answer.retries)
                    .append(answer.retries == 1 ? " retry" : " retries");
                if (answer.fastest >= 0) {
                    line.append(", ").append(answer.fastest == answer.slowest ? answer.fastest + " ms"
                        : answer.fastest + " to " + answer.slowest + " ms");
                }
                boolean firstStage = true;
                for (int i = 0; i < STAGES.length; i++) {
                    if (answer.longest[i] <= 0) continue;
                    line.append(firstStage ? ", longest " : ", ").append(STAGES[i]).append(' ')
                        .append(answer.longest[i]).append(" ms");
                    firstStage = false;
                }
                if (answer.said != null) line.append(", said ").append(answer.said);
                lines.add(line.toString());
            }
            for (Map.Entry<String, long[]> stop : STOPS.entrySet()) {
                lines.add("Loader stopped before an answer, " + stop.getKey() + ", " + stop.getValue()[0]
                    + (stop.getValue()[0] == 1 ? " time" : " times"));
            }
        }
        return lines;
    }

    /**
     * Guarded by LOCK. Which loader carried this run's pictures. Fresco hands each network fetch
     * to the media loader or to TikTok's regular network stack (the media loader also passes a
     * fetch on to that stack when it isn't running), so what the media loader didn't take went there.
     */
    private static String carrier(long fetches) {
        long ended = loadedAnswers + failedAnswers + stoppedRequests;
        long took = Math.max(startedRequests, ended);
        if (took == 0) {
            if (fetches <= 0) return "Picture loader: no picture fetch has gone out since the app started";
            return "Picture loader: TikTok's regular network stack carried " + (fetches == 1 ? "the 1 picture fetch"
                : "all " + fetches + " picture fetches") + " since the app started, and its media loader took none";
        }
        String outcomes = " (" + loadedAnswers + " loaded, " + failedAnswers + " failed, " + stoppedRequests
            + " stopped before an answer" + (startedRequests > ended ? ", " + (startedRequests - ended)
            + " with no answer yet" : "") + ")";
        if (took < fetches) {
            return "Picture loader: TikTok's media loader took " + took + " of the " + fetches
                + " picture fetches since the app started" + outcomes + ", and the other " + (fetches - took)
                + " went through TikTok's regular network stack";
        }
        String what = took == fetches ? (fetches == 1 ? "the 1 picture fetch" : "all " + fetches + " picture fetches")
            : took + (took == 1 ? " picture request" : " picture requests");
        return "Picture loader: TikTok's media loader took " + what + " since the app started" + outcomes;
    }

    static void resetForTests() {
        synchronized (LOCK) {
            LABELS.clear();
            LABEL_SOURCES.clear();
            PICTURE_HOSTS.clear();
            LOOKUPS.clear();
            ROUTES.clear();
            ANSWERS.clear();
            STOPS.clear();
            startedRequests = 0;
            loadedAnswers = 0;
            failedAnswers = 0;
            stoppedRequests = 0;
        }
        FIELDS.clear();
    }
}
