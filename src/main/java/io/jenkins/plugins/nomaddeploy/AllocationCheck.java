package io.jenkins.plugins.nomaddeploy;

import com.fasterxml.jackson.databind.JsonNode;
import hudson.AbortException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Batch and system jobs have no deployment, so the allocations themselves tell how it goes. */
class AllocationCheck implements RolloutCheck {
    private final NomadSession session;

    AllocationCheck(NomadSession session) {
        this.session = session;
    }

    @Override
    public Optional<NomadRecord.Status> check() throws Exception {
        List<JsonNode> allocations = currentAllocations();
        TaskGroup.report(session, summarize(allocations));

        long failed = allocations.stream().filter(AllocationCheck::hasFailed).count();
        if (failed > 0) {
            new FailureReport(session).create();
            throw new AbortException(failed + " allocation(s) of " + session.state.jobId + " failed");
        }
        boolean done = allocations.stream().allMatch(this::isDone) && !isPlacementBlocked();
        return done ? Optional.of(NomadRecord.Status.SUCCESSFUL) : Optional.empty();
    }

    /** Without older job versions and without allocations Nomad already replaced. */
    private List<JsonNode> currentAllocations() throws Exception {
        List<JsonNode> current = new ArrayList<>();
        for (JsonNode allocation : session.client.jobAllocations(session.state.jobId)) {
            boolean replaced = !allocation.path("NextAllocation").asText("").isEmpty();
            if (allocation.path("JobVersion").asLong() == session.state.version && !replaced) {
                current.add(allocation);
            }
        }
        return current;
    }

    private static List<TaskGroup> summarize(List<JsonNode> allocations) {
        Map<String, List<JsonNode>> byGroup = new LinkedHashMap<>();
        for (JsonNode allocation : allocations) {
            byGroup.computeIfAbsent(allocation.path("TaskGroup").asText(), name -> new ArrayList<>())
                    .add(allocation);
        }
        return byGroup.entrySet().stream()
                .map(group -> TaskGroup.ofAllocations(
                        group.getKey(),
                        group.getValue().size(),
                        (int) group.getValue().stream()
                                .filter(AllocationCheck::isHealthy)
                                .count(),
                        (int) group.getValue().stream()
                                .filter(AllocationCheck::hasFailed)
                                .count()))
                .toList();
    }

    private static boolean isHealthy(JsonNode allocation) {
        return hasStatus(allocation, "running") || hasStatus(allocation, "complete");
    }

    /** A failed allocation with a follow-up evaluation will be rescheduled. */
    private static boolean hasFailed(JsonNode allocation) {
        return (hasStatus(allocation, "failed") || hasStatus(allocation, "lost"))
                && allocation.path("FollowupEvalID").asText("").isEmpty();
    }

    private boolean isDone(JsonNode allocation) {
        return session.state.waitForCompletion ? hasStatus(allocation, "complete") : isHealthy(allocation);
    }

    /** Nomad places what is missing in a later evaluation, so only the job summary shows the end of it. */
    private boolean isPlacementBlocked() throws Exception {
        if (session.record.getPlacementFailures().isEmpty()) {
            return false;
        }
        if (session.client.queuedAllocations(session.state.jobId) > 0) {
            return true;
        }
        session.record.setPlacementFailures(List.of());
        return false;
    }

    private static boolean hasStatus(JsonNode allocation, String status) {
        return allocation.path("ClientStatus").asText().equals(status);
    }
}
