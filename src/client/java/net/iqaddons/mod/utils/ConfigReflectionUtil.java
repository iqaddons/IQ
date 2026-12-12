package net.iqaddons.mod.utils;

import net.iqaddons.mod.config.CollapsibleSeparators;
import net.iqaddons.mod.config.SubOptionOf;
import com.teamresourceful.resourcefulconfig.api.annotations.*;
import lombok.experimental.UtilityClass;
import lombok.extern.slf4j.Slf4j;
import net.iqaddons.mod.config.categories.KuudraGeneralConfig;
import net.iqaddons.mod.config.categories.PhaseOneConfig;
import net.iqaddons.mod.screen.model.ConfigCategory;
import net.iqaddons.mod.screen.model.ConfigEntryModel;
import net.iqaddons.mod.screen.model.ConfigEntryModel.EntryType;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Reads ResourcefulConfig annotations reflectively and builds {@link ConfigCategory} instances.
 *
 * <p>Processing order per field:
 * <ol>
 *   <li>{@code @ConfigOption.Separator} → insert a separator before the entry</li>
 *   <li>{@code @ConfigButton} on Runnable → button row</li>
 *   <li>{@code @ConfigEntry} on a {@code @ConfigObject} class → collapsible SECTION_HEADER</li>
 *   <li>{@code @ConfigEntry} on a primitive/enum/color field → typed control</li>
 * </ol>
 */
@Slf4j
@UtilityClass
public class ConfigReflectionUtil {

    public @Nullable ConfigCategory buildCategory(Class<?> configClass) {
        Category ann = configClass.getAnnotation(Category.class);
        String name = ann != null ? ann.value() : "General";
        return new ConfigCategory(name, configClass.getSimpleName(), processClass(configClass));
    }

    // ── Internal ──────────────────────────────────────────────────────────

    private List<ConfigEntryModel> processClass(Class<?> cls) {
        List<ConfigEntryModel> entries = new ArrayList<>();
        // Which field each entry came from, so feature cards can be put together after the loop.
        Map<ConfigEntryModel, Field> sources = new IdentityHashMap<>();

        for (Field field : cls.getDeclaredFields()) {
            field.setAccessible(true);

            ConfigOption.Separator sep = field.getAnnotation(ConfigOption.Separator.class);

            // ── Button ────────────────────────────────────────────────────
            ConfigButton button = field.getAnnotation(ConfigButton.class);
            if (button != null && Runnable.class.isAssignableFrom(field.getType())) {
                if (sep != null) entries.add(ConfigEntryModel.separator(sep.value()));
                Comment cmt = field.getAnnotation(Comment.class);
                try {
                    Runnable action = (Runnable) field.get(null);
                    ConfigEntryModel model = ConfigEntryModel.button(
                            button.title(), button.text(),
                            normalizeComment(cmt != null ? cmt.value() : null), action);
                    entries.add(model);
                    sources.put(model, field);
                } catch (Exception e) {
                    log.warn("Failed to read button field '{}'", field.getName(), e);
                }
                continue;
            }

            ConfigEntry entry = field.getAnnotation(ConfigEntry.class);
            if (entry == null) continue;

            Comment comment = field.getAnnotation(Comment.class);
            String description = normalizeComment(comment != null ? comment.value() : null);
            String label = entry.translation().isBlank() ? entry.id() : entry.translation();

            // ── Array → unsupported ───────────────────────────────────────
            if (field.getType().isArray()) {
                if (sep != null) entries.add(ConfigEntryModel.separator(sep.value()));
                entries.add(ConfigEntryModel.unsupported(label));
                continue;
            }

            // ── ConfigObject → collapsible section ────────────────────────
            boolean isConfigObject = field.getType().isAnnotationPresent(ConfigObject.class);
            if (isConfigObject) {
                if (sep != null) entries.add(ConfigEntryModel.separator(sep.value()));
                List<ConfigEntryModel> children = processClass(field.getType());
                ConfigEntryModel model = ConfigEntryModel.sectionHeader(
                        label,
                        description,
                        resolveDescriptionSupplier(field),
                        resolveVisibilitySupplier(field),
                        children
                );
                entries.add(model);
                sources.put(model, field);
                continue;
            }

            // ── Regular entry ─────────────────────────────────────────────
            if (sep != null) entries.add(ConfigEntryModel.separator(sep.value()));
            ConfigEntryModel model = buildEntry(field, label, description);
            if (model != null) {
                entries.add(model);
                sources.put(model, field);
            }
        }

        entries = buildFeatureCards(entries, sources);
        if (cls.isAnnotationPresent(CollapsibleSeparators.class)) entries = collapseSeparators(entries);
        return entries;
    }

