package net.iqaddons.mod.gametest;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.iqaddons.mod.model.kuudra.KuudraPhase;
import net.iqaddons.mod.runs.LeaderboardView;
import net.iqaddons.mod.runs.RankColors;
import net.iqaddons.mod.runs.RecordAnnounce;
import net.iqaddons.mod.runs.RunHover;
import net.iqaddons.mod.runs.RunsFormat;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

/** Plain JVM checks for the run hover text and the leaderboard lines (config colors are stubbed). */
public final class RunHoverTest {
    private static final ZoneId UTC = ZoneId.of("UTC");
    private static final long ENDED = Instant.parse("2026-12-05T02:04:00Z").toEpochMilli();

    /** Plain stub: no color codes, so the stripped text is the exact layout. */
    private static final RunsFormat.Colors NONE = new RunsFormat.Colors() {
        public String overall(double s) { return ""; }
        public String phaseLabel(KuudraPhase p) { return ""; }
        public String phaseValue(double s, KuudraPhase p) { return ""; }
        public String supply(double s) { return ""; }
        public String fresh(double s) { return ""; }
    };

    /** Marker stub: shows which lookup colors which part. */
    private static final RunsFormat.Colors MARK = new RunsFormat.Colors() {
        public String overall(double s) { return "<O>"; }
        public String phaseLabel(KuudraPhase p) { return "<L>"; }
        public String phaseValue(double s, KuudraPhase p) { return "<V>"; }
        public String supply(double s) { return "<S>"; }
        public String fresh(double s) { return "<F>"; }
    };

    private static final String ENTRY = """
        {"rank":1,"runId":7,"officialMs":51320,"endedAt":%d,"status":"%s","test":%s,"verifiedBy":3,
         "party":[{"uuid":"a","name":"DarkJota"},{"uuid":"b","name":"ckac10"},{"uuid":"c","name":"mennytb"},{"uuid":"d","name":"PeHenrii"}],
         "phasesMs":{"SUPPLIES":19040,"BUILD":11030,"EATEN":2000,"STUN":2000,"DPS":5010,"SKIP":3010,"BOSS":8020},
         "supplies":[{"uuid":"b","name":"ckac10","atMs":14860},{"uuid":"a","name":"DarkJota","atMs":14360},
                     {"uuid":"c","name":"mennytb","atMs":15000},{"uuid":"d","name":"PeHenrii","atMs":16000},
                     {"uuid":"a","name":"DarkJota","atMs":17250},{"uuid":"b","name":"ckac10","atMs":18400}],
         "fresh":[{"uuid":"a","name":"DarkJota","atMs":25690,"buildProgress":50},
                  {"uuid":"b","name":"ckac10","atMs":26240,"buildProgress":60},
                  {"uuid":"c","name":"mennytb","atMs":10000,"buildProgress":70}]}
        """;

    private static JsonObject entry(String status, boolean test) {
        return JsonParser.parseString(String.format(ENTRY, ENDED, status, test)).getAsJsonObject();
    }

