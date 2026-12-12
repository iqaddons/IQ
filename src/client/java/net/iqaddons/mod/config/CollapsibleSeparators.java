package net.iqaddons.mod.config;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * On a {@code @ConfigObject} class: every {@code @ConfigOption.Separator} inside it becomes a
 * collapsible sub-section holding the entries up to the next separator. Display only: the fields
 * stay where they are, so saved values and code references do not change.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface CollapsibleSeparators {}
