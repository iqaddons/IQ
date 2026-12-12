package net.iqaddons.mod.config;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Shows this option inside the card of another option of the same class (the field named by
 * {@link #value()}), so related options open together under one feature.
 *
 * <p>Display only: the field keeps its id and its place in the saved config.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface SubOptionOf {

    /** Name of the boolean field whose card holds this option. */
    String value();
}
