package net.iqaddons.mod.gametest;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.iqaddons.mod.render.text.AnimatedBrandingText;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import java.util.ArrayList;
import java.util.List;

public final class AnimatedBrandingTextTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        net.iqaddons.mod.render.text.NickStyles.install(net.iqaddons.mod.render.text.NickStyles.defaults());
        Style original = Style.EMPTY.withBold(true).withItalic(true).withInsertion("metadata");
        List<Glyph> transformed = capture(AnimatedBrandingText.transform(sequence("Hi DarkJota! darkerjotaX DarkerJota.", original), 0L, true));
        colored(transformed, 3, 8, true); colored(transformed, 13, 11, false); colored(transformed, 25, 10, true);
        Style styled = transformed.get(3).style();
        if (!styled.isBold() || !styled.isItalic() || !"metadata".equals(styled.getInsertion())) throw new AssertionError("Style metadata lost");
        if (capture(AnimatedBrandingText.transform(sequence("DarkJota", original), 600L, true)).getFirst().color() == transformed.get(3).color()) throw new AssertionError("Wave did not animate");
        var prefix = AnimatedBrandingText.supporterPrefix().getVisualOrderText();
        if (capture(AnimatedBrandingText.transform(prefix, 0L, true)).getFirst().color() == capture(AnimatedBrandingText.transform(prefix, 0L, false)).getFirst().color()) throw new AssertionError("Prefix not Supporter-only");
        if (capture(AnimatedBrandingText.transform(sequence("[IQ] hello", Style.EMPTY), 0L, true)).getFirst().color() != -1) throw new AssertionError("Unmarked prefix recolored");
        List<Glyph> legacy = capture(AnimatedBrandingText.transform("§cDarkJota", 0L, true));
        if (legacy.size() != 8 || legacy.stream().anyMatch(g -> g.codePoint() == '§')) throw new AssertionError("Legacy formatting was rendered as text");
        List<Glyph> legacyPrefix = capture(AnimatedBrandingText.transform("§d§l[IQ] §r§fLegacy command", 0L, true));
        if (legacyPrefix.get(0).color() == legacyPrefix.get(1).color()) throw new AssertionError("Legacy Supporter prefix did not receive the chroma wave");
        List<Glyph> legacyPrefixDisabled = capture(AnimatedBrandingText.transform("§d§l[IQ] §r§fLegacy command", 0L, false));
        if (legacyPrefixDisabled.get(0).color() != legacyPrefixDisabled.get(1).color()) throw new AssertionError("Legacy prefix animated outside Supporter mode");
        List<Glyph> commandComponentPrefix = capture(AnimatedBrandingText.transform(
                Component.literal("§d§l[IQ] §r§fCommand feedback").getVisualOrderText(), 0L, true));
        if (commandComponentPrefix.get(0).color() == commandComponentPrefix.get(1).color()) throw new AssertionError("Command component prefix did not receive the chroma wave");
        List<Glyph> scopedPrefix = capture(AnimatedBrandingText.transform(
                AnimatedBrandingText.supporterPrefix()
                        .append(Component.literal("Message body").withStyle(style -> style.withColor(0x55FF55)))
                        .getVisualOrderText(), 0L, true));
        if (scopedPrefix.get(5).color() != 0x55FF55) throw new AssertionError("Supporter prefix animation leaked into the message body");
        String emojiText = "😀 DarkerJota";
        String joined = AnimatedBrandingText.nickRuns(emojiText, 0L).stream().map(AnimatedBrandingText.NickRun::text).reduce("", String::concat);
        if (!emojiText.equals(joined)) throw new AssertionError("NanoVG runs corrupted supplementary Unicode");
        context.setScreen(() -> null);
    }
    private static FormattedCharSequence sequence(String text, Style style) { return sink -> { int[] i={0}; return text.codePoints().allMatch(cp -> sink.accept(i[0]++, style, cp)); }; }
    private static List<Glyph> capture(FormattedCharSequence sequence) { List<Glyph> out=new ArrayList<>(); sequence.accept((i,s,cp)->{out.add(new Glyph(cp,s)); return true;}); return out; }
    private static void colored(List<Glyph> glyphs, int start, int length, boolean expected) { for(int i=start;i<start+length;i++) if((glyphs.get(i).color()!=-1)!=expected) throw new AssertionError("Unexpected color state at "+i); }
    private record Glyph(int codePoint, Style style) { int color(){return style.getColor()==null?-1:style.getColor().getValue();} }
}
