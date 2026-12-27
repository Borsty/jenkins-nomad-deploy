package io.jenkins.plugins.nomaddeploy;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.jvnet.hudson.test.junit.jupiter.JenkinsSessionExtension;

class RestartTest {
    @RegisterExtension
    private final JenkinsSessionExtension sessions = new JenkinsSessionExtension();

    @Test
    void watchesTheRolloutAfterARestart() throws Throwable {
        try (FakeNomad nomad = new FakeNomad()) {
            nomad.on("/v1/deployment/d1", FakeNomad.deployment("running", "Deployment is running", 1, 0, false));
            sessions.then(j -> {
                WorkflowJob job = j.createProject(WorkflowJob.class, "p");
                job.setDefinition(new CpsFlowDefinition(
                        "node { writeFile file: 'j.hcl', text: 'job \"web\" {}'\n echo \"end: ${nomadDeploy(jobFile: 'j.hcl', address: '"
                                + nomad.url() + "').status}\" }",
                        true));
                j.waitForMessage("app: 1/2 healthy", job.scheduleBuild2(0).waitForStart());
            });
            nomad.on("/v1/deployment/d1", FakeNomad.deployment("successful", "done", 2, 0, false));
            sessions.then(j -> {
                WorkflowRun b =
                        j.jenkins.getItemByFullName("p", WorkflowJob.class).getBuildByNumber(1);
                j.assertBuildStatusSuccess(j.waitForCompletion(b));
                j.assertLogContains("watching the rollout again", b);
                j.assertLogContains("end: successful", b);
            });
            assertEquals(1, nomad.bodies("/v1/jobs").size(), "registered only once");
        }
    }
}
