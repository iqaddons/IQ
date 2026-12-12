package net.iqaddons.mod.gametest;

import com.google.gson.JsonParser;
import net.iqaddons.mod.integration.rpc.RpcLine;
import net.iqaddons.mod.integration.rpc.RpcProfile;
import net.iqaddons.mod.integration.rpc.RpcProfileCache;
import net.iqaddons.mod.integration.rpc.RpcState;
import net.iqaddons.mod.integration.rpc.RpcText;

import java.util.Objects;

/** Plain JVM checks for the Discord Rich Presence line texts. */
public final class RpcTextTest {
    public static void main(String[] args) {
        RpcProfile profile = new RpcProfile(12, 340, 5, 12, 83_456L, 1234);
        RpcState run = new RpcState("Infernal", "Boss", 3, 2, profile);

        eq(RpcText.line(RpcLine.Off, run), null, "off");
        eq(RpcText.line(RpcLine.Tier, run), "Infernal Kuudra", "tier");
        eq(RpcText.line(RpcLine.Phase, run), "Phase: Boss", "phase");
        eq(RpcText.line(RpcLine.TierAndPhase, run), "Infernal - Boss", "tier and phase");
        eq(RpcText.line(RpcLine.PowerRank, run), "Power Rank #12 - 340 pts", "power rank");
        eq(RpcText.line(RpcLine.PowerPoints, run), "340 Power pts", "power points");
        eq(RpcText.line(RpcLine.PB, run), "PB 1:23.456", "pb");
        eq(RpcText.line(RpcLine.Completions, run), "1,234 completions", "completions");
        eq(RpcText.line(RpcLine.Wins, run), "5 wins", "wins");
        eq(RpcText.line(RpcLine.TopTen, run), "12 top 10s", "top 10");
        eq(RpcText.line(RpcLine.SessionRuns, run), "Session: 3 runs", "session runs");
        eq(RpcText.line(RpcLine.Party, run), "Party (2/4)", "party");

        RpcState singular = new RpcState(null, null, 1, 1, new RpcProfile(null, 7, 1, 1, null, 1));
        eq(RpcText.line(RpcLine.SessionRuns, singular), "Session: 1 run", "session singular");
        eq(RpcText.line(RpcLine.Wins, singular), "1 win", "win singular");
        eq(RpcText.line(RpcLine.TopTen, singular), "1 top 10", "top 10 singular");
        eq(RpcText.line(RpcLine.Completions, singular), "1 completion", "completion singular");
        eq(RpcText.line(RpcLine.PowerRank, singular), null, "unranked skips power rank");
        eq(RpcText.line(RpcLine.PowerPoints, singular), "7 Power pts", "unranked keeps points");
        eq(RpcText.line(RpcLine.PB, singular), null, "no pb skipped");
        eq(RpcText.line(RpcLine.Tier, singular), null, "tier outside run");
        eq(RpcText.line(RpcLine.Phase, singular), null, "phase outside run");

        RpcState noProfile = new RpcState(null, null, 0, 1, null);
        for (RpcLine l : new RpcLine[]{RpcLine.PowerRank, RpcLine.PowerPoints, RpcLine.PB, RpcLine.Completions, RpcLine.Wins, RpcLine.TopTen}) {
            eq(RpcText.line(l, noProfile), null, "no profile " + l);
        }
        eq(RpcText.line(RpcLine.PowerPoints, new RpcState(null, null, 0, 1, new RpcProfile(null, 0, 0, 0, null, 0))), null, "zero points skipped");

        RpcProfile parsed = RpcProfile.fromJson(JsonParser.parseString("""
                {"uuid":"x","rank":4,"points":1200,"wins":2,"top10":9,"bestMs":61000,
                 "stats":{"minRuns":10,"totalRuns":88,"rpd":null}}
                """).getAsJsonObject());
        eq(parsed, new RpcProfile(4, 1200, 2, 9, 61_000L, 88), "fromJson");
        RpcProfile sparse = RpcProfile.fromJson(JsonParser.parseString("""
                {"rank":null,"points":0,"bestMs":null,"stats":null}
                """).getAsJsonObject());
        eq(sparse, new RpcProfile(null, 0, 0, 0, null, 0), "fromJson nulls");
        eq(RpcText.formatMs(61_000L), "1:01.000", "format ms");

        eq(RpcText.clamp("a"), null, "clamp 1");
        eq(RpcText.clamp(null), null, "clamp null");
        eq(RpcText.clamp("ab"), "ab", "clamp 2");
        eq(RpcText.clamp("x".repeat(129)).length(), 128, "clamp 129");

        eq(RpcProfileCache.shouldRequest(100_000L, 0L, false, false), true, "first request");
        eq(RpcProfileCache.shouldRequest(100_000L, 90_000L, false, false), false, "throttled under 60 s");
        eq(RpcProfileCache.shouldRequest(100_000L, 90_000L, false, true), true, "run end forces past throttle");
        eq(RpcProfileCache.shouldRequest(100_000L, 0L, true, true), false, "never two at once");

        eq(RpcText.isKuudraLocation("crimson_isle", "Crimson Isle"), true, "crimson isle");
        eq(RpcText.isKuudraLocation("kuudra", "Instanced"), true, "kuudra instance");
        eq(RpcText.isKuudraLocation(null, "Kuudra"), true, "kuudra by map");
        eq(RpcText.isKuudraLocation("mining_3", "Dwarven Mines"), false, "elsewhere");
        eq(RpcText.isKuudraLocation(null, null), false, "lobby or unknown");

        System.out.println("RpcTextTest OK");
    }

    private static void eq(Object actual, Object expected, String what) {
        if (!Objects.equals(actual, expected)) {
            throw new AssertionError(what + ": expected <" + expected + "> got <" + actual + ">");
        }
    }
}
