package net.iqaddons.mod.config.categories;

import net.iqaddons.mod.config.SubOptionOf;
import com.teamresourceful.resourcefulconfig.api.annotations.*;
import net.iqaddons.mod.utils.TextColor;
import net.iqaddons.mod.utils.render.WorldRenderUtils;

import java.awt.*;

@Category(
        value = "Phase 2 - Build"
)
public class PhaseTwoConfig {

    @ConfigOption.Separator("Overlays")
    @ConfigEntry(
            id = "freshTimers",
            translation = "Fresh Times"
    )
    @Comment("Display an overlay that tracks all freshs during the build")
    public static boolean freshTimers = true;

    @ConfigEntry(
            id = "freshTimesTitleColor",
            translation = "Fresh Times Title Color"
    )
    @ConfigOption.Select
    @Comment("Choose the color used for the Fresh Times title")
    @SubOptionOf("freshTimers")
    public static TextColor freshTimesTitleColor = TextColor.AQUA;

    @ConfigEntry(
            id = "buildProgressOverlay",
            translation = "Build Progress Overlay"
    )
    @Comment("Display a build percent overlay on the screen")
    public static boolean buildProgressOverlay = true;

    @ConfigEntry(
            id = "simpleBuildProgressOverlay",
            translation = "Build Progress Style"
    )
    @Comment("Choose the build progress overlay style: ")
    @SubOptionOf("buildProgressOverlay")
    public static boolean simpleBuildProgressOverlay = true;

    @ConfigEntry(
            id = "buildStartCountdownOverlay",
            translation = "Build Start Countdown"
    )
    @Comment("Show a countdown for when the build starts during the phase animation")
    public static boolean buildStartCountdownOverlay = true;

    @ConfigEntry(
            id = "freshCountdown",
            translation = "Fresh Countdown"
    )
    @Comment("Displays a countdown above players who freshed during build")
    public static boolean freshCountdown = true;

    @ConfigEntry(
            id = "fireVeilOverlay",
            translation = "Fire Veil Overlay"
    )
    @Comment("Show Fire Veil Wand overlay and countdown")
    public static boolean fireVeilOverlay = true;

    @ConfigEntry(
            id = "fireVeilOverlayConfig",
            translation = "Fire Veil Overlay Config"
    )
    @Comment("Customize Fire Veil Wand render, countdown, and recast sound")
    public static final FireVeilOverlayConfig fireVeilOverlayConfig = new FireVeilOverlayConfig();

    @ConfigOption.Separator("Waypoints")
    @ConfigEntry(
            id = "buildHelper",
            translation = "Build Helper"
    )
    @Comment("Render some helpful holograms during the build phase")
    public static boolean buildHelper = true;

    @ConfigEntry(
            id = "buildWaypointsOpacity",
            translation = "Build Helper Opacity"
    )
    @ConfigOption.Range(min = 0, max = 1)
    @ConfigOption.Slider
    @Comment("Change the opacity of the build helper holograms")
    @SubOptionOf("buildHelper")
    public static float buildHelperOpacity = 0.3f;

    @ConfigEntry(
            id = "buildHelperOnSuppliesDone",
            translation = "Show Piles On Supplies Done"
    )
    @Comment("Render the block at the base of each build pile as soon as the 6/6 supplies are placed, before the build starts")
    @SubOptionOf("buildHelper")
    public static boolean buildHelperOnSuppliesDone = true;

    @ConfigEntry(
            id = "buildHelperSuppliesDoneColor",
            translation = "Supplies Done Block Color"
    )
    @ConfigOption.Color(alpha = false)
    @Comment("Color of the pile blocks shown after the 6/6 supplies. Uses Build Helper Opacity")
    @SubOptionOf("buildHelper")
    public static int buildHelperSuppliesDoneColor = new Color(168, 0, 0).getRGB();

    @ConfigEntry(
            id = "hideDefaultBuildPileText",
            translation = "Hide Default Build Pile Text"
    )
    @Comment("Hide Kuudra's default pile text while IQ build overlay is active")
    public static boolean hideDefaultBuildPileText = true;

    @ConfigEntry(
            id = "hideDefaultBuildPileTextConfig",
            translation = "Hide Default Build Pile Text Config"
    )
    @Comment("Choose which pile text elements to hide")
    public static final HideDefaultBuildPileTextConfig hideDefaultBuildPileTextConfig = new HideDefaultBuildPileTextConfig();

    @ConfigOption.Separator("Highlights")
    @ConfigEntry(
            id = "teamHighlight",
            translation = "Team Highlight"
    )
    @Comment("Enable this to highlight all teammates from the start of the run")
    public static boolean teamHighlight = true;

    @ConfigEntry(
            id = "teamHighlightColor",
            translation = "Team Highlight Color"
    )
    @ConfigOption.Color(alpha = true)
    @Comment("Change the color of the teammate highlight")
    @SubOptionOf("teamHighlight")
    public static int teamHighlightColor = new Color(67, 179, 29, 209).getRGB();

