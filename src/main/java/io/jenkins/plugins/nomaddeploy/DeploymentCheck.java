package io.jenkins.plugins.nomaddeploy;

import com.fasterxml.jackson.databind.JsonNode;
import hudson.AbortException;
import java.util.List;
import java.util.Optional;

/** Service jobs: Nomad itself decides in a deployment whether the new version is healthy. */
class DeploymentCheck implements RolloutCheck {
    private final NomadSession session;

    DeploymentCheck(NomadSession session) {
        this.session = session;
    }

    @Override
    public Optional<NomadRecord.Status> check() throws Exception {
        JsonNode deployment = session.client.deployment(session.state.deploymentId);
        List<TaskGroup> groups = deployment.path("TaskGroups").properties().stream()
                .map(group -> TaskGroup.ofDeployment(group.getKey(), group.getValue()))
                .toList();
        TaskGroup.report(session, groups);

        String description = deployment.path("StatusDescription").asText();
        return switch (deployment.path("Status").asText()) {
            case "successful" -> Optional.of(NomadRecord.Status.SUCCESSFUL);
            case "failed", "cancelled" ->
                throw failure(deployment.path("Status").asText(), description);
            case "running" -> checkCanaries(groups);
            default -> {
                session.logProgress(description);
                yield Optional.empty();
            }
        };
    }

    private Optional<NomadRecord.Status> checkCanaries(List<TaskGroup> groups) throws Exception {
        List<TaskGroup> unpromoted =
                groups.stream().filter(TaskGroup::needsPromotion).toList();
        if (unpromoted.isEmpty() || !unpromoted.stream().allMatch(TaskGroup::hasHealthyCanaries)) {
            return Optional.empty();
        }
        if (session.state.promoteCanaries) {
            session.log("Canaries are healthy, promoting them");
            session.client.promote(session.state.deploymentId);
            return Optional.empty();
        }
        session.setCanaries(Canaries.find(session.client, session.state.deploymentId));
        session.record.setMessage("Canaries are healthy; continue with nomadPromote or nomadRollback");
        return Optional.of(NomadRecord.Status.AWAITING_PROMOTION);
    }

    private AbortException failure(String status, String description) {
        new FailureReport(session).create();
        return new AbortException("The deployment of " + session.state.jobId + " " + status + ": " + description);
    }
}