    // ── Feature cards ─────────────────────────────────────────────────────

    /**
     * Config objects whose toggle has a name the generic rule (x / xEnabled / enableX) does not find.
     */
    private static final Map<String, String> CARD_PARENTS = Map.ofEntries(
            Map.entry("splitColorConfig", "customSplits"),
            Map.entry("customSplitsBenchmarks", "customSplits"),
            Map.entry("profitTrackerColorConfig", "kuudraProfitTracker"),
            Map.entry("profitTrackerConfig", "kuudraProfitTracker"),
            Map.entry("kuudraHitbox", "enabled"),
            Map.entry("autoPearlRefill", "pearlRefillingEnabled"),
            Map.entry("pearlWaypointAimConfig", "pearlWaypointAssist"),
            Map.entry("sneakBuildConfig", "autoSneakInBuildEnabled"),
            Map.entry("kuudraHealthWidgetConfig", "kuudraHealthDisplay"),
            Map.entry("kuudraHealthColorConfig", "kuudraHealth"),
            Map.entry("chestCounterConfig", "chestCounterTracker"),
            Map.entry("supplyTimesConfig", "supplyTimers"),
            Map.entry("supplyGiantHitboxConfig", "supplyGiantHitboxAlert"),
            Map.entry("kuudraDistanceConfig", "kuudraDistanceDisplay")
    );

    /** Config objects that stay their own sub-section inside the card instead of being opened flat. */
    private static final Set<String> NESTED_CARD_OBJECTS = Set.of(
            "splitColorConfig", "customSplitsBenchmarks", "profitTrackerColorConfig"
    );

    /**
     * Puts each feature toggle and its options in one card: the toggle's "X Config" object and every
     * {@link SubOptionOf} field open below the toggle. A config object with no toggle of its own whose
     * first option is {@code enable}/{@code enabled} becomes a card driven by that option.
     *
     * <p>Display only: fields keep their class, id and saved value.
     */
    private List<ConfigEntryModel> buildFeatureCards(List<ConfigEntryModel> entries, Map<ConfigEntryModel, Field> sources) {
        Map<String, ConfigEntryModel> toggles = new HashMap<>();
        for (ConfigEntryModel entry : entries) {
            Field field = sources.get(entry);
            if (field != null && entry.getType() == EntryType.BOOLEAN) toggles.put(field.getName(), entry);
        }

        Map<ConfigEntryModel, List<ConfigEntryModel>> subOptions = new IdentityHashMap<>();
        Map<ConfigEntryModel, List<ConfigEntryModel>> flatOptions = new IdentityHashMap<>();
        Map<ConfigEntryModel, List<ConfigEntryModel>> nestedOptions = new IdentityHashMap<>();
        List<ConfigEntryModel> result = new ArrayList<>();

        for (ConfigEntryModel entry : entries) {
            Field field = sources.get(entry);
            if (field == null) {
                result.add(entry);
                continue;
            }

            SubOptionOf subOption = field.getAnnotation(SubOptionOf.class);
            ConfigEntryModel subParent = subOption != null ? toggles.get(subOption.value()) : null;
            if (subParent != null && subParent != entry) {
                subOptions.computeIfAbsent(subParent, k -> new ArrayList<>()).add(entry);
                continue;
            }

            if (entry.getType() != EntryType.SECTION_HEADER) {
                result.add(entry);
                continue;
            }

            ConfigEntryModel parent = toggles.get(cardParentName(field));
            if (parent != null) {
                List<ConfigEntryModel> children = entry.getChildren() != null ? entry.getChildren() : List.of();
                if (NESTED_CARD_OBJECTS.contains(field.getName())) {
                    // Inside the card it shows whenever the card is open, so it drops the toggle check.
                    nestedOptions.computeIfAbsent(parent, k -> new ArrayList<>()).add(ConfigEntryModel.sectionHeader(
                            entry.getLabel(), entry.getDescription(), entry.getDescriptionSupplier(), null, children));
                } else {
                    flatOptions.computeIfAbsent(parent, k -> new ArrayList<>()).addAll(children);
                }
                continue;
            }

            result.add(enableOptionCard(entry));
        }

        for (ConfigEntryModel card : result) {
            List<ConfigEntryModel> children = new ArrayList<>();
            children.addAll(subOptions.getOrDefault(card, List.of()));
            children.addAll(flatOptions.getOrDefault(card, List.of()));
            children.addAll(nestedOptions.getOrDefault(card, List.of()));
            if (!children.isEmpty()) card.attachChildren(children);
        }
        return result;
    }