    @ConfigEntry(
            id = "freshHighlightIndependent",
            translation = "Fresh Highlight"
    )
    @Comment("Highlight teammates when they fresh for 10 seconds")
    public static boolean freshHighlightIndependent = true;

    @ConfigEntry(
            id = "freshHighlightColor",
            translation = "Fresh Highlight Color"
    )
    @ConfigOption.Color(alpha = true)
    @Comment("Color to use when highlighting freshers")
    @SubOptionOf("freshHighlightIndependent")
    public static int freshHighlightColor = new Color(0.0f, 0.964f, 1.0f).getRGB();

    @ConfigEntry(
            id = "elleHighlightConfig",
            translation = "Elle Highlight Config"
    )
    @Comment("Configure the Elle highlight feature")
    public static final ElleConfig elleConfig = new ElleConfig();

    @ConfigOption.Separator("Chat and Sounds")
    @ConfigEntry(
            id = "freshMessage",
            translation = "Fresh Message"
    )
    @Comment("Send a party message when you fresh")
    public static boolean freshMessage = true;

    @ConfigEntry(
            id = "cleanBallistaBuildSounds",
            translation = "Clean Ballista Build Sounds"
    )
    @Comment("Disable most of sounds during build for a cleaner audio experience")
    public static boolean cleanBallistaSounds = false;

    @ConfigEntry(
            id = "replaceBallistaBuildSound",
            translation = "Replace Ballista Build Sound"
    )
    @Comment("Replace the default ballista build sound while in build phase")
    public static boolean replaceBallistaBuildSound = false;

    @ConfigObject
    public static class FireVeilOverlayConfig {
        @ConfigEntry(
                id = "render",
                translation = "Render"
        )
        @ConfigOption.Select
        @Comment("Choose how the Fire Veil Wand radius is rendered")
        public static FireVeilOverlayRender render = FireVeilOverlayRender.CIRCLE;

        @ConfigEntry(
                id = "renderColor",
                translation = "Render Color"
        )
        @ConfigOption.Color(alpha = true)
        @Comment("Change the Fire Veil Overlay render color")
        public static int renderColor = new Color(255, 170, 0, 200).getRGB();

        @ConfigEntry(
                id = "renderThroughWalls",
                translation = "Render Through Walls"
        )
        @Comment("Render the Fire Veil Overlay through blocks, walls, and entities")
        public static boolean renderThroughWalls = false;

        @ConfigEntry(
                id = "abilityCountdown",
                translation = "Ability Countdown"
        )
        @Comment("Show a widget counting down until Fire Veil Wand can be recast")
        public static boolean abilityCountdown = true;

        @ConfigEntry(
                id = "soundWhenRecast",
                translation = "Sound When Recast"
        )
        @Comment("Play a loud pling when Fire Veil Wand is ready to recast")
        public static boolean soundWhenRecast = true;
    }

    @ConfigObject
    public static class ElleConfig {

        @ConfigEntry(
                id = "elleHighlight",
                translation = "Elle Highlight"
        )
        @Comment("Draw a box around Elle during the build phase")
        public static boolean elleHighlight = true;

        @ConfigEntry(
                id = "elleHighlightColor",
                translation = "Elle Highlight Color"
        )
        @ConfigOption.Color(alpha = true)
        @Comment("Change the color of the Elle highlight")
        public static int elleHighlightColor = new Color(255, 83, 83, 171).getRGB();

        @ConfigEntry(
                id = "elleHighlightStyle",
                translation = "Elle Highlight Style"
        )
        @ConfigOption.Select
        @Comment("Change the style of the Elle highlight")
        public static WorldRenderUtils.RenderStyle elleHighlightStyle = WorldRenderUtils.RenderStyle.OUTLINE;
    }

    public enum FireVeilOverlayRender {
        DEFAULT,
        WALL,
        CIRCLE,
    }

    @ConfigObject
    public static class HideDefaultBuildPileTextConfig {

        @ConfigEntry(
                id = "progress",
                translation = "Hide PROGRESS Text"
        )
        @Comment("Hide the PROGRESS: XX% text from pile armorstands")
        public static boolean progress = true;

        @ConfigEntry(
                id = "sneakPunch",
                translation = "Hide SNEAK + PUNCH Text"
        )
        @Comment("Hide the SNEAK + PUNCH text from pile armorstands")
        public static boolean sneakPunch = true;

        @ConfigEntry(
                id = "supplyPile",
                translation = "Hide SUPPLY PILE Text"
        )
        @Comment("Hide the SUPPLY PILE text from pile armorstands")
        public static boolean supplyPile = false;

        public boolean anyEnabled() {
            return progress || sneakPunch || supplyPile;
        }
    }
}
