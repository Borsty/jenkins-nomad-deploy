package io.jenkins.plugins.nomaddeploy;

import hudson.model.Job;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/** What a Jenkins job deployed to one cluster. */
@Restricted(NoExternalUse.class)
public final class LiveCluster {
    private final Job<?, ?> page;
    private final NomadCluster cluster;
    private final List<Deployment.Target> targets;

    private LiveCluster(Job<?, ?> page, NomadCluster cluster, List<Deployment.Target> targets) {
        this.page = page;
        this.cluster = cluster;
        this.targets = targets;
    }

    /** In the order of the configuration; without clusters that were removed from it. */
    static List<LiveCluster> of(Job<?, ?> page) {
        List<Deployment.Target> all = DeploymentHistory.get().targetsOf(page.getFullName());
        return NomadConfiguration.get().getClusters().stream()
                .map(cluster -> new LiveCluster(
                        page,
                        cluster,
                        all.stream()
                                .filter(target -> target.cluster().equals(cluster.getName()))
                                .sorted(Comparator.comparing(Deployment.Target::nomadJob)
                                        .thenComparing(Deployment.Target::namespace))
                                .toList()))
                .filter(cluster -> !cluster.targets.isEmpty())
                .toList();
    }

    void refresh() throws InterruptedException {
        LiveJobs.get().refresh(cluster, targets);
    }

    public String getName() {
        return cluster.getName();
    }

    public List<LiveRow> getRows() {
        return targets.stream()
                .map(target -> new LiveRow(page, target, LiveJobs.get().find(target)))
                .toList();
    }

    public List<String> getErrors() {
        return targets.stream()
                .map(LiveJobs.get()::find)
                .filter(Objects::nonNull)
                .map(live -> live.error)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
    }
}
