/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.tiktok.spoof.sim;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.telephony.TelephonyManager;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.tiktok.settings.Settings;
import app.morphe.extension.tiktok.spoof.region.RegionSpoof;

/**
 * Keeps TikTok's network stack on the phone's real SIM while SIM spoof shows the rest of the app
 * the preset (#415).
 *
 * <p>TTNet asks the app for the carrier region, the app region (the carrier region first), the
 * carrier code and an init-region header, sends them to its routing config server and keeps the
 * store region that comes back. With the US preset on a phone on a Bangladeshi network, the image
 * and API hosts it was handed were the US side's, and 317 of 340 image fetches came back 403 until
 * a VPN moved the phone's address to match. The patch passes every answer of those getters
 * through here. An answer still holding the preset gets the phone's own value back, in the case
 * TikTok wrote it in. Anything else came from somewhere the preset doesn't reach and stays, and so
 * does every answer when the phone has no SIM to read or the spoof is off. The app's own requests
 * and screens keep the preset, since the getters TikTok reads for them aren't these.
 *
 * <p>Some phones need the stack to keep the preset, and every answer stays for them. One whose
 * SIM or network is from a country where TikTok isn't offered or is restricted (#523, #560).
 * With a Chinese SIM the stack routed by CN and the app showed "No internet connection" for
 * everyone in China who uses the spoof to get in. With a Russian SIM, TTNet's config server
 * handed back a Russian store region: TTNet saves it, sends it as {@code x-tt-store-region} on
 * sign-in and device registration requests, and TikTok's store region manager and region SDK
 * take it as the region the app is in. Russia has had TikTok's restricted mode since 2022, so
 * the feed went to Russia's and posting stopped. One whose traffic goes through a VPN, since the
 * address TikTok sees is then the VPN's and the preset is what matches it, which is how #415's
 * phone loaded images too. And one whose owner turned on {@link Settings#SIM_SPOOF_KEEP_NETWORK},
 * for any other country that needs the same (#560).
 */
@SuppressWarnings("unused")
public final class NetworkStackSim {
    private static final AtomicLong SWAPPED = new AtomicLong();
    private static final AtomicLong ADDRESS_LISTS_USED = new AtomicLong();
    private static final AtomicLong ADDRESS_LISTS_SET_ASIDE = new AtomicLong();
    private static final AtomicBoolean ADDRESSES_LOGGED = new AtomicBoolean();
    static final int ADDRESS_HOST_LIMIT = 24;
    /** Guarded by itself. */
    private static final Set<String> ADDRESS_HOSTS = new LinkedHashSet<>();
    private static final Object NO_DOMAIN_FIELD = new Object();
    private static final Map<Class<?>, Object> DOMAIN_FIELDS = new ConcurrentHashMap<>();

    /** The settings row that keeps the preset by hand, as the export names it. */
    public static final String KEEP_SWITCH = "Use the preset for TikTok's servers";
    private static final AtomicBoolean KEPT_LOGGED = new AtomicBoolean();

    /**
     * Where TikTok isn't offered or is restricted, so a SIM from there is the one the spoof
     * hides. Not offered: mainland China, Hong Kong (TikTok left in 2020), India (banned since
     * 2020), Iran, Afghanistan and North Korea. Restricted: Russia, where TikTok has stopped new
     * posts and hidden foreign videos since 2022 (#560).
     */
    private static final String[] NOT_OFFERED_OR_RESTRICTED = {"cn", "hk", "in", "ir", "af", "kp", "ru"};

    private NetworkStackSim() {
    }

    /** The carrier region or app region TTNet routes by. */
    public static String region(String value) {
        try {
            String preset = presetCountry();
            if (preset == null || value == null || !value.trim().equalsIgnoreCase(preset)) return value;
            String real = realCountry(preset);
            if (real == null) return value;
            SWAPPED.incrementAndGet();
            return value.equals(value.toUpperCase(Locale.ROOT))
                    ? real.toUpperCase(Locale.ROOT) : real.toLowerCase(Locale.ROOT);
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Network stack region", failure);
            return value;
        }
    }

