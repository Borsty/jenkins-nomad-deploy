package io.jenkins.plugins.nomaddeploy;

import com.fasterxml.jackson.databind.JsonNode;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/** A Nomad client and its load. */
@Restricted(NoExternalUse.class)
public final class NodeStatus {
    private static final double BYTES_PER_MB = 1024.0 * 1024;

    private final JsonNode node;
    private int allocations;
    private double reservedCpu;
    private double reservedMemory;
    private Usage usedCpu;
    private Usage usedMemory;

    NodeStatus(JsonNode node) {
        this.node = node;
    }

    String getId() {
        return node.path("ID").asText();
    }

    public String getName() {
        return node.path("Name").asText();
    }

    public String getDatacenter() {
        return node.path("Datacenter").asText();
    }

    public String getVersion() {
        return node.path("Version").asText();
    }

    public boolean isReady() {
        return node.path("Status").asText().equals("ready");
    }

    public String getIcon() {
        if (!isReady()) {
            return "symbol-status-red";
        }
        return isDraining() || !isEligible() ? "symbol-status-yellow" : "symbol-status-blue";
    }

    public String getLabel() {
        if (isReady() && isDraining()) {
            return "draining";
        }
        if (isReady() && !isEligible()) {
            return "not eligible";
        }
        return node.path("Status").asText();
    }

    private boolean isDraining() {
        return node.path("Drain").asBoolean();
    }

    private boolean isEligible() {
        return node.path("SchedulingEligibility").asText("eligible").equals("eligible");
    }

    public int getAllocations() {
        return allocations;
    }

    /** What the jobs on the node asked for; this decides whether Nomad can place another one. */
    public Usage getReservedCpu() {
        return Usage.cpu(reservedCpu, capacity("Cpu", "CpuShares") - withheld("Cpu", "CpuShares"));
    }

    public Usage getReservedMemory() {
        return Usage.memory(reservedMemory, capacity("Memory", "MemoryMB") - withheld("Memory", "MemoryMB"));
    }

    /** What the whole machine really uses; {@code null} if unknown. */
    public Usage getUsedCpu() {
        return usedCpu;
    }

    public Usage getUsedMemory() {
        return usedMemory;
    }

    void addAllocation(JsonNode allocation) {
        JsonNode resources = allocation.path("AllocatedResources");
        allocations++;
        reservedCpu += reserved(resources, "Cpu", "CpuShares");
        reservedMemory += reserved(resources, "Memory", "MemoryMB");
    }

    void setStats(JsonNode stats) {
        JsonNode memory = stats.path("Memory");
        usedCpu = Usage.cpu(stats.path("CPUTicksConsumed").asDouble(), capacity("Cpu", "CpuShares"));
        usedMemory = Usage.memory(
                memory.path("Used").asDouble() / BYTES_PER_MB,
                memory.path("Total").asDouble() / BYTES_PER_MB);
    }

    private double capacity(String resource, String field) {
        return node.path("NodeResources").path(resource).path(field).asDouble();
    }

    /** Set aside for the operating system in the configuration of the client. */
    private double withheld(String resource, String field) {
        return node.path("ReservedResources").path(resource).path(field).asDouble();
    }

    /** Like Nomad's scheduler: prestart, main and poststop tasks follow each other, sidecars run all the time. */
    private static double reserved(JsonNode resources, String resource, String field) {
        double always = 0;
        double before = 0;
        double main = 0;
        double after = 0;
        for (var task : resources.path("Tasks").properties()) {
            double amount = task.getValue().path(resource).path(field).asDouble();
            JsonNode lifecycle = resources.path("TaskLifecycles").path(task.getKey());
            String hook = lifecycle.path("Hook").asText("");
            if (lifecycle.path("Sidecar").asBoolean()) {
                always += amount;
            } else if (hook.equals("prestart")) {
                before += amount;
            } else if (hook.equals("poststop")) {
                after += amount;
            } else {
                main += amount;
            }
        }
        return always + Math.max(main, Math.max(before, after));
    }
}
