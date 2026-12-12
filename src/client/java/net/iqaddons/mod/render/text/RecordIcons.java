package net.iqaddons.mod.render.text;

import net.iqaddons.mod.IQConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.util.StringDecomposer;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Puts the record mark of a nick ({@link NickStyles.NickStyle#mark()}) and a space right before the
 * sender's name in chat lines, as in "⚡ DarkJota: hi". Only chat: the tab list never gets a mark
 * (the animated nick colors still show everywhere).
 *
 * The mark is the category's picture glyph (font iq:default) drawn in its own colors, or the text
 * icon when the category is unknown. Only the sender is decorated, never a matching word elsewhere:
 * the name right before the first ':' (after an optional channel prefix such as "Party > " or
 * "From ", rank brackets and symbols), as in "Party > [MVP+] Name: hi" or
 * "Guild > Name [Officer]: hi". A message without such a name is returned as the same instance, so
 * translatable and styled components that get no mark reach other mods untouched.
 *
 * This works on whole components, never inside the font renderer: a glyph added while drawing
 * would not be counted by the width the game measured beforehand. The animated nick colors still
 * come from {@link AnimatedBrandingText}; the mark is not a word character, so the name next to it
 * is matched exactly as before.
 */
public final class RecordIcons {
    /** The sender must end at a ':' this close to the start of the line. */
    private static final int MAX_SENDER_PREFIX = 128;
    /** Chat channel prefixes before the sender (Hypixel); the words in them are never the sender. */
    private static final String[] CHANNEL_PREFIXES = {"Party > ", "Guild > ", "Officer > ", "Co-op > ", "From ", "To "};
    private static final FontDescription ICON_FONT = new FontDescription.Resource(IQConstants.IQ_FONT_IDENTIFIER);

    private RecordIcons() {}

    /** Chat line with the current table: mark before the sender's name; the same instance when nothing changes. */
    public static Component decorate(Component message) {
        return decorate(message, NickStyles.current());
    }

    /**
     * Returns the chat line {@code message} with the sender's name prefixed by its mark and a space,
     * or the same instance when the line has no sender with a mark. A name already preceded by its
     * mark is left alone, so decorating twice is harmless.
     */
    public static Component decorate(Component message, NickStyles.Table table) {
        if (message == null || table == null || !table.hasIcons()) return message;
        List<Glyph> glyphs = glyphs(message);
        int[] cps = codePoints(glyphs);
        int[] span = senderSpan(cps);
        if (span == null) return message;
        NickStyles.NickStyle style = lookup(table, cps, span[0], span[1] - span[0]);
        if (style == null || precededBy(cps, span[0], style.mark() + " ")) return message;
        return rebuild(glyphs, span[0], style);
    }

    /**
     * The mark of {@code icon} followed by a space, for a name drawn in {@code base}: the picture
     * glyph tinted with the icon color (its shine stays white) with formatting that would distort it
     * removed, or the text icon in its icon color; the mark carries the "Current Daily WR holder (IQ)" tooltip.
     */
    public static MutableComponent mark(NickStyles.NickStyle icon, Style base) {
        MutableComponent mark;
        if (icon.glyph() != null) {
            Style glyphStyle = base.withFont(ICON_FONT)
                    .withBold(false).withItalic(false).withObfuscated(false).withUnderlined(false).withStrikethrough(false);
            String glyph = icon.glyph();
            int first = glyph.offsetByCodePoints(0, 1);
            // The shine has no shadow: its shadow would darken the base glyph under it.
            int tint = icon.iconColor() >= 0 ? icon.iconColor() : 0xFFFFFF;
            mark = Component.empty()
                    .append(Component.literal(glyph.substring(0, first)).setStyle(withHover(glyphStyle.withColor(tint), icon)))
                    .append(Component.literal(glyph.substring(first)).setStyle(withHover(glyphStyle.withColor(0xFFFFFF).withShadowColor(0), icon)));
        } else {
            Style markStyle = icon.iconColor() >= 0 ? base.withColor(icon.iconColor()) : base;
            mark = Component.literal(icon.mark()).setStyle(withHover(markStyle, icon));
        }
        // Siblings, not parent and child: a child inherits the unset parts of its parent's style, so a space
        // appended to the glyph would take the icon font (which has no space) and draw as a box.
        return Component.empty()
                .append(mark)
                .append(Component.literal(" ").setStyle(base.withHoverEvent(null)));
    }

    /**
     * [start, end) of the sender's name in a chat line, or null when the line has none: optional
     * channel prefix, then any symbols and [bracket] groups, then one word, then an optional
     * " [bracket]" group and the ':' that is the first ':' of the line.
     */
    static int[] senderSpan(int[] cps) {
        int colon = -1;
        for (int i = 0; i < cps.length && i <= MAX_SENDER_PREFIX; i++) {
            if (cps[i] == ':') { colon = i; break; }
        }
        if (colon < 0) return null;
        int i = 0;
        for (String prefix : CHANNEL_PREFIXES) {
            if (startsWith(cps, prefix)) { i = prefix.length(); break; }
        }
        while (i < colon && !NickStyles.isWordChar(cps[i])) {
            if (cps[i] == '[') {
                int close = indexOf(cps, ']', i + 1, colon);
                if (close < 0) return null;
                i = close + 1;
            } else {
                i++;
            }
        }
        int start = i;
        while (i < colon && NickStyles.isWordChar(cps[i])) i++;
        int end = i;
        if (end == start) return null;
        if (i + 1 < colon && cps[i] == ' ' && cps[i + 1] == '[') {
            int close = indexOf(cps, ']', i + 2, colon);
            if (close < 0) return null;
            i = close + 1;
        }
        return i == colon ? new int[]{start, end} : null;
    }

    private static NickStyles.NickStyle lookup(NickStyles.Table table, int[] cps, int start, int length) {
        if (length > NickStyles.MAX_NICK_LENGTH) return null;
        int hash = 0;
        for (int i = start; i < start + length; i++) {
            int c = NickStyles.nickChar(cps[i]);
            if (c < 0) return null;
            hash = 31 * hash + c;
        }
        NickStyles.NickStyle style = table.find(cps, start, length, hash);
        return style != null && style.icon() != null ? style : null;
    }

    private static boolean startsWith(int[] cps, String prefix) {
        if (cps.length < prefix.length()) return false;
        for (int i = 0; i < prefix.length(); i++) if (cps[i] != prefix.charAt(i)) return false;
        return true;
    }

    private static int indexOf(int[] cps, int cp, int from, int to) {
        for (int i = from; i < to; i++) if (cps[i] == cp) return i;
        return -1;
    }

    private static List<Glyph> glyphs(Component message) {
        List<Glyph> glyphs = new ArrayList<>();
        message.visit((style, text) -> {
            StringDecomposer.iterateFormatted(text, style, (index, glyphStyle, codePoint) -> {
                glyphs.add(new Glyph(glyphStyle, codePoint));
                return true;
            });
            return Optional.empty();
        }, Style.EMPTY);
        return glyphs;
    }

    private static int[] codePoints(List<Glyph> glyphs) {
        int[] cps = new int[glyphs.size()];
        for (int i = 0; i < cps.length; i++) cps[i] = glyphs.get(i).codePoint();
        return cps;
    }

    /** The glyphs as literals, with the mark and a space inserted before glyph {@code at} in the name's style. */
    private static Component rebuild(List<Glyph> glyphs, int at, NickStyles.NickStyle icon) {
        MutableComponent out = Component.empty();
        StringBuilder chunk = new StringBuilder();
        Style chunkStyle = null;
        for (int i = 0; i < glyphs.size(); i++) {
            Glyph glyph = glyphs.get(i);
            if (i == at) {
                flush(out, chunk, chunkStyle);
                chunkStyle = null;
                out.append(mark(icon, glyph.style()));
            }
            if (chunkStyle != null && !chunkStyle.equals(glyph.style())) {
                flush(out, chunk, chunkStyle);
            }
            chunkStyle = glyph.style();
            chunk.appendCodePoint(glyph.codePoint());
        }
        flush(out, chunk, chunkStyle);
        return out;
    }

    /** The mark's own tooltip ("Current Daily WR holder (IQ)") replaces any hover of the name it sits next to. */
    public static Style withHover(Style style, NickStyles.NickStyle icon) {
        if (icon.hover() == null) return style;
        return style.withHoverEvent(new net.minecraft.network.chat.HoverEvent.ShowText(Component.literal(icon.hover())));
    }

    private static boolean precededBy(int[] cps, int start, String mark) {
        int[] markCps = mark.codePoints().toArray();
        if (start < markCps.length) return false;
        for (int i = 0; i < markCps.length; i++) {
            if (cps[start - markCps.length + i] != markCps[i]) return false;
        }
        return true;
    }

    private static void flush(MutableComponent out, StringBuilder chunk, Style style) {
        if (chunk.isEmpty()) return;
        out.append(Component.literal(chunk.toString()).setStyle(style == null ? Style.EMPTY : style));
        chunk.setLength(0);
    }

    private record Glyph(Style style, int codePoint) {}
}
