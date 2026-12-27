package io.jenkins.plugins.nomaddeploy;

import hudson.Util;
import java.util.List;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/** What one Nomad step did, for the build page. Written by one step, read by the UI. */
@Restricted(NoExternalUse.class)
public class NomadRecord {
    public enum Status {
        RUNNING("In progress", "symbol-status-nobuilt-anime"),
        PLANNED("Planned", "symbol-status-disabled"),
        SUCCESSFUL("Successful", "symbol-status-blue"),
        AWAITING_PROMOTION("Waiting for promotion", "symbol-status-yellow"),
        FAILED("Failed", "symbol-status-red"),
        ABORTED("Aborted", "symbol-status-aborted");

        private final String label;
        private final String icon;

        Status(String label, String icon) {
            this.label = label;
            this.icon = icon;
        }

        public String getIcon() {
            return icon;
        }

        public String getLabel() {
            return label;
        }
    }

    private final String id;
    private final String action;
    private final String cluster;
    private final long started = System.currentTimeMillis();
    private volatile long finished;
    private volatile Status status = Status.RUNNING;
    private volatile String message;
    private volatile String jobId;
    private volatile String namespace;
    private volatile String url;
    private volatile long version = RolloutState.UNKNOWN_VERSION;
    private volatile List<Change> changes;
    private volatile boolean newJob;
    private volatile List<String> placementFailures;
    private volatile List<TaskGroup> groups;
    private volatile List<FailedTask> failedTasks;

    NomadRecord(String id, String action, String cluster) {
        this.id = id;
        this.action = action;
        this.cluster = cluster;
    }

    public String getId() {
        return id;
    }

    public String getAction() {
        return action;
    }

    public String getCluster() {
        return cluster;
    }

    public Status getStatus() {
        return status;
    }

    public String getMessage() {
        return message;
    }

    void setMessage(String message) {
        this.message = message;
    }

    void finish(Status status) {
        finish(status, message);
    }

    void finish(Status status, String message) {
        this.status = status;
        this.message = message;
        finished = System.currentTimeMillis();
    }

    public String getJobId() {
        return jobId;
    }

    public String getNamespace() {
        return namespace;
    }

    public String getUrl() {
        return url;
    }

    void setJob(String jobId, String namespace, String url) {
        this.jobId = jobId;
        this.namespace = namespace;
        this.url = url;
    }

    public String getVersion() {
        return version == RolloutState.UNKNOWN_VERSION ? "–" : String.valueOf(version);
    }

    void setVersion(long version) {
        this.version = version;
    }

    public List<Change> getChanges() {
        return changes == null ? List.of() : changes;
    }

    /** False for steps without a plan (promote, rollback). */
    public boolean isPlanned() {
        return changes != null;
    }

    void setPlan(List<Change> changes, boolean newJob) {
        this.changes = List.copyOf(changes);
        this.newJob = newJob;
    }

    public boolean isNewJob() {
        return newJob;
    }

    public List<String> getPlacementFailures() {
        return placementFailures == null ? List.of() : placementFailures;
    }

    void setPlacementFailures(List<String> placementFailures) {
        this.placementFailures = List.copyOf(placementFailures);
    }

    public List<TaskGroup> getGroups() {
        return groups == null ? List.of() : groups;
    }

    void setGroups(List<TaskGroup> groups) {
        this.groups = List.copyOf(groups);
    }

    public List<FailedTask> getFailedTasks() {
        return failedTasks == null ? List.of() : failedTasks;
    }

    void setFailedTasks(List<FailedTask> failedTasks) {
        this.failedTasks = List.copyOf(failedTasks);
    }

    long durationMillis() {
        return (finished == 0 ? System.currentTimeMillis() : finished) - started;
    }

    public String getDuration() {
        return Util.getTimeSpanString(durationMillis());
    }

    @Override
    public String toString() {
        return jobId + ": " + status.getLabel() + (message == null ? "" : " – " + message);
    }
}
