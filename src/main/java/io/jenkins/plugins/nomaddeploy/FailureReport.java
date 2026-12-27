package io.jenkins.plugins.nomaddeploy;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

/** Events and stderr of the failed tasks: usually all one needs to know why a rollout failed. */
class FailureReport {
    private static final int MAX_ALLOCATIONS = 5;
    private static final int LOG_LINES = 50;
    private static final int LOG_BYTES = 10_000;
    private static final int SHORT_ID_LENGTH = 8;
    private static final int NOT_FOUND = 404;

    private final NomadSession session;

    FailureReport(NomadSession session) {
        this.session = session;
    }

    /** Adds the failed tasks to the log and the build page. Never hides the failure itself behind another one. */
    void create() {
        try {
            List<FailedTask> tasks = new ArrayList<>();
            for (JsonNode allocation : failedAllocations()) {
                for (Map.Entry<String, JsonNode> task :
                        allocation.path("TaskStates").properties()) {
                    tasks.add(describe(allocation, task.getKey(), task.getValue()));
                }
            }
            tasks.forEach(this::log);
            session.record.setFailedTasks(tasks);
        } catch (IOException e) {
            session.log("Cannot read the failed allocations: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private List<JsonNode> failedAllocations() throws IOException, InterruptedException {
        boolean deployed = !session.state.deploymentId.isEmpty();
        JsonNode allocations = deployed
                ? session.client.deploymentAllocations(session.state.deploymentId)
                : session.client.jobAllocations(session.state.jobId);
        return StreamSupport.stream(allocations.spliterator(), false)
                .filter(allocation -> allocation.path("JobVersion").asLong() == session.state.version)
                .filter(allocation -> hasFailed(allocation)
                        || deployed
                                && !allocation
                                        .path("DeploymentStatus")
                                        .path("Healthy")
                                        .asBoolean())
                .limit(MAX_ALLOCATIONS)
                .toList();
    }

    private static boolean hasFailed(JsonNode allocation) {
        return allocation.path("ClientStatus").asText().equals("failed");
    }

    private FailedTask describe(JsonNode allocation, String task, JsonNode taskState) throws InterruptedException {
        String id = allocation.path("ID").asText();
        String events = StreamSupport.stream(taskState.path("Events").spliterator(), false)
                .map(event -> event.path("Type").asText() + ": "
                        + event.path("DisplayMessage").asText())
                .collect(Collectors.joining("\n"));
        return new FailedTask(
                task,
                id.substring(0, Math.min(SHORT_ID_LENGTH, id.length())) + " on "
                        + allocation.path("NodeName").asText(),
                session.mask(events),
                session.mask(readStderr(id, task)));
    }

    private String readStderr(String allocationId, String task) throws InterruptedException {
        try {
            return Text.lastLines(session.client.stderrTail(allocationId, task, LOG_BYTES), LOG_LINES);
        } catch (IOException e) {
            boolean neverStarted = e instanceof NomadException answer && answer.getStatus() == NOT_FOUND;
            return neverStarted ? "" : "(not readable: " + e.getMessage() + ")";
        }
    }

    private void log(FailedTask task) {
        session.log("Task " + task.getName() + " in allocation " + task.getAllocation() + ":");
        task.getEvents().lines().forEach(session::logDetail);
        if (!task.getStderr().isEmpty()) {
            session.logDetail("stderr:");
            task.getStderr().lines().forEach(line -> session.logDetail("  " + line));
        }
    }
}