    /** A toggle-less config object whose first option turns it on becomes a card for that option. */
    private ConfigEntryModel enableOptionCard(ConfigEntryModel section) {
        List<ConfigEntryModel> children = section.getChildren();
        if (children == null || children.isEmpty()) return section;
        ConfigEntryModel first = children.get(0);
        Field enableField = first.getField();
        if (first.getType() != EntryType.BOOLEAN || enableField == null) return section;
        if (!"enable".equals(enableField.getName()) && !"enabled".equals(enableField.getName())) return section;

        ConfigEntryModel card = ConfigEntryModel.builder()
                .type(EntryType.BOOLEAN)
                .label(section.getLabel())
                .description(section.getDescription())
                .descriptionSupplier(section.getDescriptionSupplier())
                .visibilitySupplier(section.getVisibilitySupplier())
                .field(enableField)
                .build();
        List<ConfigEntryModel> rest = children.subList(1, children.size());
        if (!rest.isEmpty()) card.attachChildren(rest);
        return card;
    }

    private @Nullable String cardParentName(Field field) {
        String name = field.getName();
        String mapped = CARD_PARENTS.get(name);
        if (mapped != null) return mapped;
        if (!name.endsWith("Config")) return null;
        String base = name.substring(0, name.length() - "Config".length());
        Field toggle = findBooleanField(field.getDeclaringClass(), base, base + "Enabled", "enable" + capitalize(base));
        return toggle != null ? toggle.getName() : null;
    }

    /** Turns each separator and the entries after it (up to the next separator) into a sub-section. */
    private List<ConfigEntryModel> collapseSeparators(List<ConfigEntryModel> entries) {
        List<ConfigEntryModel> result = new ArrayList<>();
        String groupLabel = null;
        List<ConfigEntryModel> group = new ArrayList<>();
        for (ConfigEntryModel entry : entries) {
            if (entry.getType() == EntryType.SEPARATOR) {
                flushGroup(result, groupLabel, group);
                groupLabel = entry.getSeparatorLabel();
                group = new ArrayList<>();
            } else if (groupLabel == null) {
                result.add(entry);
            } else {
                group.add(entry);
            }
        }
        flushGroup(result, groupLabel, group);
        return result;
    }

    private void flushGroup(List<ConfigEntryModel> result, @Nullable String label, List<ConfigEntryModel> group) {
        if (label == null || group.isEmpty()) return;
        List<ConfigEntryModel> children = List.copyOf(group);
        // The group hides when every entry in it is hidden by its own visibility condition.
        Supplier<Boolean> visibility = () -> children.stream().anyMatch(child -> child.getVisibilitySupplier() == null
                || Boolean.TRUE.equals(child.getVisibilitySupplier().get()));
        result.add(ConfigEntryModel.sectionHeader(label, null, null, visibility, children));
    }

    private @Nullable ConfigEntryModel buildEntry(Field field, String label, String description) {
        return buildEntry(field, label, description, null);
    }

    private @Nullable ConfigEntryModel buildEntry(
            Field field,
            String label,
            String description,
            @Nullable Supplier<Boolean> visibilityOverride
    ) {
        Class<?> type = field.getType();
        Supplier<Boolean> visibilitySupplier = visibilityOverride != null
                ? visibilityOverride
                : resolveVisibilitySupplier(field);

        // Color
        if (field.isAnnotationPresent(ConfigOption.Color.class)
                && (type == int.class || type == Integer.class)) {
            boolean alpha = field.getAnnotation(ConfigOption.Color.class).alpha();
            return ConfigEntryModel.builder()
                    .type(EntryType.COLOR).label(label).description(description)
                    .field(field).hasAlpha(alpha)
                    .visibilitySupplier(visibilitySupplier).build();
        }

        // Boolean toggle
        if (type == boolean.class || type == Boolean.class) {
            return ConfigEntryModel.builder()
                    .type(EntryType.BOOLEAN).label(label).description(description)
                    .field(field)
                    .visibilitySupplier(visibilitySupplier).build();
        }

        // Enum select
        if (type.isEnum()) {
            return ConfigEntryModel.builder()
                    .type(EntryType.SELECT).label(label).description(description)
                    .field(field).enumValues(type.getEnumConstants())
                    .enumDescriptionResolver(resolveEnumDescriptionResolver(type))
                    .visibilitySupplier(visibilitySupplier).build();
        }

        // Numeric slider
        if (field.isAnnotationPresent(ConfigOption.Slider.class)
                || type == int.class || type == Integer.class
                || type == float.class || type == Float.class
                || type == double.class || type == Double.class) {
            ConfigOption.Range range = field.getAnnotation(ConfigOption.Range.class);
            double min = range != null ? range.min() : 0.0;
            double max = range != null ? range.max() : defaultNumericMax(field, type);
            EntryType st = (type == int.class || type == Integer.class) ? EntryType.INT_SLIDER
                    : (type == float.class || type == Float.class) ? EntryType.FLOAT_SLIDER
                    : EntryType.DOUBLE_SLIDER;
            return ConfigEntryModel.builder()
                    .type(st).label(label).description(description)
                    .field(field).rangeMin(min).rangeMax(max)
                    .numberOnly(field.isAnnotationPresent(net.iqaddons.mod.config.NumberField.class))
                    .visibilitySupplier(visibilitySupplier).build();
        }

        return ConfigEntryModel.unsupported(label);
    }

