package net.iqaddons.mod.gametest;

import net.iqaddons.mod.render.text.AnimatedBrandingText;
import net.iqaddons.mod.render.text.NickStyles;

import java.util.List;

/** Plain JVM checks for remote nick colors: parsing, validation and whole-word matching. */
public final class NickStylesTest {
    public static void main(String[] args) {
        NickStyles.Table parsed = NickStyles.parse("""
                {"nicks": {
                  "Fulano": {"color": "#00FF00"},
                  "Wave_1": {"palette": ["#000000", "#FFFFFF"], "cycle": 1000},
                  "bad nick": {"color": "#000000"},
                  "BadColor": {"color": "red"},
                  "BadCycle": {"palette": ["#000000", "#FFFFFF"], "cycle": 5},
                  "TooLongNickname123": {"color": "#000000"},
                  "NotObject": "#000000"
                }, "etag": "\\"abc\\""}
                """);
        check(parsed.size() == 2, "only the 2 valid entries are kept, got " + parsed.size());
        expectFailure(() -> NickStyles.parse("{\"other\": {}}"), "document without nicks rejected");
        expectFailure(() -> NickStyles.parse("{ broken"), "broken JSON rejected");

        NickStyles.install(parsed);
        try {
            List<AnimatedBrandingText.NickRun> runs = AnimatedBrandingText.nickRuns("Hi FULANO! fulanox Fulano_ wave_1", 0L);
            check(runs.size() >= 4, "runs " + runs);
            check(runs.get(0).color() == null && runs.get(0).text().equals("Hi "), "prefix untouched " + runs);
            check(runs.get(1).text().equals("FULANO") && Integer.valueOf(0x00FF00).equals(runs.get(1).color()), "nick matched case-insensitively " + runs);
            check(runs.get(2).color() == null && runs.get(2).text().equals("! fulanox Fulano_ "), "partial words untouched " + runs);
            List<AnimatedBrandingText.NickRun> wave = runs.subList(3, runs.size());
            check(wave.stream().allMatch(run -> run.color() != null), "palette nick fully colored " + runs);
            check(wave.stream().map(AnimatedBrandingText.NickRun::text).reduce("", String::concat).equals("wave_1"), "palette nick text intact " + runs);
            check(wave.stream().map(AnimatedBrandingText.NickRun::color).distinct().count() > 1, "palette nick animates per glyph " + runs);

            check(AnimatedBrandingText.containsNick("§aFulano§r joined"), "legacy codes skipped in raw pre-check");
            check(!AnimatedBrandingText.containsNick("DarkJota"), "remote list replaces built-in nicks");
            check(!AnimatedBrandingText.containsNick("Fulanos Fulan"), "no whole-word nick");

            NickStyles.install(NickStyles.defaults());
            check(AnimatedBrandingText.containsNick("hi darkerjota"), "built-in default nick");
            check(AnimatedBrandingText.nickRuns("DarkJota", 0L).getFirst().color() != null, "built-in default colored");

            StringBuilder big = new StringBuilder("{\"nicks\":{");
            for (int i = 0; i < 6_000; i++) big.append(i == 0 ? "" : ",").append("\"n").append(i).append("\":{\"color\":\"#123456\"}");
            NickStyles.Table capped = NickStyles.parse(big.append("}}").toString());
            check(capped.size() == NickStyles.MAX_NICKS, "list capped at " + NickStyles.MAX_NICKS + ", got " + capped.size());
            NickStyles.install(capped);
            check(AnimatedBrandingText.containsNick("gg n4999 ez") && !AnimatedBrandingText.containsNick("gg n5000 ez"), "large table lookup");
        } finally {
            NickStyles.install(NickStyles.defaults());
        }
        rewards();
        // Regression: INSTANCE was built before the static URIs, so both fetches failed with "uri must be non-null".
        var uris = net.iqaddons.mod.manager.NickColorManager.sourceUris();
        check(uris.size() == 2 && uris.stream().allMatch(java.util.Objects::nonNull), "nick and reward URIs set, got " + uris);
        check(uris.get(0).toString().equals("https://license.kuudra.net/api/v1/nicks"), "nicks URI");
        check(uris.get(1).toString().endsWith("/rewards"), "rewards URI " + uris.get(1));
        System.out.println("NickStylesTest passed");
    }

