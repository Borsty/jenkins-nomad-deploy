package io.jenkins.plugins.nomaddeploy;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;

/** Explains Nomad's {@code FailedTGAllocs}: why no node could run a task group. */
final class PlacementFailures {
    private PlacementFailures() {}

    static List<String> describe(JsonNode failedGroups) {
        return failedGroups.properties().stream()
                .map(group -> "Nomad cannot place group " + group.getKey() + ": " + reasons(group.getValue()))
                .toList();
    }

    private static String reasons(JsonNode metrics) {
        List<String> reasons = new ArrayList<>();
        metrics.path("ConstraintFiltered")
                .properties()
                .forEach(constraint -> reasons.add("constraint \"" + constraint.getKey() + "\" filtered "
                        + constraint.getValue().asInt() + " node(s)"));
        metrics.path("DimensionExhausted")
                .properties()
                .forEach(resource -> reasons.add(resource.getKey() + " exhausted on "
                        + resource.getValue().asInt() + " node(s)"));
        if (metrics.path("NodesEvaluated").asInt() == 0) {
            reasons.add("no node was eligible (datacenter, node pool, node class)");
        }
        return reasons.isEmpty() ? "see the job in Nomad" : String.join(", ", reasons);
    }
}
