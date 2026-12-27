package io.jenkins.plugins.nomaddeploy;

import java.util.Locale;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/** How much of a resource is taken, in MHz or MiB. */
@Restricted(NoExternalUse.class)
public final class Usage {
    private static final int HIGH_PERCENT = 90;

    private final double used;
    private final double total;
    private final double unitSize;
    private final String unit;

    private Usage(double used, double total, double unitSize, String unit) {
        this.used = used;
        this.total = total;
        this.unitSize = unitSize;
        this.unit = unit;
    }

    static Usage cpu(double usedMhz, double totalMhz) {
        return new Usage(usedMhz, totalMhz, 1000, "GHz");
    }

    static Usage memory(double usedMb, double totalMb) {
        return new Usage(usedMb, totalMb, 1024, "GiB");
    }

    Usage plus(Usage other) {
        return new Usage(used + other.used, total + other.total, unitSize, unit);
    }

    public int getPercent() {
        return total <= 0 ? 0 : (int) Math.round(100 * used / total);
    }

    /** For the bar; memory can be oversubscribed. */
    public int getBarPercent() {
        return Math.max(0, Math.min(100, getPercent()));
    }

    public boolean isHigh() {
        return getPercent() >= HIGH_PERCENT;
    }

    public String getText() {
        return String.format(Locale.ROOT, "%.1f / %.1f %s", used / unitSize, total / unitSize, unit);
    }
}