    /** The network's carrier code, as TTNet's native side asks for it. */
    public static String networkOperator(String value) {
        return operator(value, true);
    }

    /** The SIM's carrier code. */
    public static String simOperator(String value) {
        return operator(value, false);
    }

    /**
     * The header TTNet sends to its config server:
     * {@code carrierregion=US;mccmnc=310260;sysregion=BD;appregion=US}. The system region is the
     * phone's language setting and stays as it is.
     */
    public static String initRegion(String value) {
        if (value == null || value.indexOf('=') < 0) return value;
        try {
            String[] parts = value.split(";", -1);
            for (int index = 0; index < parts.length; index++) {
                int equals = parts[index].indexOf('=');
                if (equals < 0) continue;
                String key = parts[index].substring(0, equals);
                String field = parts[index].substring(equals + 1);
                String kept;
                switch (key.trim().toLowerCase(Locale.ROOT)) {
                    case "carrierregion":
                    case "appregion":
                        kept = region(field);
                        break;
                    case "mccmnc":
                        kept = simOperator(field);
                        break;
                    default:
                        continue;
                }
                parts[index] = key + "=" + kept;
            }
            return String.join(";", parts);
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Network stack init region", failure);
            return value;
        }
    }

    /**
     * The image server addresses a feed response hands TikTok's image loaders (#415). With 0.85.0
     * the network stack was on the real SIM (30 answers swapped, no more 403s), yet 65 of 95
     * images still failed through TikTok's image loader as "native error" or "task canceled"
     * until the spoof or a VPN was turned on or off. A feed response can carry, for each image
     * host, addresses TikTok's servers picked for the request, and the feed request still carries
     * the preset. The loaders connect to those addresses instead of looking the host up, so a
     * phone in Bangladesh was sent to the preset country's servers. While the stack is on the real
     * SIM, the list goes back as one entry with no host: TikTok clears the addresses the last list
     * left and adds none, and each host is looked up on the phone's own network. Anywhere else
     * (spoof off, a VPN, a SIM from where TikTok isn't offered or is restricted, the keep switch)
     * the list goes through as it came. Never throws into the feed.
     */
    public static List<?> imageAddresses(List<?> addresses) {
        if (addresses == null || addresses.isEmpty()) return addresses;
        try {
            String preset = presetCountry();
            boolean setAside = preset != null && realCountry(preset) != null;
            recordAddresses(addresses, setAside);
            if (!setAside) return addresses;
            if (ADDRESSES_LOGGED.compareAndSet(false, true)) {
                Logger.printInfo(() -> "Feed image server addresses set aside: the network stack is on the real SIM");
            }
            return cleared(addresses);
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Feed image server addresses", failure);
            return addresses;
        }
    }

    /** How many answers went back to the real SIM since the app started, for the diagnostic export. */
    static long swapped() {
        return SWAPPED.get();
    }

    /**
     * Why the network stack keeps the preset right now, for the diagnostic export (#560): the
     * keep switch, the SIM's or the network's country from {@link #NOT_OFFERED_OR_RESTRICTED},
     * or a VPN. Null when it doesn't, or when the spoof is off and there's no preset to keep.
     */
    static String keptReason() {
        try {
            if (presetCountry() == null) return null;
            TelephonyManager phone = phone();
            return phone == null ? null : keptBy(phone);
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Network stack keep reason", failure);
            return null;
        }
    }

    /** Feed address lists handed on as they came since the app started. */
    static long addressListsUsed() {
        return ADDRESS_LISTS_USED.get();
    }

    /** Feed address lists set aside since the app started. */
    static long addressListsSetAside() {
        return ADDRESS_LISTS_SET_ASIDE.get();
    }

