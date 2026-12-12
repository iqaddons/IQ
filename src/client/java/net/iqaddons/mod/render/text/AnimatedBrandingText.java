package net.iqaddons.mod.render.text;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.StringDecomposer;
import java.util.ArrayList;
import java.util.List;

/** Central, renderer-agnostic branding policy for the IQ prefix and author names. */
public final class AnimatedBrandingText {
    public static final long CYCLE_MILLIS = 1_800L;
    public static final String SUPPORTER_PREFIX_MARKER = "iqaddons:supporter_prefix";
    private static final int[] PREFIX_PALETTE = {0xFFB3DE, 0xFF4FB4, 0xD84CFF};
    private AnimatedBrandingText() {}
    private static final NickStyles.Table NO_NICKS = NickStyles.Table.of(java.util.Map.of());

    /** The nick table, or an empty one while /iq nicks toggle is off (the IQ prefix still animates). */
    private static NickStyles.Table table() {
        return NickColorsToggle.enabled() ? NickStyles.current() : NO_NICKS;
    }

    public static MutableComponent supporterPrefix() {
        return Component.empty().append(
                Component.literal("[IQ] ").withStyle(s -> s
                        .withBold(true)
                        .withColor(0xFF4FB4)
                        .withInsertion(SUPPORTER_PREFIX_MARKER))
        );
    }
    public static FormattedCharSequence transform(String text, long millis, boolean prefixEnabled) {
        if (!containsPossibleName(text) && !(prefixEnabled && text.startsWith("§d§l[IQ]"))) return sequence(text, Style.EMPTY);
        return transform(sequence(text, Style.EMPTY), millis, prefixEnabled);
    }
    public static FormattedCharSequence transform(FormattedCharSequence input, long millis, boolean prefixEnabled) {
        if (input instanceof AnimatedSequence || input instanceof FixedColorSequence) return input;
        Scan scan = new Scan(); input.accept(scan); scan.names.end();
        if (!scan.names.found && !(prefixEnabled && (scan.hasSupporterPrefix || scan.startsWithPrefix()))) return input;
        return new AnimatedSequence(input, millis, prefixEnabled);
    }
    /** Marks text whose colors must be drawn as given, such as a shadow. */
    public static FormattedCharSequence fixedColors(FormattedCharSequence input) { return new FixedColorSequence(input); }
    public static boolean containsNick(String text) { return containsPossibleName(text); }
    public static boolean isTransformed(FormattedCharSequence input) { return input instanceof AnimatedSequence; }

    public static List<NickRun> nickRuns(String text, long millis) {
        if (!containsPossibleName(text)) return List.of(new NickRun(text, null));
        int[] colors = colorsForText(text, millis);
        List<NickRun> runs = new ArrayList<>();
        int[] charOffsets = new int[colors.length + 1];
        for (int glyph = 0, charOffset = 0; glyph < colors.length; glyph++) {
            charOffsets[glyph] = charOffset;
            charOffset += Character.charCount(text.codePointAt(charOffset));
            charOffsets[glyph + 1] = charOffset;
        }
        int startGlyph = 0;
        Integer color = colors.length == 0 || colors[0] < 0 ? null : colors[0];
        for (int i = 1; i <= colors.length; i++) {
            Integer next = i == colors.length || colors[i] < 0 ? null : colors[i];
            if (i == colors.length || !java.util.Objects.equals(color, next)) {
                runs.add(new NickRun(text.substring(charOffsets[startGlyph], charOffsets[i]), color)); startGlyph = i; color = next;
            }
        }
        return runs;
    }
    public record NickRun(String text, Integer color) {}

    private record FixedColorSequence(FormattedCharSequence source) implements FormattedCharSequence {
        @Override public boolean accept(net.minecraft.util.FormattedCharSink sink) { return source.accept(sink); }
    }
    private static final class AnimatedSequence implements FormattedCharSequence {
        private final FormattedCharSequence source; private final long millis; private final boolean prefixEnabled;
        private AnimatedSequence(FormattedCharSequence source, long millis, boolean prefixEnabled) { this.source = source; this.millis = millis; this.prefixEnabled = prefixEnabled; }
        @Override public boolean accept(net.minecraft.util.FormattedCharSink sink) {
            List<Glyph> glyphs = new ArrayList<>();
            source.accept((index, style, cp) -> { glyphs.add(new Glyph(index, style, cp)); return true; });
            StringBuilder plain = new StringBuilder(glyphs.size());
            for (Glyph glyph : glyphs) plain.appendCodePoint(glyph.codePoint());
            int[] nameColors = colorsForText(plain.toString(), millis);
            boolean legacyPrefix = prefixEnabled && isLegacySupporterPrefix(glyphs);
            for (int i = 0; i < glyphs.size(); i++) {
                Glyph glyph = glyphs.get(i); Style style = glyph.style();
                int color = i < nameColors.length ? nameColors[i] : -1;
                boolean markedPrefixGlyph = SUPPORTER_PREFIX_MARKER.equals(style.getInsertion()) && !Character.isWhitespace(glyph.codePoint());
                if (color < 0 && prefixEnabled && (markedPrefixGlyph || legacyPrefix && i < 4)) color = waveColor(PREFIX_PALETTE, millis, i, CYCLE_MILLIS);
                if (color >= 0) style = style.withColor(color);
                if (!sink.accept(glyph.index(), style, glyph.codePoint())) return false;
            }
            return true;
        }
    }

