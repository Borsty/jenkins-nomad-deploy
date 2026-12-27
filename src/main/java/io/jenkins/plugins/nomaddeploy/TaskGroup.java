package io.jenkins.plugins.nomaddeploy;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/** Progress of one task group. A class, because XStream cannot store records. */
@Restricted(NoExternalUse.class)
public class TaskGroup {
    private final String name;
    private int desired;
    private int healthy;
    private int unhealthy;
    private int canaries;
    private boolean promoted;
    private boolean autoPromoted;

    private TaskGroup(String name) {
        this.name = name;
    }

    static TaskGroup ofDeployment(String name, JsonNode deploymentState) {
        TaskGroup group = new TaskGroup(name);
        group.desired = deploymentState.path("DesiredTotal").asInt();
        group.healthy = deploymentState.path("HealthyAllocs").asInt();
        group.unhealthy = deploymentState.path("UnhealthyAllocs").asInt();
        group.canaries = deploymentState.path("DesiredCanaries").asInt();
        group.promoted = deploymentState.path("Promoted").asBoolean();
        group.autoPromoted = deploymentState.path("AutoPromote").asBoolean();
        return group;
    }

    static TaskGroup ofAllocations(String name, int desired, int healthy, int unhealthy) {
        TaskGroup group = new TaskGroup(name);
        group.desired = desired;
        group.healthy = healthy;
        group.unhealthy = unhealthy;
        return group;
    }

    static void report(NomadSession session, List<TaskGroup> groups) {
        session.record.setGroups(groups);
        if (!groups.isEmpty()) {
            session.logProgress(
                    String.join("; ", groups.stream().map(TaskGroup::toString).toList()));
        }
    }

    boolean needsPromotion() {
        return canaries > 0 && !promoted && !autoPromoted;
    }

    boolean hasHealthyCanaries() {
        return healthy >= canaries;
    }

    public String getName() {
        return name;
    }

    public int getDesired() {
        return desired;
    }

    public int getHealthy() {
        return healthy;
    }

    public int getUnhealthy() {
        return unhealthy;
    }

    public String getCanaryText() {
        return canaries == 0 ? "–" : canaries + (promoted ? " (promoted)" : "");
    }

    @Override
    public String toString() {
        return name + ": " + healthy + "/" + desired + " healthy"
                + (unhealthy > 0 ? ", " + unhealthy + " unhealthy" : "")
                + (canaries > 0 ? ", canaries " + getCanaryText() : "");
    }
}
