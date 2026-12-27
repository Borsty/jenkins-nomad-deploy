package io.jenkins.plugins.nomaddeploy;

import com.fasterxml.jackson.databind.JsonNode;
import hudson.AbortException;
import java.io.IOException;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/** Follows a registered job until the rollout has a result. */
class RolloutWatcher {
    private static final long POLL_MILLIS = 2000;
    private static final long MAX_OUTAGE_MILLIS = TimeUnit.MINUTES.toMillis(5);
    private static final int TOO_MANY_REQUESTS = 429;

    private final NomadSession session;
    private long lastAnswer = System.currentTimeMillis();

    RolloutWatcher(NomadSession session) {
        this.session = session;
    }

    NomadRecord.Status await() throws Exception {
        session.readVersion();
        if (session.state.evaluationId.isEmpty()) {
            session.record.setMessage("Registered; periodic and parameterized jobs start later");
            return NomadRecord.Status.SUCCESSFUL;
        }
        Optional<NomadRecord.Status> status = checkDespiteOutages();
        while (status.isEmpty()) {
            failAfterDeadline();
            Thread.sleep(POLL_MILLIS);
            status = checkDespiteOutages();
        }
        return status.get();
    }

    private Optional<NomadRecord.Status> checkDespiteOutages() throws Exception {
        try {
            Optional<NomadRecord.Status> status = check();
            lastAnswer = System.currentTimeMillis();
            return status;
        } catch (IOException e) {
            if (isPermanent(e) || System.currentTimeMillis() - lastAnswer > MAX_OUTAGE_MILLIS) {
                throw e;
            }
            session.logProgress("No answer, trying again: " + e.getMessage());
            return Optional.empty();
        }
    }

    private static boolean isPermanent(IOException e) {
        boolean refused = e instanceof NomadException answer
                && answer.getStatus() / 100 == 4
                && answer.getStatus() != TOO_MANY_REQUESTS;
        return refused || e instanceof AbortException;
    }

    private Optional<NomadRecord.Status> check() throws Exception {
        if (session.state.deploymentId.isEmpty() && !isEvaluated()) {
            return Optional.empty();
        }
        RolloutCheck check =
                session.state.deploymentId.isEmpty() ? new AllocationCheck(session) : new DeploymentCheck(session);
        return check.check();
    }

    /** Whether Nomad's scheduler is done with the change; remembers the deployment it created. */
    private boolean isEvaluated() throws Exception {
        JsonNode evaluation = session.client.evaluation(session.state.evaluationId);
        String status = evaluation.path("Status").asText();
        if (status.equals("failed") || status.equals("canceled")) {
            throw new AbortException("Nomad's evaluation is " + status + ": "
                    + evaluation.path("StatusDescription").asText());
        }
        if (!status.equals("complete")) {
            session.logProgress("Evaluation " + status);
            return false;
        }
        session.reportPlacementFailures(evaluation.path("FailedTGAllocs"));
        session.state.deploymentId = evaluation.path("DeploymentID").asText("");
        session.context.saveState();
        return true;
    }

    private void failAfterDeadline() throws AbortException {
        if (System.currentTimeMillis() > session.state.deadline) {
            new FailureReport(session).create();
            throw new AbortException("The rollout of " + session.state.jobId + " was not done after "
                    + session.getTimeoutMinutes() + " minutes. "
                    + String.join("; ", session.record.getPlacementFailures()));
        }
    }
}
