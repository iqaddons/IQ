package net.iqaddons.mod.config;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * On a numeric config field: the config screen shows only the editable number box, without the
 * slider bar. {@code @ConfigOption.Range} still bounds the typed value.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface NumberField {}
