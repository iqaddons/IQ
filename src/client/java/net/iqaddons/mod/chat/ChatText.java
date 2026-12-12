package net.iqaddons.mod.chat;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;

/** Text rules the client applies before sending and after receiving; the server enforces the same. */
public final class ChatText {
    public static final int MAX_LENGTH = 256;
    public static final long MIN_GAP_MILLIS = 1_500L;
    private static final Pattern FORMATTING = Pattern.compile("\u00a7.?", Pattern.DOTALL);
    private static final Pattern INVISIBLE = Pattern.compile("[\\p{Cc}\\p{Cf}\u2028\u2029]");
    private static final Pattern SPACES = Pattern.compile("\\s+");
    private static final Pattern DURATION = Pattern.compile("(?i)(\\d{1,4}[smhdw])+|perm|permanent|forever");
    private static final Pattern NICK = Pattern.compile("[A-Za-z0-9_]{1,16}");

    private ChatText() {}

    /** Drops section-sign formatting codes, control/format characters and repeated whitespace. */
    public static String sanitize(String raw) {
        if (raw == null) return "";
        String text = FORMATTING.matcher(raw).replaceAll("");
        text = INVISIBLE.matcher(text).replaceAll(" ");
        return SPACES.matcher(text).replaceAll(" ").trim();
    }

    public static boolean isDuration(String token) {
        return token != null && DURATION.matcher(token).matches();
    }

    public static boolean isNick(String token) {
        return token != null && NICK.matcher(token).matches();
    }

    /** True when {@code text} contains {@code nick} as a whole word, ignoring case. */
    public static boolean mentions(String text, String nick) {
        if (text == null || nick == null || nick.isEmpty()) return false;
        String lowerText = text.toLowerCase(Locale.ROOT);
        String lowerNick = nick.toLowerCase(Locale.ROOT);
        for (int at = lowerText.indexOf(lowerNick); at >= 0; at = lowerText.indexOf(lowerNick, at + 1)) {
            boolean startOk = at == 0 || !isNickChar(lowerText.charAt(at - 1));
            int end = at + lowerNick.length();
            boolean endOk = end == lowerText.length() || !isNickChar(lowerText.charAt(end));
            if (startOk && endOk) return true;
        }
        return false;
    }

    private static boolean isNickChar(char c) {
        return c == '_' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9';
    }

    /**
     * Arguments of "/iqc ban nick [duration] [reason...]": the first word is a duration only when
     * it looks like one, otherwise everything is the reason.
     */
    public record DurationAndReason(String duration, String reason) {}

    public static DurationAndReason splitDurationAndReason(String rest) {
        String trimmed = rest == null ? "" : rest.trim();
        if (trimmed.isEmpty()) return new DurationAndReason(null, null);
        int space = trimmed.indexOf(' ');
        String first = space < 0 ? trimmed : trimmed.substring(0, space);
        if (!isDuration(first)) return new DurationAndReason(null, trimmed);
        String reason = space < 0 ? null : trimmed.substring(space + 1).trim();
        return new DurationAndReason(first, reason == null || reason.isEmpty() ? null : reason);
    }

    /**
     * The serverId given to Mojang's join endpoint for a server challenge. The prefix means the
     * IQ server cannot make a client join an arbitrary (real) Minecraft server's hash.
     */
    public static String mojangServerId(String challenge) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(("iq-chat:" + challenge).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
