package io.jenkins.plugins.nomaddeploy;

import hudson.Extension;
import java.util.Optional;
import org.kohsuke.stapler.DataBoundConstructor;

/** {@code nomadPlan}: shows what a deploy would change. */
public class NomadPlanStep extends JobFileStep {
    private static final long serialVersionUID = 1L;

    @DataBoundConstructor
    public NomadPlanStep(String jobFile) {
        super(jobFile);
    }

    @Override
    Optional<NomadRecord.Status> changeNomad(NomadSession session) throws Exception {
        JobPlan.create(session, this);
        return Optional.of(NomadRecord.Status.PLANNED);
    }

    @Extension
    public static class DescriptorImpl extends DescriptorBase {
        @Override
        String mainArgument() {
            return "jobFile";
        }

        @Override
        public String getFunctionName() {
            return "nomadPlan";
        }

        @Override
        public String getDisplayName() {
            return "Nomad: show what a deploy would change";
        }
    }
}
