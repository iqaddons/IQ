package net.iqaddons.mod.events.impl;

import net.iqaddons.mod.events.Event;

/** One standalone server ping. Unlike {@link ClientTickEvent}, pings inside a bundle are not counted. */
public record BackboneTickEvent() implements Event {}
