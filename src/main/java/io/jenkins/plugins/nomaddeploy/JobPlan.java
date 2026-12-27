package io.jenkins.plugins.nomaddeploy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import hudson.AbortException;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** A job file, parsed and dry-run by Nomad. */
class JobPlan {
    private final NomadSession session;
    private final ObjectNode job;
    private final JsonNode plan;

    private JobPlan(NomadSession session, ObjectNode job, JsonNode plan) {
        this.session = session;
        this.job = job;
        this.plan = plan;
    }

    static JobPlan create(NomadSession session, JobFileStep step) throws Exception {
        ObjectNode job = step.parseJob(session);
        chooseNamespace(session, step, job);
        session.selectJob(job.path("ID").asText());
        JobPlan plan = new JobPlan(session, job, plan(session, job));
        plan.report();
        return plan;
    }

    /** The step wins over the job file, the job file over the cluster. */
    private static void chooseNamespace(NomadSession session, JobFileStep step, ObjectNode job) {
        String inFile = job.path("Namespace").asText("");
        boolean fileDecides = step.getNamespace() == null && !inFile.isEmpty() && !inFile.equals("default");
        if (fileDecides && !job.path("Namespace").isNull()) {
            session.client.setNamespace(inFile);
        } else {
            job.put("Namespace", session.client.getNamespace());
        }
    }

    private static JsonNode plan(NomadSession session, ObjectNode job) throws Exception {
        try {
            return session.client.plan(job);
        } catch (NomadException e) {
            throw new AbortException(session.mask(e.getMessage()));
        }
    }

    /** Registers the job, unless somebody else changed it since the plan. */
    void register() throws Exception {
        try {
            JsonNode registration =
                    session.client.register(job, plan.path("JobModifyIndex").asLong());
            session.markRegistered(registration.path("EvalID").asText(""));
        } catch (NomadException e) {
            if (e.getMessage().contains("Enforcing job modify index")) {
                throw new AbortException(
                        "Somebody else changed job " + session.state.jobId + " after the plan; run the build again");
            }
            throw e;
        }
    }

    private void report() {
        List<Change> changes =
                Change.of(plan.path("Diff"), session.getSecretVariables().values());
        session.record.setPlan(changes, isNewJob());
        session.state.changed = !plan.path("Diff").path("Type").asText("None").equals("None");
        session.log("Plan for " + session.state.jobId + " in " + session.state.namespace + " on "
                + session.record.getCluster() + ": " + summarize(changes));
        changes.forEach(change -> session.logDetail(change.toString()));
        plan.path("Annotations").path("DesiredTGUpdates").properties().forEach(this::reportUpdates);
        String warnings = plan.path("Warnings").asText("").strip();
        if (!warnings.isEmpty()) {
            session.logDetail("Warning: " + warnings);
        }
        session.reportPlacementFailures(plan.path("FailedTGAllocs"));
    }

    private String summarize(List<Change> changes) {
        if (isNewJob()) {
            return "new job";
        }
        return session.state.changed ? changes.size() + " changed field(s)" : "no changes";
    }

    private boolean isNewJob() {
        return Change.isNewJob(plan.path("Diff"));
    }

    private void reportUpdates(Map.Entry<String, JsonNode> group) {
        String updates = group.getValue().properties().stream()
                .filter(update -> update.getValue().asInt() > 0)
                .map(update -> update.getKey() + " " + update.getValue().asInt())
                .collect(Collectors.joining(", "));
        if (!updates.isEmpty()) {
            session.logDetail("group " + group.getKey() + ": " + updates);
        }
    }
}