    /** Colors each glyph of a whole-word nick from {@link NickStyles}; -1 leaves a glyph untouched. */
    private static int[] colorsForText(String text, long millis) {
        int[] colors = new int[text.codePointCount(0, text.length())]; java.util.Arrays.fill(colors, -1);
        if (!containsPossibleName(text)) return colors;
        NickStyles.Table table = table();
        int[] cps = text.codePoints().toArray();
        int start = 0;
        while (start < cps.length) {
            if (!NickStyles.isWordChar(cps[start])) { start++; continue; }
            int end = start, hash = 0; boolean candidate = true;
            while (end < cps.length && NickStyles.isWordChar(cps[end])) {
                int c = NickStyles.nickChar(cps[end]);
                if (c < 0) candidate = false; else hash = 31 * hash + c;
                end++;
            }
            int length = end - start;
            NickStyles.NickStyle style = candidate && length <= NickStyles.MAX_NICK_LENGTH ? table.find(cps, start, length, hash) : null;
            if (style != null) for (int offset = 0; offset < length; offset++) colors[start + offset] = waveColor(style.palette(), millis, offset, style.cycleMillis());
            start = end;
        }
        return colors;
    }
    private static boolean isLegacySupporterPrefix(List<Glyph> glyphs) {
        int[] expected = {'[', 'I', 'Q', ']'};
        if (glyphs.size() < expected.length) return false;
        for (int i = 0; i < expected.length; i++) {
            Style style = glyphs.get(i).style();
            if (glyphs.get(i).codePoint() != expected[i]
                    || !style.isBold()
                    || style.getColor() == null
                    || style.getColor().getValue() != 0xFF55FF) return false;
        }
        return true;
    }
    /**
     * Fast pre-check on raw text: true if any word may be a known nick. Legacy "§x" codes are
     * skipped without ending the word, matching how the text looks once formatted.
     */
    private static boolean containsPossibleName(String text) {
        NameMatcher names = new NameMatcher(table());
        for (int i = 0; i < text.length() && !names.found; i++) {
            char c = text.charAt(i);
            if (c == '§') { i++; continue; }
            names.accept(c);
        }
        names.end();
        return names.found;
    }
    private static int waveColor(int[] palette, long millis, int offset, long cycleMillis) {
        double phase = Math.floorMod(millis, cycleMillis) / (double) cycleMillis + offset * 0.105;
        double scaled = (phase - Math.floor(phase)) * palette.length; int segment = (int) Math.floor(scaled);
        double t = scaled - segment; t = (1.0 - Math.cos(Math.PI * t)) * 0.5;
        return lerp(palette[segment], palette[(segment + 1) % palette.length], t);
    }
    private static int lerp(int a, int b, double t) {
        int r = (int) Math.round(((a >> 16) & 255) + (((b >> 16) & 255) - ((a >> 16) & 255)) * t);
        int g = (int) Math.round(((a >> 8) & 255) + (((b >> 8) & 255) - ((a >> 8) & 255)) * t);
        int bl = (int) Math.round((a & 255) + ((b & 255) - (a & 255)) * t); return r << 16 | g << 8 | bl;
    }
    private static FormattedCharSequence sequence(String text, Style style) {
        return sink -> StringDecomposer.iterateFormatted(text, style, sink);
    }
    private record Glyph(int index, Style style, int codePoint) {}
    /**
     * Splits text into words as it is fed, one character at a time without allocating, and asks the
     * nick table whether each word's lowercase hash and length may belong to a nick.
     */
    private static final class NameMatcher {
        private final NickStyles.Table table;
        private int hash; private int length; private boolean candidate = true; private boolean found;
        private NameMatcher(NickStyles.Table table) { this.table = table; }
        private void accept(int codePoint) {
            if (!NickStyles.isWordChar(codePoint)) { end(); return; }
            int c = NickStyles.nickChar(codePoint);
            if (c < 0 || ++length > NickStyles.MAX_NICK_LENGTH) candidate = false; else hash = 31 * hash + c;
        }
        private void end() {
            if (length > 0 && candidate && table.mightContain(hash, length)) found = true;
            hash = 0; length = 0; candidate = true;
        }
    }
    private static final class Scan implements net.minecraft.util.FormattedCharSink {
        private static final String PREFIX = "[IQ]";
        private final NameMatcher names = new NameMatcher(table()); private boolean hasSupporterPrefix;
        private int length; private int prefixMatched;
        @Override public boolean accept(int index, Style style, int codePoint) {
            names.accept(codePoint);
            if (length < PREFIX.length() && prefixMatched == length && codePoint == PREFIX.charAt(length)) prefixMatched++;
            length++;
            hasSupporterPrefix |= SUPPORTER_PREFIX_MARKER.equals(style.getInsertion()); return true;
        }
        private boolean startsWithPrefix() { return prefixMatched == PREFIX.length(); }
    }
}