    /** The image hosts the feed's address lists named, at most {@link #ADDRESS_HOST_LIMIT}. */
    static Set<String> addressHosts() {
        synchronized (ADDRESS_HOSTS) {
            return new LinkedHashSet<>(ADDRESS_HOSTS);
        }
    }

    static void resetForTests() {
        SWAPPED.set(0);
        ADDRESS_LISTS_USED.set(0);
        ADDRESS_LISTS_SET_ASIDE.set(0);
        ADDRESSES_LOGGED.set(false);
        KEPT_LOGGED.set(false);
        synchronized (ADDRESS_HOSTS) {
            ADDRESS_HOSTS.clear();
        }
    }

    private static void recordAddresses(List<?> addresses, boolean setAside) {
        (setAside ? ADDRESS_LISTS_SET_ASIDE : ADDRESS_LISTS_USED).incrementAndGet();
        for (Object entry : addresses) {
            String host = addressHost(entry);
            if (host == null) continue;
            synchronized (ADDRESS_HOSTS) {
                if (ADDRESS_HOSTS.size() < ADDRESS_HOST_LIMIT) ADDRESS_HOSTS.add(host);
            }
        }
    }

    /** An entry's host, read from its public {@code domain} field, or null when it has none. */
    private static String addressHost(Object entry) {
        if (entry == null) return null;
        Class<?> type = entry.getClass();
        Object field = DOMAIN_FIELDS.get(type);
        if (field == null) {
            field = domainField(type);
            DOMAIN_FIELDS.put(type, field);
        }
        if (field == NO_DOMAIN_FIELD) return null;
        try {
            Object value = ((Field) field).get(entry);
            if (!(value instanceof String)) return null;
            String host = ((String) value).trim().toLowerCase(Locale.ROOT);
            return isHostName(host) ? host : null;
        } catch (ReflectiveOperationException | RuntimeException unreadable) {
            return null;
        }
    }

    private static Object domainField(Class<?> type) {
        try {
            Field field = type.getField("domain");
            return field.getType() == String.class && !Modifier.isStatic(field.getModifiers()) ? field : NO_DOMAIN_FIELD;
        } catch (NoSuchFieldException | SecurityException missing) {
            return NO_DOMAIN_FIELD;
        }
    }

