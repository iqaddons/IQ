package net.iqaddons.mod.integration.rpc;

import org.jetbrains.annotations.Nullable;

/** Everything a presence line can read. Tier and phase are null outside a run, profile null until loaded. */
public record RpcState(@Nullable String tier, @Nullable String phase, int sessionRuns, int partySize,
                       @Nullable RpcProfile profile) {
}
