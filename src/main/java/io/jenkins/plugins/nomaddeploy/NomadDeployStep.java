package io.jenkins.plugins.nomaddeploy;

import hudson.Extension;
import hudson.model.Run;
import java.io.IOException;
import java.util.Optional;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.DataBoundSetter;

/** {@code nomadDeploy}: plan, register and wait for the rollout. */
public class NomadDeployStep extends JobFileStep {
    private static final long serialVersionUID = 1L;

    private boolean promote;
    private boolean waitForCompletion;
    private boolean detach;

    @DataBoundConstructor
    public NomadDeployStep(String jobFile) {
        super(jobFile);
    }

    public boolean isPromote() {
        return promote;
    }

    /** Promote healthy canaries at once instead of ending the step with {@code awaiting_promotion}. */
    @DataBoundSetter
    public void setPromote(boolean promote) {
        this.promote = promote;
    }

    public boolean isWaitForCompletion() {
        return waitForCompletion;
    }

    /** Batch jobs: wait until they are done, not just running. */
    @DataBoundSetter
    public void setWaitForCompletion(boolean waitForCompletion) {
        this.waitForCompletion = waitForCompletion;
    }

    public boolean isDetach() {
        return detach;
    }

    /** Only register the job. */
    @DataBoundSetter
    public void setDetach(boolean detach) {
        this.detach = detach;
    }

    @Override
    Optional<NomadRecord.Status> changeNomad(NomadSession session) throws Exception {
        session.state.promoteCanaries = promote;
        session.state.waitForCompletion = waitForCompletion;
        JobPlan.create(session, this).register();
        if (getAddress() == null) {
            remember(session);
        }
        return detach ? Optional.of(NomadRecord.Status.SUCCESSFUL) : Optional.empty();
    }

    /** For the job page, which only knows configured clusters. */
    private static void remember(NomadSession session) throws Exception {
        Run<?, ?> run = session.context.get(Run.class);
        Deployment.Target target =
                new Deployment.Target(session.record.getCluster(), session.state.namespace, session.state.jobId);
        try {
            DeploymentHistory.get()
                    .add(new Deployment(
                            target,
                            session.client.job(session.state.jobId),
                            run.getParent().getFullName(),
                            run.getNumber()));
        } catch (IOException e) {
            session.log("The job page will not show this deployment: " + e.getMessage());
        }
    }

    @Extension
    public static class DescriptorImpl extends DescriptorBase {
        @Override
        String mainArgument() {
            return "jobFile";
        }

        @Override
        public String getFunctionName() {
            return "nomadDeploy";
        }

        @Override
        public String getDisplayName() {
            return "Nomad: deploy a job";
        }
    }
}
