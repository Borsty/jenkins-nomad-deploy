package io.jenkins.plugins.nomaddeploy;

import com.fasterxml.jackson.databind.JsonNode;
import hudson.Extension;
import java.util.Optional;
import org.kohsuke.stapler.DataBoundConstructor;

/** {@code nomadPromote}: promotes the canaries of a deployment and waits for the rest of the rollout. */
public class NomadPromoteStep extends NomadStep {
    private static final long serialVersionUID = 1L;

    private final String deploymentId;

    @DataBoundConstructor
    public NomadPromoteStep(String deploymentId) {
        this.deploymentId = deploymentId;
    }

    public String getDeploymentId() {
        return deploymentId;
    }

    @Override
    Optional<NomadRecord.Status> changeNomad(NomadSession session) throws Exception {
        JsonNode deployment = session.client.deployment(deploymentId);
        session.selectJob(deployment.path("JobID").asText());
        session.state.deploymentId = deploymentId;
        session.state.version = deployment.path("JobVersion").asLong();
        JsonNode promotion = session.client.promote(deploymentId);
        session.log("Promoted the canaries of " + session.state.jobId);
        session.markRegistered(promotion.path("EvalID").asText(""));
        return Optional.empty();
    }

    @Extension
    public static class DescriptorImpl extends DescriptorBase {
        @Override
        String mainArgument() {
            return "deploymentId";
        }

        @Override
        public String getFunctionName() {
            return "nomadPromote";
        }

        @Override
        public String getDisplayName() {
            return "Nomad: promote canaries";
        }
    }
}
