package net.iqaddons.mod.config;

import com.teamresourceful.resourcefulconfig.api.annotations.*;
import net.iqaddons.mod.config.categories.*;
import net.iqaddons.mod.hud.HudManager;
import net.iqaddons.mod.integration.rpc.RpcLine;
import net.iqaddons.mod.screen.IQConfigScreen;
import net.iqaddons.mod.utils.render.WorldRenderUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

@Config(
        value = "iqaddons",
        categories = {
                KuudraGeneralConfig.class,
                PhaseOneConfig.class, PhaseTwoConfig.class,
                PhaseThreeConfig.class, PhaseFourConfig.class,
        }
)
@ConfigInfo(
        title = "IQ Addons",
        description = "IQ is a Hypixel SkyBlock mod made especially for Kuudra.",
        links = {
                @ConfigInfo.Link(value = "https://github.com/pehenrii/IQ", icon = "code-2", text = "Github"),
                @ConfigInfo.Link(value = "https://discord.gg/HdhXhCWcW9", icon = "discord", text = "Discord"),
                @ConfigInfo.Link(value = "https://patreon.com/IQAddons", icon = "patreon", text = "Patreon")
        }
)

// Field order and separators are display only: saved values are keyed by entry id.
public class Configuration {

    private static final Minecraft mc = Minecraft.getInstance();

    @ConfigButton(
            title = "HUD Editor",
            text = "OPEN"
    )
    @Comment("Open the HUD Editor to move and customize HUD elements")
    public static final Runnable hudEditor = () -> {
        mc.execute(() -> {
            Screen parent = mc.gui.screen() instanceof IQConfigScreen ? mc.gui.screen() : null;
            HudManager.get().openEditor(parent);
        });
    };

    @ConfigOption.Separator("Party")

    @ConfigEntry(
            id = "partyCommands",
            translation = "Party Commands"
    )
    @Comment("Configure commands triggered by party chat messages")
    public static final PartyCommands partyCommands = new PartyCommands();

    @ConfigObject
    public static class PartyCommands {

        @ConfigEntry(
                id = "partyCommandsEnabled",
                translation = "Enable Party Commands"
        )
        @Comment("Allow party chat messages to trigger commands")
        public static boolean enable = true;

        @ConfigEntry(id = "partyCommandWarp", translation = "!warp (!w, !wp)")
        @Comment("Run /party warp when someone sends !warp")
        public static boolean warpCommand = true;

        @ConfigEntry(id = "partyCommandTransfer", translation = "!pt (!ptme, !transfer)")
        @Comment("Transfer party leader to the requester")
        public static boolean transferCommand = true;

        @ConfigEntry(id = "partyCommandPing", translation = "!ping")
        @Comment("Reply with the requester's ping in party chat")
        public static boolean partyCommandPing = true;

        @ConfigEntry(id = "partyCommandAllInvite", translation = "!allinvite (!allinv, !invites)")
        @Comment("Toggle /party settings allinvite when requested")
        public static boolean allInviteCommand = true;

        @ConfigEntry(id = "partyCommandTps", translation = "!tps")
        @Comment("Reply with the current server TPS in party chat")
        public static boolean partyCommandTps = true;

        @ConfigEntry(id = "partyCommandPromote", translation = "!promote")
        @Comment("Promote the requester")
        public static boolean promoteCommand = true;

        @ConfigEntry(id = "partyCommandKick", translation = "!kick <player>")
        @Comment("Kick the specified player from the party")
        public static boolean partyCommandKick = true;

        @ConfigEntry(id = "partyCommandKuudra", translation = "!t[1-5]")
        @Comment("Start a Kuudra run (Tier 1–5) when requested")
        public static boolean kuudraCommand = true;

        @ConfigEntry(id = "partyCommandChests", translation = "!chests")
        @Comment("Reply with your current chest counter percent")
        public static boolean partyCommandChests = true;

        @ConfigEntry(id = "partyCommandRuns", translation = "!runs")
        @Comment("Reply with your current run counter percent")
        public static boolean partyCommandRuns = true;

        @ConfigEntry(id = "partyCommandProfit", translation = "!profit")
        @Comment("Reply with your current profit counter percent")
        public static boolean partyCommandProfit = true;

