package net.iqaddons.mod.gametest;

import net.iqaddons.mod.model.kuudra.ArchfiendHelmetMessage;

/**
 * Archfiend Helmet results feed the profit tracker, so a line a player types must never be read
 * as one. The tracker also needs the named item in the chest just opened; this covers the chat side.
 */
public final class ArchfiendHelmetMessageTest {

    public static void main(String[] args) {
        ArchfiendHelmetMessage book = ArchfiendHelmetMessage.parse("JACKPOT! You just DOUBLED a Enchanted Book (Inferno I)!");
        check(book != null && book.doubled() && book.itemName().equals("Enchanted Book (Inferno I)") && book.quantity() == 0,
                "doubled book parsed");

        ArchfiendHelmetMessage core = ArchfiendHelmetMessage.parse("WOMP WOMP! You just DELETED a Burning Kuudra Core!");
        check(core != null && !core.doubled() && core.itemName().equals("Burning Kuudra Core"), "deleted core parsed");

        ArchfiendHelmetMessage scrap = ArchfiendHelmetMessage.parse("JACKPOT! You just DOUBLED a Suspicious Scrap x3!");
        check(scrap != null && scrap.quantity() == 3, "quantity parsed");

        ArchfiendHelmetMessage an = ArchfiendHelmetMessage.parse("JACKPOT! You just DOUBLED an Ananke Feather!");
        check(an != null && an.itemName().equals("Ananke Feather"), "'an' article parsed");

        // Spoofs: player chat in every channel, text around the line, mismatched prefixes.
        spoof("[MVP++] Sasukeyy: JACKPOT! You just DOUBLED a Burning Kuudra Core!");
        spoof("Party > [MVP+] Sasukeyy: JACKPOT! You just DOUBLED a Burning Kuudra Core!");
        spoof("Guild > Sasukeyy [Member]: WOMP WOMP! You just DELETED a Tentacle Dye!");
        spoof("From [MVP+] Sasukeyy: JACKPOT! You just DOUBLED a Tentacle Dye!");
        spoof("Sasukeyy JACKPOT! You just DOUBLED a Tentacle Dye!");
        spoof("JACKPOT! You just DELETED a Tentacle Dye!");
        spoof("WOMP WOMP! You just DOUBLED a Tentacle Dye!");
        spoof("JACKPOT! You just DOUBLED a Tentacle Dye! lol");
        spoof("[MVP++] Aqua just found a Shattered Locket!");
        spoof("Miraculously, this item was DOUBLED by their High Class Archfiend Helmet!");

        System.out.println("ArchfiendHelmetMessageTest passed");
    }

    private static void spoof(String line) {
        check(ArchfiendHelmetMessage.parse(line) == null, "spoof accepted: " + line);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
