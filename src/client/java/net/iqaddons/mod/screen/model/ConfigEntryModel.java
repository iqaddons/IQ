package net.iqaddons.mod.screen.model;

import lombok.Builder;
import lombok.Getter;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Represents a single renderable config entry.
 * ConfigObject sections use {@link EntryType#SECTION_HEADER} and collapse/expand in-place.
 */
@Builder
@Getter
public class ConfigEntryModel {

    public enum EntryType {
        BOOLEAN,
        INT_SLIDER,
        FLOAT_SLIDER,
        DOUBLE_SLIDER,
        COLOR,
        SELECT,
        BUTTON,
        SEPARATOR,
        SECTION_HEADER,
        UNSUPPORTED
    }

    private final EntryType type;
    private final String label;

    @Nullable
    private final String description;
    @Builder.Default
    @Nullable
    private final Supplier<String> descriptionSupplier = null;
    @Builder.Default
    @Nullable
    private final Supplier<Boolean> visibilitySupplier = null;
    @Nullable
    private final Field field;

    // SEPARATOR
    @Nullable
    private final String separatorLabel;

    // SLIDER
    @Builder.Default
    private final double rangeMin = 0.0;
    @Builder.Default
    private final double rangeMax = 1.0;
    /** Number box only, no slider bar ({@code @NumberField}). */
    @Builder.Default
    private final boolean numberOnly = false;

    // COLOR
    @Builder.Default
    private final boolean hasAlpha = false;

    // BUTTON
    @Nullable
    private final String buttonText;
    @Nullable
    private final Runnable buttonAction;

    // SELECT
    @Nullable
    private final Object[] enumValues;
    @Nullable
    private final Function<Object, String> enumDescriptionResolver;

    // SECTION_HEADER, or a feature card (BOOLEAN) whose options open below it
    @Nullable
    private List<ConfigEntryModel> children;
    @Builder.Default
    private final AtomicBoolean expanded = new AtomicBoolean(false);

    // ── Factories ──────────────────────────────────────────────────────────

    public static ConfigEntryModel separator(@Nullable String label) {
        return ConfigEntryModel.builder().type(EntryType.SEPARATOR).label("").separatorLabel(label).build();
    }

    public static ConfigEntryModel sectionHeader(String label, @Nullable String description,
                                                 List<ConfigEntryModel> children) {
        return sectionHeader(label, description, null, children);
    }

    public static ConfigEntryModel sectionHeader(String label, @Nullable String description,
                                                 @Nullable Supplier<String> descriptionSupplier,
                                                 List<ConfigEntryModel> children) {
        return sectionHeader(label, description, descriptionSupplier, null, children);
    }

    public static ConfigEntryModel sectionHeader(String label, @Nullable String description,
                                                 @Nullable Supplier<String> descriptionSupplier,
                                                 @Nullable Supplier<Boolean> visibilitySupplier,
                                                 List<ConfigEntryModel> children) {
        return ConfigEntryModel.builder()
                .type(EntryType.SECTION_HEADER).label(label).description(description)
                .descriptionSupplier(descriptionSupplier)
                .visibilitySupplier(visibilitySupplier)
                .children(children).expanded(new AtomicBoolean(false)).build();
    }

    public static ConfigEntryModel button(String label, String text,
                                          @Nullable String desc, Runnable action) {
        return ConfigEntryModel.builder().type(EntryType.BUTTON).label(label)
                .buttonText(text).description(desc).buttonAction(action).build();
    }

    public static ConfigEntryModel unsupported(String label) {
        return ConfigEntryModel.builder().type(EntryType.UNSUPPORTED).label(label).build();
    }

    public boolean isExpanded() {
        return expanded != null && expanded.get();
    }

    public @Nullable String getDescription() {
        if (descriptionSupplier != null) return descriptionSupplier.get();
        return description;
    }

    public boolean isVisible() {
        return visibilitySupplier == null || Boolean.TRUE.equals(visibilitySupplier.get());
    }

    /** Makes this entry a feature card: the given options open below it. */
    public ConfigEntryModel attachChildren(List<ConfigEntryModel> children) {
        this.children = List.copyOf(children);
        return this;
    }

    public void toggleExpanded() {
        if (expanded != null) expanded.set(!expanded.get());
    }
}
