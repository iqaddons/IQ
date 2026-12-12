package net.iqaddons.mod.model.profit;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.jetbrains.annotations.NotNull;

@Data
@AllArgsConstructor
@NoArgsConstructor
public final class ProfitData {

    public long runs;
    public long failedRuns;
    public long totalRunMillis;
    public long bestRunMillis;

    public long chestsOpened;
    public long paidChests;
    public long freeChests;

    public long rerolls;
    public long shardRerolls;

    public long grossCoins;
    public long profit;
    public long keyCostCoins;
    public long rerollCostCoins;

    public long pricedItems;
    public long essence;

    /** High Class Archfiend Helmet rolls: drops doubled / deleted and their coin value. */
    public long archfiendDoubled;
    public long archfiendDeleted;
    public long archfiendGainCoins;
    public long archfiendLossCoins;

    public long averageRunMillis() {
        if (runs <= 0) {
            return 0;
        }

        return totalRunMillis / runs;
    }

    public long completionRuns() {
        return Math.max(0L, runs - failedRuns);
    }

    public long hourlyRateCoins() {
        if (totalRunMillis <= 0) {
            return 0L;
        }

        return (long) (profit * (3600_000d / totalRunMillis));
    }

    @NotNull
    public ProfitData copy() {
        return new ProfitData(
                runs, failedRuns, totalRunMillis, bestRunMillis, chestsOpened, paidChests, freeChests,
                rerolls, shardRerolls, grossCoins, profit, keyCostCoins,
                rerollCostCoins, pricedItems, essence,
                archfiendDoubled, archfiendDeleted, archfiendGainCoins, archfiendLossCoins
        );
    }
}