    /** Letters, digits, dots and hyphens only, so nothing else from a response reaches the export. */
    private static boolean isHostName(String host) {
        if (host.isEmpty() || host.length() > 253) return false;
        for (int index = 0; index < host.length(); index++) {
            char c = host.charAt(index);
            if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '.' || c == '-')) return false;
        }
        return true;
    }

    /**
     * One blank entry of the list's own type. TikTok clears its address table when a list has
     * anything in it and skips an entry with no host, so the table ends up empty. Null when no
     * blank one can be made, which TikTok reads as no list: the table is left as it was.
     */
    private static List<?> cleared(List<?> addresses) {
        Object first = addresses.get(0);
        if (first == null) return null;
        Object domain = domainField(first.getClass());
        if (domain == NO_DOMAIN_FIELD) return null;
        try {
            Object blank = first.getClass().getConstructor().newInstance();
            return ((Field) domain).get(blank) == null ? Collections.singletonList(blank) : null;
        } catch (ReflectiveOperationException | RuntimeException unbuildable) {
            return null;
        }
    }

    /**
     * The phone's own country when the network stack goes back to the real SIM instead of the
     * preset, or null when the preset stays: no phone to read, a SIM or network from where TikTok
     * isn't offered or is restricted, a VPN, the keep switch, no country on the SIM or the
     * network, or one that is the preset.
     */
    private static String realCountry(String preset) {
        TelephonyManager phone = phone();
        if (phone == null || keepsThePreset(phone)) return null;
        String real = firstOf(phone.getSimCountryIso(), phone.getNetworkCountryIso());
        return real.isEmpty() || real.equalsIgnoreCase(preset) ? null : real;
    }

    private static String operator(String value, boolean network) {
        try {
            String preset = presetOperator();
            if (preset == null || value == null || !value.trim().equals(preset)) return value;
            TelephonyManager phone = phone();
            if (phone == null || keepsThePreset(phone)) return value;
            String real = network
                    ? firstOf(phone.getNetworkOperator(), phone.getSimOperator())
                    : firstOf(phone.getSimOperator(), phone.getNetworkOperator());
            if (real.isEmpty() || real.equals(preset)) return value;
            SWAPPED.incrementAndGet();
            return real;
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Network stack operator", failure);
            return value;
        }
    }

    /** The preset country the SIM getters answer with, or null when they answer the phone's own. */
    private static String presetCountry() {
        if (Utils.getContext() == null || !Settings.SIM_SPOOF.get()) return null;
        SimRotation.ensure();
        String iso = Settings.SIM_SPOOF_ISO.get();
        return RegionSpoof.validCountry(iso) ? iso.trim() : null;
    }

    private static String presetOperator() {
        if (Utils.getContext() == null || !Settings.SIM_SPOOF.get()) return null;
        SimRotation.ensure();
        String code = Settings.SIMSPOOF_MCCMNC.get();
        return SpoofSimPatch.validMccMnc(code) ? code.trim() : null;
    }

    private static TelephonyManager phone() {
        Context context = Utils.getContext();
        return context == null ? null : (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
    }

    /** True when the stack should keep the preset, logged once with the reason. */
    private static boolean keepsThePreset(TelephonyManager phone) {
        String reason = keptBy(phone);
        if (reason == null) return false;
        if (KEPT_LOGGED.compareAndSet(false, true)) {
            Logger.printInfo(() -> "Network stack kept on the preset: " + reason);
        }
        return true;
    }

    /**
     * Why the stack keeps the preset, or null when it goes back to the real SIM: the keep
     * switch, a SIM or network from where TikTok isn't offered or is restricted, or a VPN. Only
     * a code from {@link #NOT_OFFERED_OR_RESTRICTED} is ever named, never any other country.
     */
    private static String keptBy(TelephonyManager phone) {
        if (Settings.SIM_SPOOF_KEEP_NETWORK.get()) return KEEP_SWITCH + " is on";
        String sim = notOfferedOrRestricted(phone.getSimCountryIso());
        if (sim != null) return "SIM from " + sim;
        String network = notOfferedOrRestricted(phone.getNetworkCountryIso());
        if (network != null) return "network from " + network;
        return onVpn() ? "VPN on" : null;
    }

    /** The country in capitals when TikTok isn't offered or is restricted there, else null. */
    static String notOfferedOrRestricted(String country) {
        if (country == null) return null;
        String code = country.trim().toLowerCase(Locale.ROOT);
        for (String listed : NOT_OFFERED_OR_RESTRICTED) {
            if (listed.equals(code)) return listed.toUpperCase(Locale.ROOT);
        }
        return null;
    }

    /**
     * Whether TikTok's traffic goes through a VPN. Hide VPN answers TikTok's own checks false, but
     * not this class's, so this reads the real answer. Anything unreadable counts as no VPN.
     */
    private static boolean onVpn() {
        try {
            Context context = Utils.getContext();
            ConnectivityManager connectivity = context == null
                    ? null : (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (connectivity == null) return false;
            Network active = connectivity.getActiveNetwork();
            NetworkCapabilities capabilities = active == null ? null : connectivity.getNetworkCapabilities(active);
            return capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        } catch (RuntimeException failure) {
            Logger.printInfo(() -> "Network stack VPN check unreadable, counted as no VPN", failure);
            return false;
        }
    }

    private static String firstOf(String first, String second) {
        if (first != null && !first.trim().isEmpty()) return first.trim();
        return second == null ? "" : second.trim();
    }
}
