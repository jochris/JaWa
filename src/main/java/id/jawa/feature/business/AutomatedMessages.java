package id.jawa.feature.business;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Local greeting/away automation for WhatsApp Business accounts.
 * <p>
 * Greeting and away messages have no companion protocol: they are
 * primary-phone Business-app automation, not synced to linked devices, and
 * no library (Baileys/zapo/whatsmeow/whatsapp-rust) exposes a wire API for
 * them. JaWa therefore implements the same trigger rules locally: the
 * application feeds incoming-chat timestamps in and sends the returned text
 * as a normal message.
 * <ul>
 *   <li>Greeting: first message from a chat, or after 14 days of silence.</li>
 *   <li>Away: always, on a custom weekly schedule, or outside business hours.</li>
 * </ul>
 * Recipient filters mirror the app: everyone, everyone not in the address
 * book, everyone except a list, or only a list.
 */
public final class AutomatedMessages {

    public static final long GREETING_SILENCE_MS = 14L * 24 * 60 * 60 * 1000;

    public enum Recipients { EVERYONE, NOT_IN_ADDRESS_BOOK, EXCEPT, ONLY }

    public enum AwaySchedule { ALWAYS, CUSTOM, OUTSIDE_BUSINESS_HOURS }

    /** One open window on a weekday; close before open wraps past midnight. */
    public record Window(LocalTime open, LocalTime close) {
        boolean contains(LocalTime time) {
            if (open.equals(close)) return true;
            return open.isBefore(close)
                ? !time.isBefore(open) && time.isBefore(close)
                : !time.isBefore(open) || time.isBefore(close);
        }
    }

    public record Greeting(boolean enabled, String message, Recipients recipients,
                           Set<String> recipientJids) {
        public static Greeting of(String message) {
            return new Greeting(true, message, Recipients.EVERYONE, Set.of());
        }
    }

    public record Away(boolean enabled, String message, Recipients recipients,
                       Set<String> recipientJids, AwaySchedule schedule,
                       Map<DayOfWeek, Window> windows) {
        public static Away always(String message) {
            return new Away(true, message, Recipients.EVERYONE, Set.of(),
                AwaySchedule.ALWAYS, Map.of());
        }

        public static Away outsideBusinessHours(String message,
                                                Map<DayOfWeek, Window> businessHours) {
            return new Away(true, message, Recipients.EVERYONE, Set.of(),
                AwaySchedule.OUTSIDE_BUSINESS_HOURS, businessHours);
        }
    }

    private volatile Greeting greeting;
    private volatile Away away;
    private final Map<String, Long> lastIncomingByChat = new ConcurrentHashMap<>();
    private final Map<String, Long> lastGreetingByChat = new ConcurrentHashMap<>();
    private final Map<String, Long> lastAwayByChat = new ConcurrentHashMap<>();

    public void setGreeting(Greeting greeting) { this.greeting = greeting; }
    public void setAway(Away away) { this.away = away; }
    public Greeting greeting() { return greeting; }
    public Away away() { return away; }

    /**
     * Records an incoming message and returns the automated text to send,
     * or null. Away wins over greeting when both would fire. Each kind is
     * sent at most once per chat per silence window (greeting) or per
     * incoming burst separated by {@code awayCooldownMs} (away).
     */
    public String onIncoming(String chatJid, boolean inAddressBook, long nowMs,
                             LocalDateTime now, long awayCooldownMs) {
        Long previous = lastIncomingByChat.put(chatJid, nowMs);
        Away a = away;
        if (a != null && a.enabled() && a.message() != null && !a.message().isBlank()
                && recipientMatches(a.recipients(), a.recipientJids(), chatJid, inAddressBook)
                && awayActive(a, now)) {
            Long last = lastAwayByChat.get(chatJid);
            if (last == null || nowMs - last >= awayCooldownMs) {
                lastAwayByChat.put(chatJid, nowMs);
                return a.message();
            }
            return null;
        }
        Greeting g = greeting;
        if (g != null && g.enabled() && g.message() != null && !g.message().isBlank()
                && recipientMatches(g.recipients(), g.recipientJids(), chatJid, inAddressBook)
                && (previous == null || nowMs - previous >= GREETING_SILENCE_MS)) {
            Long last = lastGreetingByChat.get(chatJid);
            if (last == null || nowMs - last >= GREETING_SILENCE_MS) {
                lastGreetingByChat.put(chatJid, nowMs);
                return g.message();
            }
        }
        return null;
    }

    static boolean recipientMatches(Recipients mode, Set<String> jids,
                                    String chatJid, boolean inAddressBook) {
        return switch (mode == null ? Recipients.EVERYONE : mode) {
            case EVERYONE -> true;
            case NOT_IN_ADDRESS_BOOK -> !inAddressBook;
            case EXCEPT -> jids == null || !jids.contains(chatJid);
            case ONLY -> jids != null && jids.contains(chatJid);
        };
    }

    static boolean awayActive(Away away, LocalDateTime now) {
        return switch (away.schedule() == null ? AwaySchedule.ALWAYS : away.schedule()) {
            case ALWAYS -> true;
            case CUSTOM -> insideWindows(away.windows(), now);
            case OUTSIDE_BUSINESS_HOURS -> !insideWindows(away.windows(), now);
        };
    }

    private static boolean insideWindows(Map<DayOfWeek, Window> windows, LocalDateTime now) {
        if (windows == null || windows.isEmpty()) return false;
        Window today = windows.get(now.getDayOfWeek());
        if (today != null && today.contains(now.toLocalTime())) return true;
        // Overnight window opened yesterday still covers early today.
        Window yesterday = windows.get(now.getDayOfWeek().minus(1));
        return yesterday != null && yesterday.open().isAfter(yesterday.close())
            && now.toLocalTime().isBefore(yesterday.close());
    }
}
