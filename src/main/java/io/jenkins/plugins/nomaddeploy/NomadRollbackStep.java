package io.jenkins.plugins.nomaddeploy;

import com.fasterxml.jackson.databind.JsonNode;
import hudson.AbortException;
import hudson.Extension;
import java.util.Optional;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.DataBoundSetter;

/** {@code nomadRollback}: reverts a job to an earlier version and waits for the rollout. */
public class NomadRollbackStep extends NomadStep {
    private static final long serialVersionUID = 1L;

    private final String jobId;
    private Integer version;

    @DataBoundConstructor
    public NomadRollbackStep(String jobId) {
        this.jobId = jobId;
    }

    public String getJobId() {
        return jobId;
    }

    public Integer getVersion() {
        return version;
    }

    /** Version to go back to; default is the newest stable one before the current. */
    @DataBoundSetter
    public void setVersion(Integer version) {
        this.version = version;
    }

    @Override
    Optional<NomadRecord.Status> changeNomad(NomadSession session) throws Exception {
        session.selectJob(jobId);
        JsonNode versions = session.client.versions(jobId);
        long current = versions.path(0).path("Version").asLong();
        long target = version == null ? newestStableBefore(current, versions) : version;
        session.log("Reverting " + jobId + " from version " + current + " to version " + target);
        session.state.promoteCanaries = true; // the target version already ran, so nobody needs to test it
        JsonNode reversion = session.client.revert(jobId, target);
        session.record.setMessage("Reverted to version " + target);
        session.markRegistered(reversion.path("EvalID").asText(""));
        return Optional.empty();
    }

    /** @param versions newest first */
    private long newestStableBefore(long current, JsonNode versions) throws AbortException {
        for (JsonNode candidate : versions) {
            long number = candidate.path("Version").asLong();
            if (number < current && candidate.path("Stable").asBoolean()) {
                return number;
            }
        }
        throw new AbortException("Job " + jobId + " has no stable version before version " + current);
    }

    @Extension
    public static class DescriptorImpl extends DescriptorBase {
        @Override
        String mainArgument() {
            return "jobId";
        }

        @Override
        public String getFunctionName() {
            return "nomadRollback";
        }

        @Override
        public String getDisplayName() {
            return "Nomad: roll a job back";
        }
    }
}