    /** Runs rewards: icon parsing, merge precedence and the record icon before names. */
    private static void rewards() {
        NickStyles.Table rewards = NickStyles.parse("""
                {"nicks": {
                  "Fulano": {"palette": ["#FFE259", "#FFA751"], "cycle": 2500, "icon": "⚡", "category": "daily"},
                  "Ciclano": {"palette": ["#FFD700", "#FF8C00", "#FF4E50"], "cycle": 3000, "icon": "♛", "category": "lifetime"},
                  "Beltrano": {"palette": ["#4FACFE", "#00F2FE"], "cycle": 2500, "icon": "✦", "category": "weekly"},
                  "Monthly1": {"palette": ["#F78CA0", "#B58CFF"], "cycle": 2500, "icon": "✪", "category": "monthly"},
                  "BadIcon": {"palette": ["#000000"], "cycle": 2500, "icon": "§cX", "category": "daily"},
                  "LongIcon": {"palette": ["#000000"], "cycle": 2500, "icon": "abc", "category": "daily"},
                  "NoCategory": {"color": "#123456", "icon": "⚡"},
                  "Other": {"color": "#123456", "icon": "⚡", "category": "yearly", "iconColor": "#00FF00"}
                }}
                """);
        check(rewards.size() == 8, "every reward entry kept, got " + rewards.size());
        check(rewards.hasIcons(), "rewards have icons");
        NickStyles.NickStyle fulano = rewards.get("fulano");
        check(fulano != null && "⚡".equals(fulano.icon()) && fulano.iconColor() == 0x2ECC71, "daily icon green");
        check("Current Daily WR holder (IQ)".equals(fulano.hover()), "daily hover");
        check("Current Lifetime WR holder (IQ)".equals(rewards.get("ciclano").hover()) && rewards.get("nocategory").hover() == null && rewards.get("other").hover() == null, "hover only for known categories");
        check(fulano.cycleMillis() == 2500 && fulano.palette().length == 2 && fulano.palette()[0] == 0xFFE259, "daily palette");
        check(rewards.get("CICLANO").iconColor() == 0x3C00FF && "♛".equals(rewards.get("Ciclano").icon()), "lifetime icon purple");
        check(rewards.get("beltrano").iconColor() == 0xA54CAE, "weekly icon purple");
        check(rewards.get("monthly1").iconColor() == 0x003AFF && "✪".equals(rewards.get("monthly1").icon()), "monthly icon blue");
        check(rewards.get("badicon") != null && rewards.get("badicon").icon() == null, "formatting-code icon dropped, colors kept");
        check(rewards.get("longicon").icon() == null, "word-character icon dropped");
        check("⚡".equals(rewards.get("nocategory").icon()) && rewards.get("nocategory").iconColor() == -1, "no category keeps the text color");
        check(rewards.get("other").iconColor() == 0x00FF00, "unknown category falls back to iconColor");
        check(rewards.get("nobody") == null && rewards.get("bad nick") == null && rewards.get("") == null, "missing lookups");

        NickStyles.Table manual = NickStyles.parse("""
                {"nicks": {"Fulano": {"color": "#00FF00"}, "Solo": {"color": "#0000FF"}}}
                """);
        check(!manual.hasIcons(), "manual list has no icons");
        NickStyles.Table merged = NickStyles.merge(manual, rewards);
        check(merged.size() == 9, "merged = union, got " + merged.size());
        check(merged.get("fulano").palette()[0] == 0xFFE259 && "⚡".equals(merged.get("fulano").icon()), "reward wins over manual list");
        check(merged.get("solo").palette()[0] == 0x0000FF && merged.get("solo").icon() == null, "manual-only nick kept");
        check(NickStyles.merge(manual, null) == manual && NickStyles.merge(manual, NickStyles.parse("{\"nicks\":{}}")) == manual,
                "no rewards keeps the manual table");
        NickStyles.Table empty = NickStyles.parse("{\"nicks\":{}}");
        check(NickStyles.merge(empty, rewards).size() == rewards.size(), "rewards alone");

        // Record icon before names, on whole components.
        net.minecraft.network.chat.Component plain = net.minecraft.network.chat.Component.literal("Party > Fulano: hi solo and fulanox");
        net.minecraft.network.chat.Component decorated = net.iqaddons.mod.render.text.RecordIcons.decorate(plain, merged);
        check(decorated.getString().equals("Party > \uE010\uE0F0\uE014 Fulano: hi solo and fulanox"), "icon before the nick, got " + decorated.getString());
        check(net.iqaddons.mod.render.text.RecordIcons.decorate(decorated, merged).getString().equals(decorated.getString()), "decorating twice is a no-op");
        // Only the glyph uses the icon font: the space after it (and the name) must not inherit it, or it draws as a box.
        for (net.minecraft.network.chat.Component c : java.util.List.of(decorated,
                net.iqaddons.mod.render.text.RecordIcons.mark(merged.get("fulano"), net.minecraft.network.chat.Style.EMPTY))) {
            c.visit((style, text) -> {
                boolean iconFont = style.getFont() instanceof net.minecraft.network.chat.FontDescription.Resource r
                        && r.id().equals(net.iqaddons.mod.IQConstants.IQ_FONT_IDENTIFIER);
                check(iconFont == (text.equals("") || text.equals("")), "icon font only on the glyph, got '" + text + "' iconFont=" + iconFont);
                return java.util.Optional.empty();
            }, net.minecraft.network.chat.Style.EMPTY);
        }
        check(net.iqaddons.mod.render.text.RecordIcons.decorate(plain, manual) == plain, "no icons: same instance");
        net.minecraft.network.chat.Component untouched = net.minecraft.network.chat.Component.literal("nobody here");
        check(net.iqaddons.mod.render.text.RecordIcons.decorate(untouched, merged) == untouched, "no match: same instance");
        int[] iconColor = {-2};
        int[] nameColor = {-2};
        decorated.visit((style, text) -> {
            if (text.equals("\uE010") && style.getColor() != null) iconColor[0] = style.getColor().getValue();
            if (text.startsWith("Fulano") && style.getColor() != null) nameColor[0] = style.getColor().getValue();
            return java.util.Optional.empty();
        }, net.minecraft.network.chat.Style.EMPTY);
        check(iconColor[0] == 0x2ECC71, "bolt glyph tinted with the daily color, got " + Integer.toHexString(iconColor[0]));
        check(nameColor[0] == -2, "name keeps its own (uncolored) style");

        // Legacy codes and split components: "[MVP+] " + "Cicl" "ano" with a hover on the name.
        net.minecraft.network.chat.HoverEvent hover = new net.minecraft.network.chat.HoverEvent.ShowText(net.minecraft.network.chat.Component.literal("profile"));
        net.minecraft.network.chat.Component split = net.minecraft.network.chat.Component.literal("§b[MVP§c+§b] ")
                .append(net.minecraft.network.chat.Component.literal("Cicl").withStyle(s -> s.withHoverEvent(hover)))
                .append(net.minecraft.network.chat.Component.literal("ano§7: gg"));
        net.minecraft.network.chat.Component splitDecorated = net.iqaddons.mod.render.text.RecordIcons.decorate(split, merged);
        check(splitDecorated.getString().equals("[MVP+] \uE013\uE0F0\uE014 Ciclano: gg"), "legacy codes resolved, icon before split name, got " + splitDecorated.getString());
        boolean[] iconHover = {false};
        boolean[] nameHover = {false};
        splitDecorated.visit((style, text) -> {
            if (text.equals("\uE013") && style.getHoverEvent() instanceof net.minecraft.network.chat.HoverEvent.ShowText st
                    && st.value().getString().equals("Current Lifetime WR holder (IQ)")) iconHover[0] = true;
            if (text.equals("Cicl") && style.getHoverEvent() == hover) nameHover[0] = true;
            return java.util.Optional.empty();
        }, net.minecraft.network.chat.Style.EMPTY);
        check(iconHover[0], "icon shows the WR holder tooltip");
        check(nameHover[0], "name keeps its own hover");

        // Picture glyph per known category; unknown category falls back to the text icon (still with a space).
        check("".equals(rewards.get("fulano").glyph()) && "".equals(rewards.get("ciclano").glyph())
                && "".equals(rewards.get("beltrano").glyph()) && "".equals(rewards.get("monthly1").glyph()), "category glyphs");
        check(rewards.get("nocategory").glyph() == null && "⚡".equals(rewards.get("nocategory").mark()), "no category: text icon");
        check(net.iqaddons.mod.render.text.RecordIcons.decorate(net.minecraft.network.chat.Component.literal("NoCategory: hi"), rewards)
                .getString().equals("⚡ NoCategory: hi"), "text icon also gets the space");

        // Badges: picture glyph by id, hover from the plain label, color from the server.
        NickStyles.Table badges = NickStyles.parse("""
                {"nicks": {
                  "Hunter": {"palette": ["#FFD400", "#FFF1A6"], "cycle": 2500, "icon": "🐞", "iconColor": "#FFD400", "badge": "bughunter", "label": "Bug Hunter"},
                  "Fake": {"palette": ["#FFD400"], "icon": "🐞", "badge": "bughunter", "label": "§cStaff\\nClick"},
                  "Custom": {"palette": ["#00FF00"], "icon": "✦", "iconColor": "#00FF00", "badge": "helper", "label": "Helper"}
                }}""");
        check("\uE020\uE0F0\uE021".equals(badges.get("hunter").glyph()) && badges.get("hunter").iconColor() == 0xFFD400
                && "Bug Hunter (IQ)".equals(badges.get("hunter").hover()), "bug hunter badge");
        check(badges.get("fake").hover() == null && badges.get("fake").iconColor() == -1, "badge label with codes: no hover; no color: untinted");
        check(badges.get("custom").glyph() == null && "✦".equals(badges.get("custom").mark()) && "Helper (IQ)".equals(badges.get("custom").hover()), "badge without picture: text icon");

        senderPositionOnly();
    }