        @ConfigEntry(id = "partyCommandPersonalBest", translation = "!pb")
        @Comment("Reply with your best session and lifetime Kuudra times")
        public static boolean partyCommandPersonalBest = true;
    }

    @ConfigEntry(
            id = "partyJoinSound",
            translation = "Party Join Sound"
    )
    @Comment("Play a sound when someone joins your party")
    public static boolean partyJoinSound = true;

    @ConfigEntry(
            id = "waypointConfig",
            translation = "Shared Waypoints"
    )
    @Comment("Create and render waypoints from Patcher-formatted coordinates sent in chat")
    public static final Waypoints waypointConfig = new Waypoints();

    @ConfigObject
    public static class Waypoints {

        @ConfigEntry(
                id = "renderWaypoints",
                translation = "Enable Shared Waypoints"
        )
        @Comment("Create and render waypoints from Patcher-formatted coordinates")
        public static boolean enabled = true;

        @ConfigEntry(
                id = "waypointsDuration",
                translation = "Waypoint Duration (seconds)"
        )
        @ConfigOption.Range(min = 0, max = 60)
        @ConfigOption.Slider
        @Comment("How long waypoints stay on screen. Set to 0 to keep them until cleared/expired")
        public static int duration = 7;

        @ConfigEntry(
                id = "waypointOpacity",
                translation = "Waypoint Opacity"
        )
        @ConfigOption.Range(min = 0, max = 1)
        @ConfigOption.Slider
        @Comment("Opacity of waypoint renders")
        public static float opacity = 0.8f;

        @ConfigEntry(
                id = "waypointStyle",
                translation = "Render Style"
        )
        @ConfigOption.Select
        @Comment("Choose how waypoints are displayed")
        public static WorldRenderUtils.RenderStyle style = WorldRenderUtils.RenderStyle.OUTLINE;
    }

    @ConfigOption.Separator("Menus")

    @ConfigEntry(
            id = "loadoutsKeybinds",
            translation = "Loadouts Keybinds"
    )
    @Comment("Enable loadouts slot selection using keybinds\n" +
            "Configure slot keybinds in Options → Controls → Keybinds")
    public static boolean loadoutsKeybinds = true;

    @ConfigEntry(
            id = "preventClosingLoadoutMenu",
            translation = "Prevent Closing Loadout Menu"
    )
    @Comment("Block left and right clicks on the Close button in the Loadouts menu")
    @SubOptionOf("loadoutsKeybinds")
    public static boolean preventClosingLoadoutMenu = true;

    @ConfigEntry(
            id = "loadoutsSound",
            translation = "Loadouts Selection Sound"
    )
    @Comment("Play a sound after selecting a loadouts slot via keybind")
    @SubOptionOf("loadoutsKeybinds")
    public static boolean loadoutsSound = true;

    @ConfigEntry(
            id = "wardrobeKeybinds",
            translation = "Wardrobe Keybinds"
    )
    @Comment("Enable wardrobe slot selection using keybinds\n" +
            "Configure slot keybinds in Options → Controls → Keybinds")
    public static boolean wardrobeKeybinds = true;

    @ConfigEntry(
            id = "wardrobeSound",
            translation = "Wardrobe Selection Sound"
    )
    @Comment("Play a sound after selecting a wardrobe slot via keybind")
    @SubOptionOf("wardrobeKeybinds")
    public static boolean wardrobeSound = true;

    @ConfigOption.Separator("Quality of Life")

    @ConfigEntry(
            id = "arrowTracker",
            translation = "Arrow Tracker"
    )
    @Comment("Track your arrow type and quantity on the HUD")
    public static boolean arrowTracker = true;

    @ConfigEntry(
            id = "arrowTrackerNotifications",
            translation = "Arrow Running Out Notifications"
    )
    @Comment("Show notifications when you're running out of or out of arrows")
    @SubOptionOf("arrowTracker")
    public static boolean arrowTrackerNotifications = true;

    @ConfigEntry(
            id = "arrowTrackerVisibility",
            translation = "Arrow Tracker Visibility"
    )
    @ConfigOption.Select
    @Comment("Always: Shows the last tracked arrow data always\n" +
            "Shooting: Only appears when you are holding a bow")
    @SubOptionOf("arrowTracker")
    public static ArrowTrackerVisibility arrowTrackerVisibility = ArrowTrackerVisibility.ALWAYS;