    private @Nullable String normalizeComment(@Nullable String comment) {
        if (comment == null || comment.isBlank()) return comment;
        return comment.replace("\r\n", "\n").replace('\r', '\n');
    }

    private @Nullable Supplier<String> resolveDescriptionSupplier(Field field) {
        if (field.getDeclaringClass() == KuudraGeneralConfig.class
                && "customSplitsBenchmarks".equals(field.getName())) {
            return KuudraGeneralConfig.CustomSplitsBenchmarks::sectionDescription;
        }
        return null;
    }

    private @Nullable Function<Object, String> resolveEnumDescriptionResolver(Class<?> type) {
        try {
            Method method = type.getMethod("description");
            if (method.getReturnType() != String.class || method.getParameterCount() != 0) {
                return null;
            }
            return value -> {
                if (value == null || !type.isInstance(value)) return null;
                try {
                    return normalizeComment((String) method.invoke(value));
                } catch (Exception ignored) {
                    return null;
                }
            };
        } catch (NoSuchMethodException ignored) {
            return null;
        }
    }

    private @Nullable Supplier<Boolean> resolveVisibilitySupplier(Field field) {
        if (field.getDeclaringClass() == PhaseOneConfig.PearlWaypointsConfig.class
                && isPearlWaypointOffsetField(field)) {
            return () -> PhaseOneConfig.PearlWaypointsConfig.pearlWaypointOffsets;
        }
        Supplier<Boolean> parentFeature = resolveParentFeatureVisibility(field);
        if (parentFeature != null) return parentFeature;
        return null;
    }

    private @Nullable Supplier<Boolean> resolveParentFeatureVisibility(Field field) {
        String name = field.getName();
        if ("splitColorConfig".equals(name) || "customSplitsBenchmarks".equals(name)) {
            return () -> KuudraGeneralConfig.customSplits;
        }
        if ("profitTrackerColorConfig".equals(name) || "profitTrackerConfig".equals(name)) {
            return () -> KuudraGeneralConfig.kuudraProfitTracker;
        }
        if (!name.endsWith("Config")) return null;
        String base = name.substring(0, name.length() - "Config".length());
        Field enabled = findBooleanField(field.getDeclaringClass(), base, base + "Enabled", "enable" + capitalize(base));
        if (enabled == null) return null;
        enabled.setAccessible(true);
        return () -> {
            try {
                return Boolean.TRUE.equals(enabled.get(null));
            } catch (Exception ignored) {
                return true;
            }
        };
    }

    private @Nullable Field findBooleanField(Class<?> owner, String... names) {
        for (String name : names) {
            try {
                Field field = owner.getDeclaredField(name);
                Class<?> type = field.getType();
                if (type == boolean.class || type == Boolean.class) return field;
            } catch (NoSuchFieldException ignored) {
            }
        }
        return null;
    }

    private double defaultNumericMax(Field field, Class<?> type) {
        if (type == int.class || type == Integer.class) {
            try {
                Object value = field.get(null);
                if (value instanceof Number number) {
                    return Math.max(10.0, number.doubleValue() * 5.0);
                }
            } catch (Exception ignored) {
            }
            return 20.0;
        }
        return 10.0;
    }

    private String capitalize(String text) {
        if (text == null || text.isBlank()) return text;
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    private boolean isPearlWaypointOffsetField(@Nullable Field field) {
        if (field == null) return false;
        return switch (field.getName()) {
            case "pearlFlatXAreaYOffset",
                 "pearlFlatEqualsAreaYOffset",
                 "pearlFlatSlashAreaYOffset",
                 "pearlFlatTriangleAreaYOffset",
                 "pearlFlatSquareAreaYOffset",
                 "pearlFlatShopAreaYOffset" -> true;
            default -> false;
        };
    }
}