    /** Holders named like chat words ("Party", "From") only get an icon in a player-name position. */
    private static void senderPositionOnly() {
        NickStyles.Table table = NickStyles.parse("""
                {"nicks": {
                  "Party": {"palette": ["#FFE259", "#FFA751"], "cycle": 2500, "icon": "⚡", "category": "daily"},
                  "From": {"palette": ["#FFD700", "#FF8C00"], "cycle": 3000, "icon": "♛", "category": "lifetime"},
                  "Guild": {"palette": ["#4FACFE", "#00F2FE"], "cycle": 2500, "icon": "✦", "category": "weekly"},
                  "Foo": {"palette": ["#F78CA0", "#B58CFF"], "cycle": 2500, "icon": "✪", "category": "monthly"}
                }}
                """);
        String[][] cases = {
                // message, expected after decorate
                {"Party > [MVP+] Bar: hi Party", "Party > [MVP+] Bar: hi Party"},
                {"Party > [MVP+] Foo: hi Party", "Party > [MVP+] \uE012\uE0F0\uE014 Foo: hi Party"},
                {"From Foo: hi", "From \uE012\uE0F0\uE014 Foo: hi"},
                {"From [VIP] Bar: party with From and Foo", "From [VIP] Bar: party with From and Foo"},
                {"To Bar: Foo", "To Bar: Foo"},
                {"Guild > [MVP++] Foo [Officer]: gg", "Guild > [MVP++] \uE012\uE0F0\uE014 Foo [Officer]: gg"},
                {"Guild > Bar [Party]: Guild", "Guild > Bar [Party]: Guild"},
                {"[312] ♲ [MVP+] Party: hi", "[312] ♲ [MVP+] \uE010\uE0F0\uE014 Party: hi"},
                {"Party: hello", "\uE010\uE0F0\uE014 Party: hello"},
                {"Foo joined the party.", "Foo joined the party."},
                {"You have Foo now: ok", "You have Foo now: ok"},
                {"Party Finder > Foo joined the group! (Combat Level 50)", "Party Finder > Foo joined the group! (Combat Level 50)"},
                {"[MVP+ Foo: broken bracket", "[MVP+ Foo: broken bracket"},
        };
        for (String[] c : cases) {
            net.minecraft.network.chat.Component in = net.minecraft.network.chat.Component.literal(c[0]);
            net.minecraft.network.chat.Component out = net.iqaddons.mod.render.text.RecordIcons.decorate(in, table);
            check(out.getString().equals(c[1]), "'" + c[0] + "' -> '" + c[1] + "', got '" + out.getString() + "'");
            if (c[0].equals(c[1])) check(out == in, "untouched line keeps its instance: " + c[0]);
        }
        // A translatable line with no sender icon is returned as the same instance (structure kept for other mods).
        net.minecraft.network.chat.Component translatable = net.minecraft.network.chat.Component.translatable("chat.type.text", "Party", "Foo");
        check(net.iqaddons.mod.render.text.RecordIcons.decorate(translatable, table) == translatable,
                "translatable without a sender icon is untouched");

    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void expectFailure(Runnable action, String message) {
        try {
            action.run();
        } catch (RuntimeException expected) {
            return;
        }
        throw new AssertionError(message);
    }
}