    public enum ArrowTrackerVisibility {
        ALWAYS,
        ONLY_SHOOTING
    }

    @ConfigEntry(id = "limboAlert", translation = "Limbo Alert")
    @Comment("Send a alert when you being kicked into the limbo")
    public static boolean limboAlert = true;

    @ConfigEntry(
            id = "fixFishingHook",
            translation = "Fix Fishing Hook"
    )
    @Comment("Fix the fishing hook getting stuck when throwing the rod")
    public static boolean fixFishingHook = true;

    @ConfigEntry(
            id = "muteFishingCastSound",
            translation = "Mute Fishing Cast Sound"
    )
    @Comment("Disable the sound played when casting a fishing rod")
    public static boolean muteFishingCastSound = true;

    @ConfigEntry(
            id = "muteTerminatorCooldownSound",
            translation = "Mute Rend Terminator Cooldown"
    )
    @Comment("Disable the annoying Rend Terminator cooldown sound/chat message")
    public static boolean muteTerminatorCooldownSound = true;

    @ConfigOption.Separator("Community")

    @ConfigEntry(
            id = "iqChat",
            translation = "IQ Chat"
    )
    @Comment("Global chat with every IQ user, mirrored to the IQ Discord. Use /iqc <message> or /iqc toggle")
    public static boolean iqChat = true;

    @ConfigEntry(
            id = "iqChatShowDiscord",
            translation = "Show Discord Messages"
    )
    @Comment("Show messages written in the IQ Discord channel in IQ Chat")
    @SubOptionOf("iqChat")
    public static boolean iqChatShowDiscord = true;

    @ConfigEntry(
            id = "iqChatMentionSound",
            translation = "Mention Sound"
    )
    @Comment("Play a sound when someone writes your name in IQ Chat")
    @SubOptionOf("iqChat")
    public static boolean iqChatMentionSound = true;

    @ConfigEntry(
            id = "discordRichPresence",
            translation = "Discord Rich Presence"
    )
    @Comment("Show your Kuudra run status on Discord Rich Presence")
    public static boolean discordRichPresence = true;

    @ConfigEntry(id = "rpcRunLine1", translation = "Line 1 (In Run)")
    @ConfigOption.Select
    @Comment("Top line while you are in a Kuudra run")
    @SubOptionOf("discordRichPresence")
    public static RpcLine rpcRunLine1 = RpcLine.Tier;

    @ConfigEntry(id = "rpcRunLine2", translation = "Line 2 (In Run)")
    @ConfigOption.Select
    @Comment("Bottom line while you are in a Kuudra run")
    @SubOptionOf("discordRichPresence")
    public static RpcLine rpcRunLine2 = RpcLine.Phase;

    @ConfigEntry(id = "rpcLobbyLine1", translation = "Line 1 (Lobby)")
    @ConfigOption.Select
    @Comment("Top line between runs")
    @SubOptionOf("discordRichPresence")
    public static RpcLine rpcLobbyLine1 = RpcLine.SessionRuns;

    @ConfigEntry(id = "rpcLobbyLine2", translation = "Line 2 (Lobby)")
    @ConfigOption.Select
    @Comment("Bottom line between runs")
    @SubOptionOf("discordRichPresence")
    public static RpcLine rpcLobbyLine2 = RpcLine.Party;

    @ConfigEntry(id = "rpcImageText", translation = "Image Hover Text")
    @ConfigOption.Select
    @Comment("Text shown when hovering the IQ logo. Off keeps IQ Addons")
    @SubOptionOf("discordRichPresence")
    public static RpcLine rpcImageText = RpcLine.Off;

    @ConfigEntry(id = "rpcShowTimer", translation = "Show Timer")
    @Comment("Show the run and session timer")
    @SubOptionOf("discordRichPresence")
    public static boolean rpcShowTimer = true;

    @ConfigEntry(id = "rpcProfileButton", translation = "Profile Button")
    @Comment("Add a My profile button that opens your kuudra.net profile")
    @SubOptionOf("discordRichPresence")
    public static boolean rpcProfileButton = false;
}
