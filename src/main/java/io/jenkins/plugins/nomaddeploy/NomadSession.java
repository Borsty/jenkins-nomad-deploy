package io.jenkins.plugins.nomaddeploy;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.jenkinsci.plugins.workflow.steps.StepContext;

/** The running step: its connection to Nomad, its build record, its state and its log. */
class NomadSession {
    final StepContext context;
    final NomadClient client;
    final NomadRecord record;
    final RolloutState state;
    private final NomadStep step;
    private final Map<String, String> secretVariables;
    private final PrintStream log;
    private String lastProgress = "";
    private ArrayList<Map<String, Object>> canaries = new ArrayList<>();

    NomadSession(NomadStep step, StepContext context, NomadRecord record, RolloutState state) throws Exception {
        this.step = step;
        this.context = context;
        this.record = record;
        this.state = state;
        client = step.createClient(context);
        secretVariables = step.readSecrets(context);
        log = context.get(hudson.model.TaskListener.class).getLogger();
        if (state.registered) {
            client.setNamespace(state.namespace);
        }
    }

    Map<String, String> getSecretVariables() {
        return secretVariables;
    }

    int getTimeoutMinutes() {
        return step.getTimeoutMinutes();
    }

    void log(String line) {
        log.println("[Nomad] " + mask(line));
    }

    void logDetail(String line) {
        log.println("  " + mask(line));
    }

    /** Logs a line unless it is the same as the last time. */
    void logProgress(String line) {
        if (!line.equals(lastProgress)) {
            log(line);
            lastProgress = line;
        }
    }

    String mask(String text) {
        return Text.mask(text, secretVariables.values());
    }

    void setCanaries(ArrayList<Map<String, Object>> canaries) {
        this.canaries = canaries;
        canaries.forEach(canary -> logDetail(
                "canary of group " + canary.get("group") + " on " + canary.get("node") + ": " + canary.get("ports")));
    }

    void selectJob(String jobId) {
        state.jobId = jobId;
        state.namespace = client.getNamespace();
        state.url = client.jobUrl(jobId);
        record.setJob(jobId, state.namespace, state.url);
    }

    /** From here on a restarted Jenkins only watches the rollout. */
    void markRegistered(String evaluationId) throws IOException, InterruptedException {
        state.evaluationId = evaluationId;
        state.registered = true;
        state.deadline = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(getTimeoutMinutes());
        context.saveState();
        readVersion();
        log("Rolling out " + state.jobId + " version " + state.version + ": " + state.url);
    }

    void readVersion() throws IOException, InterruptedException {
        if (state.version == RolloutState.UNKNOWN_VERSION) {
            state.version = client.job(state.jobId).path("Version").asLong();
        }
        record.setVersion(state.version);
    }

    void reportPlacementFailures(JsonNode failedGroups) {
        List<String> failures = PlacementFailures.describe(failedGroups);
        if (!failures.equals(record.getPlacementFailures())) {
            failures.forEach(this::logDetail);
            record.setPlacementFailures(failures);
        }
    }

    /** What the pipeline gets as the return value of the step. */
    Map<String, Object> result() {
        Map<String, Object> result = new HashMap<>();
        result.put("status", record.getStatus().name().toLowerCase(Locale.ROOT));
        result.put("jobId", state.jobId);
        result.put("namespace", state.namespace);
        result.put("changed", state.changed);
        result.put("changes", record.getChanges().size());
        result.put("version", (int) state.version);
        result.put("deploymentId", state.deploymentId);
        result.put("canaries", canaries);
        result.put("url", state.url);
        result.put("durationMillis", record.durationMillis());
        return result;
    }
}
