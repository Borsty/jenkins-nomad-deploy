package io.jenkins.plugins.nomaddeploy;

import hudson.model.Job;
import hudson.model.Run;
import java.text.DateFormat;
import java.time.Duration;
import java.util.Date;
import jenkins.model.Jenkins;
import jenkins.scm.RunWithSCM;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/** One Nomad job on the page of a Jenkins job, as far as the user may see it. */
@Restricted(NoExternalUse.class)
public final class LiveRow {
    private static final int MAX_COMPARED_BUILDS = 50;

    private final Job<?, ?> page;
    private final Deployment.Target target;
    private final LiveJob live;

    /** @param live {@code null} if not known yet */
    LiveRow(Job<?, ?> page, Deployment.Target target, LiveJob live) {
        this.page = page;
        this.target = target;
        this.live = live;
    }

    public boolean isKnown() {
        return live != null;
    }

    public String getNomadJob() {
        return target.nomadJob();
    }

    public String getUrl() {
        return live == null ? null : live.url;
    }

    public String getRelease() {
        return live.release;
    }

    public String getStatus() {
        return live.state.label;
    }

    public String getIcon() {
        return live.state.icon;
    }

    /** The icon and the number say enough about a job that just runs. */
    public boolean isUnremarkable() {
        return live.state == LiveJob.State.RUNNING && !live.instances.isEmpty();
    }

    public String getInstances() {
        return live.instances;
    }

    public boolean isWithOrigin() {
        return live.origin.isPresent();
    }

    /** False if somebody changed the job without Jenkins, or before Jenkins remembered deployments. */
    public boolean isWithoutOrigin() {
        return live.origin.isEmpty() && !live.release.isEmpty();
    }

    public String getBuildName() {
        return live.origin.map(this::nameOf).orElse("");
    }

    /** {@code null} if the build was deleted or the user must not see it. */
    public String getBuildUrl() {
        return live.origin.map(this::findRun).map(Run::getUrl).orElse(null);
    }

    /** Only the largest unit, to fit into the line. */
    public String getAge() {
        return live.origin.map(o -> age(o.getTimestamp())).orElse("");
    }

    private static String age(long timestamp) {
        Duration age = Duration.ofMillis(System.currentTimeMillis() - timestamp);
        if (age.toDays() > 0) {
            return age.toDays() + " d ago";
        }
        if (age.toHours() > 0) {
            return age.toHours() + " h ago";
        }
        return age.toMinutes() > 0 ? age.toMinutes() + " min ago" : "just now";
    }

    /** The exact time of the deployment. */
    public String getTime() {
        return live.origin
                .map(o -> DateFormat.getDateTimeInstance().format(new Date(o.getTimestamp())))
                .orElse("");
    }

    public String getNote() {
        if (live.rolledBackFrom.isPresent()) {
            return "rolled back from " + nameOf(live.rolledBackFrom.get());
        }
        return live.origin.map(this::describeNewerCommits).orElse("");
    }

    /** Names the job only if it is not the one of the page. */
    private String nameOf(Deployment deployment) {
        String number = "#" + deployment.getBuild();
        if (deployment.getProject().equals(page.getFullName())) {
            return number;
        }
        Job<?, ?> job = findJob(deployment);
        if (job == null) {
            return "another job " + number;
        }
        boolean isSibling = job.getParent() == page.getParent();
        return (isSibling ? job.getDisplayName() : job.getFullDisplayName()) + " " + number;
    }

    private static Job<?, ?> findJob(Deployment deployment) {
        // checks the permission of the user
        return Jenkins.get().getItemByFullName(deployment.getProject(), Job.class);
    }

    private Run<?, ?> findRun(Deployment deployment) {
        Job<?, ?> job = findJob(deployment);
        return job == null ? null : job.getBuildByNumber(deployment.getBuild());
    }

    /** Commits in later builds of the same job. */
    private String describeNewerCommits(Deployment origin) {
        if (!origin.getProject().equals(page.getFullName()) || findRun(origin) == null) {
            return "";
        }
        int commits = 0;
        int builds = 0;
        for (Run<?, ?> run = page.getLastBuild();
                run != null && run.getNumber() > origin.getBuild() && builds < MAX_COMPARED_BUILDS;
                run = run.getPreviousBuild()) {
            builds++;
            commits += countCommits(run);
        }
        if (commits == 0) {
            return "";
        }
        return commits
                + (builds == MAX_COMPARED_BUILDS ? "+" : "")
                + (commits == 1 ? " newer commit" : " newer commits");
    }

    private static int countCommits(Run<?, ?> run) {
        return run instanceof RunWithSCM<?, ?> withScm
                ? withScm.getChangeSets().stream()
                        .mapToInt(changes -> changes.getItems().length)
                        .sum()
                : 0;
    }
}
