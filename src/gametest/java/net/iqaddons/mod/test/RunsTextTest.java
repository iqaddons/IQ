package net.iqaddons.mod.gametest;

import net.iqaddons.mod.runs.RunsRemoteConfig;
import net.iqaddons.mod.runs.RunsText;

/** Plain JVM checks for the runs client: serverId parity with the server and the safe defaults. */
public final class RunsTextTest {
    public static void main(String[] args) {
        check("112f6563bf691fe94c822b7ceb1d7a5198abed4e".equals(RunsText.mojangServerId("abc")),
                "serverId for abc, got " + RunsText.mojangServerId("abc"));
        RunsRemoteConfig off = RunsRemoteConfig.disabled();
        check(!off.submitEnabled() && !off.showSubmitToast() && !off.leaderboardEnabled() && !off.rewardsEnabled(),
                "disabled() has every flag false");
        check(RunsText.BASE.toString().endsWith("/"), "BASE ends with a slash: " + RunsText.BASE);
        check(RunsText.verdict(202) == RunsText.Verdict.ACCEPTED, "202 accepted");
        check(RunsText.verdict(200) == RunsText.Verdict.ACCEPTED, "200 accepted");
        check(RunsText.verdict(400) == RunsText.Verdict.REJECTED, "400 rejected");
        check(RunsText.verdict(403) == RunsText.Verdict.REJECTED, "403 rejected");
        check(RunsText.verdict(302) == RunsText.Verdict.REJECTED, "3xx rejected");
        check(RunsText.verdict(503) == RunsText.Verdict.RETRY, "503 retried");
        check(RunsText.verdict(500) == RunsText.Verdict.RETRY, "500 retried");
        check(RunsText.verdict(RunsText.NETWORK_ERROR) == RunsText.Verdict.RETRY, "network error retried");
        check(RunsText.shouldReauth(401, 0), "first 401 re-auths");
        check(!RunsText.shouldReauth(401, 1) && RunsText.verdict(401) == RunsText.Verdict.REJECTED, "persistent 401 is REJECTED, not retried");
        check("4F7K9Q".equals(RunsText.normalizeLinkCode(" 4f7k9q ")), "link code trimmed and upper-cased");
        check(RunsText.normalizeLinkCode("4F7K9") == null && RunsText.normalizeLinkCode("4F7K9Q1") == null
                && RunsText.normalizeLinkCode("4F-K9Q") == null && RunsText.normalizeLinkCode(null) == null, "bad link codes refused");
        check(RunsText.linkMessage(200).equals("Discord account linked! Record roles will sync within a minute."), "link ok text");
        check(RunsText.linkMessage(404).equals("That code is invalid or expired. Use /link in the IQ Discord to get a new one."), "link 404 text");
        check(RunsText.linkMessage(429) != null && RunsText.linkMessage(500) == null
                && RunsText.linkMessage(RunsText.NETWORK_ERROR) == null, "other statuses use the generic failure");
        String pre = "§d§l[IQ] §r§cThis run won't count. ";
        check(("You are blocked from the IQ leaderboard.").equals(
                RunsText.blockedMessage(403, obj("{\"error\":\"banned\"}")).substring(pre.length())), "banned text");
        check((pre + "You are blocked from the IQ leaderboard.").equals(
                RunsText.blockedMessage(403, obj("{\"error\":\"banned\"}"))), "banned line");
        check((pre + "Bubes is blocked from the IQ leaderboard.").equals(
                RunsText.blockedMessage(403, obj("{\"error\":\"banned_member\",\"names\":[\"Bubes\"]}"))), "one member");
        check((pre + "A and B are blocked from the IQ leaderboard.").equals(
                RunsText.blockedMessage(403, obj("{\"error\":\"banned_member\",\"names\":[\"A\",\"B\"]}"))), "two members");
        check((pre + "A, B and C are blocked from the IQ leaderboard.").equals(
                RunsText.blockedMessage(403, obj("{\"error\":\"banned_member\",\"names\":[\"A\",\"B\",\"C\"]}"))), "three members");
        check(RunsText.blockedMessage(403, obj("{\"error\":\"license\"}")) == null, "license is not a ban");
        check(RunsText.blockedMessage(400, obj("{\"error\":\"banned\"}")) == null, "only 403");
        check(RunsText.blockedMessage(403, obj("{\"error\":\"banned_member\"}")) == null, "member ban without names");
        check("A".equals(RunsText.joinNames(java.util.List.of("A"))), "join one");
        check("A and B".equals(RunsText.joinNames(java.util.List.of("A", "B"))), "join two");
        check("A, B and C".equals(RunsText.joinNames(java.util.List.of("A", "B", "C"))), "join three");
        System.out.println("RunsTextTest passed");
    }

    private static com.google.gson.JsonObject obj(String json) {
        return com.google.gson.JsonParser.parseString(json).getAsJsonObject();
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