    public static void main(String[] args) {
        String expected = String.join("\n",
                "Infernal: 51.32s (verified by 3 players)",
                "Date: 12/05/2026 - 02:04",
                "",
                "Splits",
                "  Supplies: 19.04",
                "  Build: 11.03",
                "  Eaten: 2.00",
                "  Stun: 2.00",
                "  DPS: 5.01",
                "  Skip: 3.01",
                "  Boss: 8.02",
                "",
                "Supply Times (6/6)",
                "  DarkJota (1/6) 14.36s",
                "  ckac10 (2/6) 14.86s",
                "  mennytb (3/6) 15.00s",
                "  PeHenrii (4/6) 16.00s",
                "  DarkJota (5/6) 17.25s",
                "  ckac10 (6/6) 18.40s",
                "",
                "Fresh Times (3)",
                "  DarkJota - 6.65s",
                "  ckac10 - 7.20s",
                "  mennytb - 0.00s");
        RunHover.RunData run = RunHover.fromEntry(entry("VERIFIED", false));
        String plain = strip(RunHover.build(run, NONE, UTC).getString());
        check(plain.equals(expected), "hover layout, got:\n" + plain);

        String raw = RunHover.build(run, MARK, UTC).getString();
        for (String s : new String[]{
                "§aInfernal: <O>51.32s §7(verified by 3 players)",
                "§aDate: §f12/05/2026 - 02:04",
                "§b§lSplits§r", "  <L>Supplies§8: <V>19.04", "  <L>Boss§8: <V>8.02",
                "§b§lSupply Times §8(§a6§8/§a6§8)", "  §3DarkJota §8(§71§8/§76§8) <S>14.36s",
                "§b§lFresh Times §8(§e3§8)", "  §3DarkJota §8- <F>§l6.65s"}) {
            check(raw.contains(s), "hover colors contain '" + s + "'");
        }

        String unverified = strip(RunHover.build(RunHover.fromEntry(entry("UNVERIFIED", false)), NONE, UTC).getString());
        check(unverified.startsWith("Infernal: 51.32s (unverified)\n"), "unverified header");
        check(strip(RunHover.build(new RunHover.RunData(51320, ENDED, "VERIFIED", false, 1, List.of(), java.util.Map.of(),
                List.of(), List.of()), NONE, UTC).getString()).startsWith("Infernal: 51.32s (verified by 1 player)\n"), "singular");

        JsonObject bare = new JsonObject();
        bare.addProperty("status", "VERIFIED");
        bare.addProperty("officialMs", 50000);
        bare.addProperty("verifiedBy", 2);
        String emptyText = strip(RunHover.build(RunHover.fromEntry(bare), NONE, UTC).getString());
        check(emptyText.contains("Supply Times (0/6)\n  -\n"), "empty supplies");
        check(emptyText.endsWith("Fresh Times (0)\n  -"), "empty fresh");
        check(emptyText.contains("Date: --/--/---- - --:--"), "no date");
        check(emptyText.contains("  Supplies: -\n  Build: -"), "empty splits");

        // Server names are cleaned: no § codes, no line breaks, at most 16 chars.
        JsonObject dirty = entry("VERIFIED", false);
        dirty.getAsJsonArray("supplies").get(0).getAsJsonObject().addProperty("name", "§kEvil\nInjected§r");
        dirty.getAsJsonArray("fresh").get(0).getAsJsonObject().addProperty("name", "x".repeat(40));
        dirty.getAsJsonArray("party").get(0).getAsJsonObject().addProperty("name", " ");
        RunHover.RunData dirtyRun = RunHover.fromEntry(dirty);
        String dirtyRaw = RunHover.build(dirtyRun, NONE, UTC).getString();
        String dirtyText = strip(dirtyRaw);
        check(!dirtyRaw.contains("§k") &&!dirtyText.contains("Evil\n") && dirtyText.contains("  EvilInjected (2/6)"), "supply name cleaned, got:\n" + dirtyText);
        check(dirtyText.contains("  " + "x".repeat(16) + " - ") && !dirtyText.contains("x".repeat(17)), "fresh name cut to 16");
        check(dirtyRun.party().get(0).equals("Unknown"), "blank party name -> Unknown, got " + dirtyRun.party());

        JsonObject detail = JsonParser.parseString("""
            {"id":12,"test":true,"status":"VERIFIED","officialMs":50000,"endedAt":0,
             "submissions":[{"name":"A"},{"name":"B"}],
             "run":{"phasesMs":{"SUPPLIES":19040},"party":[{"name":"A"}],
                    "supplies":[{"name":"A","atMs":9000}],"fresh":[{"name":"A","atMs":24040,"buildProgress":5}]}}
            """).getAsJsonObject();
        String d = strip(RunHover.build(RunHover.fromDetail(detail), NONE, UTC).getString());
        check(d.startsWith("Infernal: 50.00s (verified by 2 players)\n"), "detail header");
        check(d.contains("  A (1/6) 9.00s") && d.contains("  A - 5.00s"), "detail supplies/fresh");
        RunHover.fromDetail(new JsonObject());
        RunHover.fromDetail(JsonParser.parseString("{\"run\":null,\"submissions\":[null,5],\"status\":null}").getAsJsonObject());

        JsonObject body = new JsonObject();
        com.google.gson.JsonArray entries = new com.google.gson.JsonArray();
        entries.add(entry("VERIFIED", false));
        entries.add(entry("VERIFIED", true));
        body.add("entries", entries);
        List<Component> lines = LeaderboardView.lines("weekly", body, MARK, UTC);
        check(lines.size() == 16, "separator + header + 10 rows + blank + reset line + buttons + separator, got " + lines.size());
        check(lines.get(0).getString().equals(LeaderboardView.SEPARATOR) && lines.get(15).getString().equals(LeaderboardView.SEPARATOR), "separator first and last line");
        check(strip(lines.get(4).getString()).equals("3 - N/A"), "empty rank shows N/A");
        check(strip(lines.get(11).getString()).equals("10 - N/A"), "rank 10 N/A");
        check(lines.get(12).getString().isEmpty(), "blank line before buttons");
        check(strip(lines.get(1).getString()).equals("[IQ] Infernal Kuudra WR Leaderboard"), "title");
        check(strip(lines.get(2).getString()).equals("1 - 51.32s (DarkJota, ckac10, mennytb, PeHenrii)"), "row text");
        check(strip(lines.get(3).getString()).equals("1 - 51.32s TEST (DarkJota, ckac10, mennytb, PeHenrii)"), "test row text");
        check(lines.get(2).getString().contains("<O>51.32s"), "row time color");
        check(lines.get(3).getString().contains("<O>51.32s §dTEST"), "TEST tag colored");
        check(lines.get(2).getStyle().getHoverEvent() instanceof HoverEvent.ShowText st
                && strip(st.value().getString()).equals(strip(RunHover.build(run, MARK, UTC).getString())), "row hover = run hover");
        check(lines.get(13).getString().equals("§e(Resets every Monday at 00:00 UTC-4)"), "weekly reset line: " + lines.get(13).getString());
        Component buttons = lines.get(14);
        check(strip(buttons.getString()).equals("[Daily] [Weekly] [Monthly] [Lifetime] | [Completions] [Stats]"), "buttons text: " + strip(buttons.getString()));
        check(buttons.getString().equals("§7[Daily] §a[Weekly] §7[Monthly] §7[Lifetime] §8| §7[Completions] §7[Stats]"), "selected green: " + buttons.getString());
        List<Component> parts = buttons.getSiblings().stream().filter(c -> !c.getString().equals(" ") && !c.getString().equals(" §8| ")).toList();
        String[] cmds = {"/iq lb daily", "/iq lb weekly", "/iq lb monthly", "/iq lb lifetime", "/iq lb completions weekly", "/iq lb stats"};
        check(parts.size() == 6, "6 buttons");
        for (int i = 0; i < 6; i++) {
            check(parts.get(i).getStyle().getClickEvent() instanceof ClickEvent.RunCommand rc && rc.command().equals(cmds[i]),
                    "click " + cmds[i]);
        }

        // Completions view
        JsonObject cbody = com.google.gson.JsonParser.parseString(
                "{\"entries\":[{\"rank\":1,\"uuid\":\"a\",\"name\":\"Carl\",\"count\":38},{\"rank\":2,\"uuid\":\"b\",\"name\":\"Ana\",\"count\":1}]}").getAsJsonObject();
        List<Component> cl = LeaderboardView.completionLines("weekly", cbody);
        check(cl.size() == 16, "completions size " + cl.size());
        check(strip(cl.get(1).getString()).equals("[IQ] Most Infernal Completions"), "completions title");
        check(strip(cl.get(2).getString()).equals("1 - Carl (38 runs)"), "completions row: " + strip(cl.get(2).getString()));
        check(strip(cl.get(3).getString()).equals("2 - Ana (1 run)"), "completions row singular");
        check(strip(cl.get(4).getString()).equals("3 - N/A"), "completions empty row");
        check(strip(cl.get(14).getString()).equals("[Daily] [Weekly] [Monthly] | [Fastest] [Stats]"), "completions buttons: " + strip(cl.get(14).getString()));

        // Stats view
        JsonObject sbody = com.google.gson.JsonParser.parseString("{\"minRuns\":20,\"rows\":[{\"rank\":1,\"uuid\":\"a\",\"name\":\"Carl\",\"value\":61204,\"n\":412},"
                + "{\"rank\":2,\"uuid\":\"b\",\"name\":\"Ana\",\"value\":62000.5,\"n\":1}]}").getAsJsonObject();
        var runStat = net.iqaddons.mod.runs.StatsView.byWord("runtime");
        List<Component> sl = net.iqaddons.mod.runs.StatsView.lines(runStat, sbody);
        check(sl.size() == 17, "stats size " + sl.size());
        check(strip(sl.get(1).getString()).equals("[IQ] Stats Leaderboard - Avg Run Time"), "stats title: " + strip(sl.get(1).getString()));
        check(strip(sl.get(2).getString()).equals("1 - Carl 61.20s (412 runs)"), "stats row: " + strip(sl.get(2).getString()));
        check(strip(sl.get(3).getString()).equals("2 - Ana 62.00s (1 run)"), "stats row 2: " + strip(sl.get(3).getString()));
        check(strip(sl.get(4).getString()).equals("3 - N/A"), "stats empty row");
        check(strip(sl.get(13).getString()).equals("(All time, ranked after 20 runs)"), "stats note: " + strip(sl.get(13).getString()));
        check(strip(sl.get(14).getString()).equals("[Run Time] [Pull Time] [Supply] [Placement]"), "stats buttons 1: " + strip(sl.get(14).getString()));
        check(strip(sl.get(15).getString()).equals("[Per Day] [Top 10] [Streak] | [Fastest]"), "stats buttons 2: " + strip(sl.get(15).getString()));
        check(sl.get(14).getString().startsWith("§a[Run Time]"), "selected stat green");
        JsonObject streakBody = com.google.gson.JsonParser.parseString("{\"minRuns\":20,\"rows\":[{\"rank\":1,\"uuid\":\"a\",\"name\":\"Carl\",\"value\":5,\"n\":2}]}").getAsJsonObject();
        List<Component> ss = net.iqaddons.mod.runs.StatsView.lines(net.iqaddons.mod.runs.StatsView.byWord("streak"), streakBody);
        check(strip(ss.get(2).getString()).equals("1 - Carl 5 days (now 2)"), "streak row: " + strip(ss.get(2).getString()));
        check(strip(ss.get(13).getString()).equals("(All time)"), "streak note");
        check(strip(net.iqaddons.mod.runs.StatsView.lines(net.iqaddons.mod.runs.StatsView.byWord("perday"), com.google.gson.JsonParser.parseString(
                "{\"rows\":[{\"rank\":1,\"name\":\"Carl\",\"value\":8.5,\"n\":412}]}").getAsJsonObject()).get(2).getString()).equals("1 - Carl 8.5 a day (412 runs)"), "perday row");

        // End-of-period results line
        JsonObject res = com.google.gson.JsonParser.parseString("{\"periodStart\":1,\"fastest\":[{\"place\":1,\"ms\":45120,\"points\":10,"
                + "\"members\":[{\"uuid\":\"u1\",\"name\":\"A\"},{\"uuid\":\"u2\",\"name\":\"B\"}]}],"
                + "\"completions\":[{\"place\":1,\"count\":38,\"points\":10,\"uuid\":\"u2\",\"name\":\"B\"}]}").getAsJsonObject();
        List<Component> rl = net.iqaddons.mod.runs.PeriodResults.lines(net.iqaddons.mod.runs.RecordAnnounce.Category.DAILY, res, "U2");
        check(rl.size() == 2, "results lines " + rl.size());
        check(strip(rl.get(0).getString()).equals("[IQ] The Daily is over! Fastest: A, B (45.12s), most runs: B (38)."), "results text: " + strip(rl.get(0).getString()));
        check(rl.get(0).getStyle().getHoverEvent() instanceof HoverEvent.ShowText rh && strip(rh.value().getString()).contains("1. 45.12s A, B +10"), "results hover");
        check(strip(rl.get(1).getString()).equals("[IQ] You made the top 10 and got +20 Power Ranking points, gg!"), "self line: " + strip(rl.get(1).getString()));
        check(net.iqaddons.mod.runs.PeriodResults.lines(net.iqaddons.mod.runs.RecordAnnounce.Category.DAILY,
                com.google.gson.JsonParser.parseString("{\"fastest\":[],\"completions\":[]}").getAsJsonObject(), "x").isEmpty(), "empty results");

        // /iq points and /iq style
        List<Component> pts = net.iqaddons.mod.runs.ProfileText.points(com.google.gson.JsonParser.parseString(
                "{\"name\":\"DarkJota\",\"rank\":3,\"points\":1230,\"wins\":4,\"top10\":12,\"bestMs\":45120,"
                        + "\"pointsByCategory\":{\"daily\":120,\"weekly\":410,\"monthly\":700}}").getAsJsonObject());
        check(strip(pts.get(1).getString()).equals("[IQ] Power Ranking - DarkJota"), "points title");
        check(strip(pts.get(2).getString()).equals("Rank #3 with 1,230 points"), "points rank: " + strip(pts.get(2).getString()));
        check(strip(pts.get(4).getString()).equals("Daily 120 - Weekly 410 - Monthly 700"), "points split");
        check(strip(pts.get(5).getString()).equals("Best run 45.12s"), "points best");
        // /iq profile
        List<Component> pf = net.iqaddons.mod.runs.ProfileText.profile(com.google.gson.JsonParser.parseString(
                "{\"uuid\":\"u-1\",\"name\":\"DarkJota\",\"firstRunAt\":1796476800000,\"rank\":3,\"points\":1230,\"bestMs\":45120,\"stats\":{\"minRuns\":20,\"totalRuns\":412,"
                        + "\"run\":{\"value\":61200,\"n\":412,\"rank\":4},\"pull\":{\"value\":4310,\"n\":37,\"rank\":null},\"supply\":null,"
                        + "\"place\":{\"value\":1620,\"n\":150,\"rank\":2},\"rpd\":{\"value\":8.5,\"n\":412,\"rank\":7},"
                        + "\"top10\":{\"value\":12,\"n\":12,\"rank\":5},\"streak\":{\"value\":5,\"n\":2,\"rank\":1}}}").getAsJsonObject());
        List<String> pfs = pf.stream().map(c -> strip(c.getString())).toList();
        check(pfs.get(1).equals("[IQ] DarkJota's Profile [site]"), "profile title: " + pfs.get(1));
        check(pfs.get(2).startsWith("(tracking since Dec ") && pfs.get(2).endsWith(", 2026)"), "profile since: " + pfs.get(2));
        java.time.ZoneId utc = java.time.ZoneOffset.UTC;
        long dec5 = 1796428800000L; // 2026-12-05T00:00Z
        check(strip(net.iqaddons.mod.runs.ProfileText.usingSince(dec5 + 3_600_000L, utc)).equals("(tracking since Dec 5, 2026)"), "since text");
        check(strip(net.iqaddons.mod.runs.ProfileText.sinceAgo(dec5, dec5 + 5 * 86_400_000L + 3_600_000L, utc)).equals("First run tracked 5 days ago"), "since days");
        check(strip(net.iqaddons.mod.runs.ProfileText.sinceAgo(dec5, dec5 + 3_600_000L, utc)).equals("First run tracked today"), "since today");
        check(strip(net.iqaddons.mod.runs.ProfileText.sinceAgo(dec5, dec5 + 86_400_000L, utc)).equals("First run tracked 1 day ago"), "since one day");
        // Profile on Party Join
        check("Bubes".equals(net.iqaddons.mod.runs.PartyJoinProfile.joinedName("[VIP+] Bubes joined the party.")), "join vip");
        check("FraEli1093909".equals(net.iqaddons.mod.runs.PartyJoinProfile.joinedName("FraEli1093909 joined the party.")), "join plain");
        check(net.iqaddons.mod.runs.PartyJoinProfile.joinedName("You have joined Bubes' party!") == null, "own join ignored");
        check(net.iqaddons.mod.runs.PartyJoinProfile.joinedName("Party > [MVP+] Bubes: x joined the party.") == null, "party chat ignored");
        List<String> jk = net.iqaddons.mod.runs.PartyJoinProfile.withKick(pf, "Bubes").stream().map(c -> strip(c.getString())).toList();
        check(jk.size() == pfs.size() + 2 && jk.get(jk.size() - 3).isEmpty() && jk.get(jk.size() - 2).equals("[Kick Bubes]")
                && jk.get(jk.size() - 1).equals(pfs.get(pfs.size() - 1)), "kick line: " + jk);
        check(net.iqaddons.mod.runs.PartyJoinProfile.withKick(pf, "Bubes").get(jk.size() - 2).getStyle().getClickEvent()
                instanceof net.minecraft.network.chat.ClickEvent.RunCommand rc && rc.command().equals("/p kick Bubes"), "kick command");
        check(strip(net.iqaddons.mod.runs.PartyJoinProfile.notTracked("Bubes"))
                .equals("[IQ] Bubes isn't tracked by IQ yet. They don't have IQ or are on an old version."), "not tracked");
        check(pfs.get(3).equals("Power Ranking #3 (1,230 points)"), "profile rank: " + pfs.get(3));
        check(pfs.get(4).equals("Personal Best 45.12s"), "profile pb: " + pfs.get(4));
        check(pfs.get(5).equals("Total Runs 412 (8.5 a day)"), "profile total: " + pfs.get(5));
        check(pfs.get(6).equals("Avg Run Time 61.20s (412 runs) #4"), "profile run: " + pfs.get(6));
        check(pfs.get(7).equals("Avg Pull Time 4.31s (37 pulls)"), "profile pull: " + pfs.get(7));
        check(pfs.get(8).equals("Avg Supply Pickup no data yet"), "profile supply: " + pfs.get(8));
        check(pfs.get(9).equals("Avg Supply Placement 1.62s (150 placements) #2"), "profile place: " + pfs.get(9));
        check(pfs.get(10).equals("Top Leaderboards 12 times #5"), "profile top: " + pfs.get(10));
        check(pfs.get(11).equals("Leaderboard Streak 5 days (now 2) #1"), "profile streak: " + pfs.get(11));
        List<Component> st = net.iqaddons.mod.runs.ProfileText.style(com.google.gson.JsonParser.parseString(
                "{\"held\":[\"daily\",\"lifetime\"],\"choice\":null,\"shown\":\"lifetime\"}").getAsJsonObject());
        check(strip(st.get(0).getString()).equals("[IQ] Your nick shows the ♛ Lifetime style (your highest record). Click one to switch:"),
                "style line: " + strip(st.get(0).getString()));
        check(strip(st.get(1).getString()).equals("[♛ Lifetime] [⚡ Daily] [Auto]"), "style buttons: " + strip(st.get(1).getString()));
        check(net.iqaddons.mod.runs.ProfileText.style(com.google.gson.JsonParser.parseString("{\"held\":[],\"choice\":null,\"shown\":null}")
                .getAsJsonObject()).size() == 1, "style nothing held");
        check("u-1".equals(net.iqaddons.mod.runs.ProfileText.uuidOf(com.google.gson.JsonParser.parseString(
                "{\"players\":[{\"uuid\":\"u-2\",\"name\":\"DarkJotaX\"},{\"uuid\":\"u-1\",\"name\":\"darkjota\"}]}").getAsJsonObject(), "DarkJota")), "exact name match");

        List<Component> none = LeaderboardView.lines("daily", new JsonObject(), MARK, UTC);
        check(none.size() == 16 && strip(none.get(2).getString()).equals("1 - N/A"), "empty list shows N/A rows");
        check(none.get(14).getString().startsWith("§a[Daily]"), "daily selected");
        check(none.get(13).getString().equals("§e(Resets every day at 00:00 UTC-4)"), "daily reset line");
        check(LeaderboardView.lines("monthly", body, MARK, UTC).get(13).getString().equals("§e(Resets on day 1 at 00:00 UTC-4)"), "monthly reset line");
        check(LeaderboardView.lines("lifetime", body, MARK, UTC).get(13).getString().equals("§e(All-time best runs)"), "lifetime line");

        com.google.gson.JsonArray many = new com.google.gson.JsonArray();
        for (int i = 0; i < 14; i++) many.add(entry("VERIFIED", false));
        JsonObject big = new JsonObject();
        big.add("entries", many);
        check(LeaderboardView.lines("daily", big, MARK, UTC).size() == 16, "capped at 10 rows");

        // Rank colors: learned from colored nicks (formatPlayerNick output), looked up case-insensitively.
        RankColors ranks = RankColors.inMemory();
        ranks.learn("§bDarkJota");
        ranks.learn("§r§6§lckac10");
        ranks.learn("§7mennytb");
        ranks.learn("§7mennytb§r"); // not a plain name after the codes: ignored
        ranks.learn("PeHenrii");    // no color: ignored
        ranks.learn("§b[MVP+] Evil"); // not a name: ignored
        check(ranks.color("darkjota", "§3").equals("§b"), "learned MVP+ color");
        check(ranks.color("ckac10", "§3").equals("§6"), "last color code wins");
        check(ranks.color("mennytb", "§3").equals("§7"), "non rank gray");
        check(ranks.color("PeHenrii", "§3").equals("§3") && ranks.color("Evil", "§3").equals("§3"), "unknown -> fallback");
        check(ranks.color(null, "§f").equals("§f"), "null -> fallback");
        ranks.learn("§cDarkJota");
        check(ranks.color("DarkJota", "§3").equals("§c"), "relearn updates color");
        RunsFormat.Colors ranked = new RunsFormat.Colors() {
            public String overall(double s) { return ""; }
            public String phaseLabel(KuudraPhase p) { return ""; }
            public String phaseValue(double s, KuudraPhase p) { return ""; }
            public String supply(double s) { return "<S>"; }
            public String fresh(double s) { return "<F>"; }
            @Override public String rank(String name, String fallback) { return ranks.color(name, fallback); }
        };
        String rankedHover = RunHover.build(run, ranked, UTC).getString();
        check(rankedHover.contains("  §cDarkJota §8(§71§8/§76§8) <S>14.36s"), "supply name in rank color");
        check(rankedHover.contains("  §3PeHenrii §8(§74§8/§76§8)"), "unknown supply name fallback");
        check(rankedHover.contains("  §6ckac10 §8- <F>§l7.20s"), "fresh name in rank color");
        String rankedRow = LeaderboardView.lines("daily", body, ranked, UTC).get(2).getString();
        check(rankedRow.endsWith("§7(§cDarkJota§7, §6ckac10§7, §7mennytb§7, §fPeHenrii§7)"), "LB party in rank colors: " + rankedRow);
        check(RecordAnnounce.text(RecordAnnounce.parse(JsonParser.parseString(
                "{\"kind\":\"NEW_RECORD\",\"category\":\"daily\",\"run\":" + entry("VERIFIED", false) + "}").getAsJsonObject()), ranked)
                .endsWith("§7by §cDarkJota§7's party"), "announce owner in rank color");

        // Shared ranks stored with the run: used when this client never saw the name; its own learned color wins.
        JsonObject shared = entry("VERIFIED", false);
        shared.getAsJsonArray("party").get(3).getAsJsonObject().addProperty("rank", "a");   // PeHenrii, unknown locally
        shared.getAsJsonArray("party").get(0).getAsJsonObject().addProperty("rank", "6");   // DarkJota, known locally as §c
        shared.getAsJsonArray("party").get(1).getAsJsonObject().addProperty("rank", "§4");  // bad value: ignored
        shared.getAsJsonArray("supplies").get(3).getAsJsonObject().addProperty("rank", "x"); // bad value: ignored
        RunHover.RunData sharedRun = RunHover.fromEntry(shared);
        check(sharedRun.ranks().equals(java.util.Map.of("pehenrii", 'a', "darkjota", '6')), "parsed ranks: " + sharedRun.ranks());
        check(sharedRun.nameColor("PeHenrii", NONE, "§f").equals("§a"), "server rank used when unknown locally");
        check(sharedRun.nameColor("DarkJota", ranked, "§f").equals("§c"), "local color wins over server rank");
        check(sharedRun.nameColor("mennytb", NONE, "§f").equals("§f"), "no rank -> fallback");
        check(sharedRun.nameColor(null, NONE, "§f").equals("§f"), "null name -> fallback");
        check(RunHover.build(sharedRun, NONE, UTC).getString().contains("  §aPeHenrii §8(§74§8/§76§8)"), "hover uses server rank");
        JsonObject sharedBody = new JsonObject();
        com.google.gson.JsonArray sharedEntries = new com.google.gson.JsonArray();
        sharedEntries.add(shared);
        sharedBody.add("entries", sharedEntries);
        check(LeaderboardView.lines("daily", sharedBody, NONE, UTC).get(2).getString().endsWith("§7, §aPeHenrii§7)"), "LB uses server rank");
        JsonObject detailRanked = JsonParser.parseString("""
            {"status":"VERIFIED","run":{"party":[{"name":"A","rank":"b"}],"supplies":[],"fresh":[]}}
            """).getAsJsonObject();
        check(RunHover.fromDetail(detailRanked).nameColor("a", NONE, "§f").equals("§b"), "detail ranks parsed");
        check(new RunHover.RunData(1, 0, "VERIFIED", false, 0, List.of(), java.util.Map.of(), List.of(), List.of()).ranks().isEmpty(), "old ctor: no ranks");

        System.out.println("RunHoverTest OK");
    }

    private static String strip(String s) {
        return s.replaceAll("§.|<.>", "");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
