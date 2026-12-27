package io.jenkins.plugins.nomaddeploy;

import hudson.Extension;
import hudson.model.Action;
import hudson.model.InvisibleAction;
import hudson.model.Job;
import hudson.util.HttpResponses;
import java.util.Collection;
import java.util.List;
import jenkins.model.TransientActionFactory;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.HttpResponse;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.interceptor.RequirePOST;

/** Shows on the page of a job or branch what runs on the clusters it deploys to. */
@Restricted(NoExternalUse.class)
public class LiveAction extends InvisibleAction {
    private final Job<?, ?> job;

    LiveAction(Job<?, ?> job) {
        this.job = job;
    }

    @Override
    public String getUrlName() {
        return "nomad-live";
    }

    public Job<?, ?> getJob() {
        return job;
    }

    public List<LiveCluster> getClusters() {
        return LiveCluster.of(job);
    }

    /** Each cluster loads by itself, so a slow one does not hold up the others. Whoever sees the job may ask. */
    @RequirePOST
    @SuppressWarnings("lgtm[jenkins/no-permission-check]") // Jenkins checks Item.READ on the way here
    public HttpResponse doStatus(@QueryParameter String cluster) throws InterruptedException {
        for (LiveCluster candidate : getClusters()) {
            if (candidate.getName().equals(cluster)) {
                candidate.refresh();
                return HttpResponses.forwardToView(candidate, "rows");
            }
        }
        return HttpResponses.notFound();
    }

    /** The high ordinal puts the table above the stages of the builds. */
    @Extension(ordinal = 1000)
    @SuppressWarnings("rawtypes")
    public static class Factory extends TransientActionFactory<Job> {
        @Override
        public Class<Job> type() {
            return Job.class;
        }

        @Override
        public Collection<? extends Action> createFor(Job target) {
            boolean isShown = NomadConfiguration.get().isShowOnJobPages()
                    && !DeploymentHistory.get().targetsOf(target.getFullName()).isEmpty();
            return isShown ? List.of(new LiveAction(target)) : List.of();
        }
    }
}
