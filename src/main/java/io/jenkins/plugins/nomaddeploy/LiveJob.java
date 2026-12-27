package io.jenkins.plugins.nomaddeploy;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/** What runs of a Nomad job right now, and which build it comes from. */
class LiveJob {
    enum State {
        RUNNING("Running", "symbol-status-blue"),
        PARTLY_RUNNING("Partly running", "symbol-status-yellow"),
        NOT_RUNNING("Not running", "symbol-status-red"),
        ROLLING_OUT("Rolling out", "symbol-status-nobuilt-anime"),
        CANARY("Canary, not promoted yet", "symbol-status-yellow"),
        ROLLOUT_FAILED("Rollout failed", "symbol-status-red"),
        STOPPED("Stopped", "symbol-status-aborted"),
        SCHEDULED("Scheduled", "symbol-status-blue"),
        FINISHED("Finished", "symbol-status-blue"),
        FAILED("Failed", "symbol-status-red"),
        MISSING("Not in Nomad", "symbol-status-red"),
        UNKNOWN("Unknown", "symbol-status-disabled");

        final String label;
        final String icon;

        State(String label, String icon) {
            this.label = label;
            this.icon = icon;
        }
    }

    private static final Set<String> BATCH_TYPES = Set.of("batch", "sysbatch");
    private static final Set<String> ENDED_DEPLOYMENT = Set.of("successful", "failed", "cancelled");

    final long readAt = System.currentTimeMillis();
    State state = State.UNKNOWN;
    /** Such as {@code 2/2}; empty for jobs without a fixed number of instances. */
    String instances = "";

    String release = "";
    String url;
    String error;
    Optional<Deployment> origin = Optional.empty();
    /** The newer deployment that is not live any more. */
    Optional<Deployment> rolledBackFrom = Optional.empty();

    private LiveJob() {}

    static LiveJob unknown(String error) {
        LiveJob live = new LiveJob();
        live.error = error;
        return live;
    }

    static LiveJob read(NomadClient client, Deployment.Target target, DeploymentHistory history)
            throws IOException, InterruptedException {
        LiveJob live = new LiveJob();
        live.url = client.jobUrl(target.nomadJob());
        try {
            JsonNode job = client.job(target.nomadJob());
            live.release = release(job);
            live.readState(
                    job,
                    client.summary(target.nomadJob()),
                    currentDeployment(job, client.latestDeployment(target.nomadJob())));
            live.origin = history.findOrigin(target, job);
            live.rolledBackFrom =
                    live.origin.flatMap(o -> history.findNewest(target).filter(newest -> newest != o));
        } catch (NomadException e) {
            if (e.getStatus() != HttpURLConnection.HTTP_NOT_FOUND) {
                throw e;
            }
            live.state = State.MISSING;
        }
        return live;
    }

    private static JsonNode currentDeployment(JsonNode job, JsonNode latest) {
        boolean isCurrent =
                latest.path("JobVersion").asLong(-1) == job.path("Version").asLong()
                        && latest.path("JobCreateIndex").asLong()
                                == job.path("CreateIndex").asLong();
        return isCurrent ? latest : latest.path("none");
    }

    private void readState(JsonNode job, JsonNode summary, JsonNode deployment) {
        if (job.path("Stop").asBoolean()) {
            state = State.STOPPED;
        } else if (BATCH_TYPES.contains(job.path("Type").asText())) {
            state = batchState(job, summary);
        } else if (deployment.hasNonNull("Status")
                && !ENDED_DEPLOYMENT.contains(deployment.path("Status").asText())) {
            state = isWaitingForPromotion(deployment) ? State.CANARY : State.ROLLING_OUT;
            instances = count(
                    sum(deployment.path("TaskGroups"), "HealthyAllocs"),
                    sum(deployment.path("TaskGroups"), "DesiredTotal"));
        } else {
            readInstances(job, summary);
            if (deployment.path("Status").asText().equals("failed")) {
                state = State.ROLLOUT_FAILED;
            }
        }
    }

    private static State batchState(JsonNode job, JsonNode summary) {
        if (job.hasNonNull("Periodic") || job.hasNonNull("ParameterizedJob")) {
            return State.SCHEDULED;
        }
        if (!job.path("Status").asText().equals("dead")) {
            return State.RUNNING;
        }
        boolean hasOnlyFailed =
                sum(summary.path("Summary"), "Complete") == 0 && sum(summary.path("Summary"), "Failed") > 0;
        return hasOnlyFailed ? State.FAILED : State.FINISHED;
    }

    private static boolean isWaitingForPromotion(JsonNode deployment) {
        for (JsonNode group : deployment.path("TaskGroups")) {
            if (group.path("DesiredCanaries").asInt() > 0
                    && !group.path("Promoted").asBoolean()) {
                return true;
            }
        }
        return false;
    }

    private void readInstances(JsonNode job, JsonNode summary) {
        JsonNode groups = summary.path("Summary");
        int running = sum(groups, "Running");
        int desired = job.path("Type").asText().equals("system")
                ? running + sum(groups, "Starting") + sum(groups, "Queued") // one per node
                : sum(job.path("TaskGroups"), "Count");
        instances = count(running, desired);
        if (running >= desired) {
            state = desired == 0 ? State.STOPPED : State.RUNNING;
        } else {
            state = running == 0 ? State.NOT_RUNNING : State.PARTLY_RUNNING;
        }
    }

    private static String count(int some, int all) {
        return some + "/" + all;
    }

    private static int sum(JsonNode groups, String field) {
        int sum = 0;
        for (JsonNode group : groups) {
            sum += group.path(field).asInt();
        }
        return sum;
    }

    /** The image tags without those of sidecars and init tasks, else the version in Nomad. */
    private static String release(JsonNode job) {
        Set<String> tags = new TreeSet<>();
        for (JsonNode group : job.path("TaskGroups")) {
            for (JsonNode task : group.path("Tasks")) {
                String image = task.path("Config").path("image").asText("").replaceAll("@.*", "");
                int colon = image.indexOf(':', image.lastIndexOf('/') + 1);
                if (colon > 0 && !task.hasNonNull("Lifecycle")) {
                    tags.add(image.substring(colon + 1));
                }
            }
        }
        return tags.isEmpty() ? "Version " + job.path("Version").asLong() : String.join(", ", tags);
    }
}
