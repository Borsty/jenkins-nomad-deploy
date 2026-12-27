package io.jenkins.plugins.nomaddeploy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cloudbees.plugins.credentials.CredentialsScope;
import com.cloudbees.plugins.credentials.SystemCredentialsProvider;
import hudson.model.Result;
import hudson.util.Secret;
import java.util.List;
import java.util.Map;
import org.htmlunit.html.HtmlPage;
import org.jenkinsci.plugins.plaincredentials.impl.StringCredentialsImpl;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.jenkinsci.plugins.workflow.job.WorkflowRun;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class NomadStepsTest {
    private static final String TOKEN = "0a1b2c3d-token";

    private JenkinsRule j;
    private FakeNomad nomad;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        j = rule;
        nomad = new FakeNomad();
        credentials("nomad-token", TOKEN + "\n");
        credentials("db", "hunter22");
        NomadCluster cluster = new NomadCluster("test", nomad.url() + "/");
        cluster.setCredentialsId("nomad-token");
        NomadConfiguration.get().setClusters(List.of(cluster));
    }

    @AfterEach
    void tearDown() {
        nomad.close();
    }

    private void credentials(String id, String secret) throws Exception {
        SystemCredentialsProvider.getInstance()
                .getCredentials()
                .add(new StringCredentialsImpl(CredentialsScope.GLOBAL, id, "", Secret.fromString(secret)));
        SystemCredentialsProvider.getInstance().save();
    }

    private WorkflowRun run(Result expected, String script) throws Exception {
        WorkflowJob job = j.createProject(WorkflowJob.class);
        job.setDefinition(new CpsFlowDefinition(
                "node {\n writeFile file: 'web.nomad.hcl', text: 'variable \"image\" {}\\nvariable \"pw\" {}\\njob \"web\" {}'\n"
                        + script + "\n}",
                true));
        return j.buildAndAssertStatus(expected, job);
    }

    @Test
    void deploysAndReports() throws Exception {
        nomad.on(
                "/v1/deployment/d1",
                FakeNomad.deployment("running", "Deployment is running", 1, 0, false),
                FakeNomad.deployment("successful", "Deployment completed successfully", 2, 0, false));
        WorkflowRun b = run(Result.SUCCESS, """
                def tag = '2'
                def r = nomadDeploy jobFile: 'web.nomad.hcl', cluster: 'test', vars: [image: "web:${tag}"], secretVars: [pw: 'db']
                echo "${r.status} v${r.version} ${r.deploymentId} changed=${r.changed}"
                """);
        j.assertLogContains("successful v4 d1 changed=true", b);
        j.assertLogContains("app › srv › Config › image: \"web:1\" → \"web:2\"", b);
        j.assertLogContains("app: 1/2 healthy", b);
        j.assertLogNotContains("new-secret", b);
        j.assertLogNotContains("hunter22", b);
        String parse = nomad.bodies("/v1/jobs/parse").get(0);
        assertTrue(parse.contains("image = \\\"web:2\\\"\\npw = \\\"hunter22\\\""), parse);
        String register = nomad.bodies("/v1/jobs").get(0);
        assertTrue(register.contains("\"EnforceIndex\":true,\"JobModifyIndex\":7"), register);
        assertTrue(nomad.requests.stream().allMatch(r -> TOKEN.equals(r.token())), "trimmed token on every request");

        HtmlPage page = j.createWebClient().getPage(b, "nomad-deploy");
        String text = page.asNormalizedText();
        assertTrue(text.contains("web:2") && text.contains("Successful"), text);
        assertFalse(text.contains("new-secret"), text);
        assertTrue(j.createWebClient().getPage(b).asNormalizedText().contains("nomadDeploy"));
    }

    @Test
    void failedRolloutShowsWhy() throws Exception {
        nomad.on("/v1/deployment/d1", FakeNomad.deployment("failed", "Failed due to progress deadline", 0, 0, false));
        nomad.on("/v1/deployment/allocations/d1", """
                [{"ID":"12345678-aaaa","NodeName":"n1","ClientStatus":"failed","JobVersion":4,
                  "TaskStates":{"srv":{"Events":[{"Type":"Terminated","DisplayMessage":"Exit Code: 1"}]}}}]""");
        nomad.on("/v1/client/fs/logs/12345678-aaaa", "boom <b>hunter22</b>\n");
        WorkflowRun b = run(Result.FAILURE, "nomadDeploy jobFile: 'web.nomad.hcl', secretVars: [pw: 'db']");
        j.assertLogContains("Terminated: Exit Code: 1", b);
        j.assertLogContains("boom <b>****</b>", b);
        j.assertLogContains("ERROR: The deployment of web failed: Failed due to progress deadline", b);
        assertTrue(j.createWebClient()
                .getPage(b, "nomad-deploy")
                .asNormalizedText()
                .contains("boom <b>****</b>"));
    }

    @Test
    void canaryIsTestedThenPromoted() throws Exception {
        nomad.on("/v1/deployment/d1", FakeNomad.deployment("running", "needs promotion", 1, 1, false));
        nomad.on("/v1/deployment/promote/d1", "{\"EvalID\":\"e1\"}");
        nomad.on("/v1/deployment/allocations/d1", """
                [{"ID":"old","ClientStatus":"running","DeploymentStatus":{"Canary":false,"Healthy":true}},
                 {"ID":"dead","ClientStatus":"failed","DeploymentStatus":{"Canary":true,"Healthy":false}},
                 {"ID":"new","ClientStatus":"running","DeploymentStatus":{"Canary":true,"Healthy":true}}]""");
        nomad.on("/v1/allocation/new", """
                {"ID":"new","TaskGroup":"app","NodeName":"n1","AllocatedResources":{"Shared":{"Ports":[
                  {"Label":"http","Value":23412,"To":8080,"HostIP":"10.0.0.5"},
                  {"Label":"admin","Value":23413,"To":0,"HostIP":"fd00::5"}]}}}""");
        WorkflowJob job = j.createProject(WorkflowJob.class);
        job.setDefinition(new CpsFlowDefinition("""
                node {
                  writeFile file: 'j.hcl', text: 'job "web" {}'
                  def r = nomadDeploy 'j.hcl'
                  echo "status=${r.status} at ${r.canaries*.ports}"
                  semaphoreless = true
                  nomadPromote r.deploymentId
                }""".replace("  semaphoreless = true\n", ""), true));
        WorkflowRun b = job.scheduleBuild2(0).waitForStart();
        j.waitForMessage("Promoted the canaries of web", b);
        nomad.on("/v1/deployment/d1", FakeNomad.deployment("successful", "done", 2, 1, true));
        j.assertBuildStatusSuccess(j.waitForCompletion(b));
        j.assertLogContains("status=awaiting_promotion at [[http:10.0.0.5:23412, admin:[fd00::5]:23413]]", b);
        assertEquals(1, nomad.bodies("/v1/deployment/promote/d1").size());
    }

    @Test
    void rollsBackToNewestStableVersion() throws Exception {
        nomad.on("/v1/job/web/versions", """
                {"Versions":[{"Version":4,"Stable":true},{"Version":3,"Stable":false},{"Version":2,"Stable":true}]}""");
        nomad.on("/v1/job/web/revert", "{\"EvalID\":\"e1\"}");
        nomad.on("/v1/deployment/d1", FakeNomad.deployment("successful", "done", 2, 0, false));
        run(Result.SUCCESS, "nomadRollback jobId: 'web'");
        assertEquals(List.of("{\"JobID\":\"web\",\"JobVersion\":2}"), nomad.bodies("/v1/job/web/revert"));
    }

    @Test
    void stepViewsShowTheMainArgument() {
        assertEquals(
                "web.nomad.hcl → prod",
                new NomadPlanStep.DescriptorImpl()
                        .argumentsToString(Map.of("jobFile", "web.nomad.hcl", "cluster", "prod")));
    }

    @Test
    void planChangesNothing() throws Exception {
        WorkflowRun b = run(Result.SUCCESS, "echo \"changes=${nomadPlan('web.nomad.hcl').changes}\"");
        j.assertLogContains("changes=2", b);
        assertTrue(nomad.bodies("/v1/jobs").isEmpty());
    }

    @Test
    void clusterVariablesAreDefaultsForEveryJob() throws Exception {
        NomadCluster cluster = new NomadCluster("vars", nomad.url());
        cluster.setVars(List.of(
                new ClusterVariable("image", "web:default"),
                new ClusterVariable("pw", "from-cluster"),
                new ClusterVariable("spring_profile", "prod")));
        NomadConfiguration.get().setClusters(List.of(cluster));

        WorkflowRun b = run(Result.SUCCESS, "nomadPlan jobFile: 'web.nomad.hcl', vars: [image: 'web:2']");
        j.assertLogContains("The step overrides the cluster variable \"image\"", b);
        j.assertLogContains("Cluster variable pw = from-cluster", b);
        j.assertLogContains("declares no variable \"spring_profile\", ignoring", b);
        run(
                Result.SUCCESS,
                "writeFile file: 'v.hcl', text: 'image = \"web:3\"'\n nomadPlan jobFile: 'web.nomad.hcl', varFiles: ['v.hcl']");
        run(Result.SUCCESS, "writeFile file: 'j.json', text: '{\"ID\":\"web\"}'\n nomadPlan 'j.json'");

        List<String> parsed = nomad.bodies("/v1/jobs/parse");
        assertEquals(2, parsed.size());
        assertTrue(parsed.get(0).contains("\"image = \\\"web:2\\\"\\npw = \\\"from-cluster\\\"\\n\""), parsed.get(0));
        assertTrue(parsed.get(1).contains("\"image = \\\"web:3\\\"\\npw = \\\"from-cluster\\\"\\n\""), parsed.get(1));
    }

    @Test
    void userErrorsAreClear() throws Exception {
        j.assertLogContains(
                "declares no variable \"imge\"",
                run(Result.FAILURE, "nomadPlan jobFile: 'web.nomad.hcl', vars: [imge: 'x']"));
        j.assertLogContains(
                "No Nomad cluster named \"prod\". Configured in Manage Jenkins » Nomad clusters: [test]",
                run(Result.FAILURE, "nomadPlan jobFile: 'web.nomad.hcl', cluster: 'prod'"));
        j.assertLogContains(
                "Pass either cluster or address",
                run(Result.FAILURE, "nomadPlan jobFile: 'web.nomad.hcl', cluster: 'test', address: 'http://evil'"));
        nomad.on("/v1/jobs", "HTTP 500 Enforcing job modify index 7: job exists with conflicting job modify index: 9");
        j.assertLogContains("Somebody else changed job web", run(Result.FAILURE, "nomadDeploy 'web.nomad.hcl'"));
    }

    @Test
    void survivesShortOutages() throws Exception {
        nomad.on("/v1/deployment/d1", "HTTP 503 no leader", FakeNomad.deployment("successful", "done", 2, 0, false));
        j.assertLogContains("No answer, trying again", run(Result.SUCCESS, "nomadDeploy 'web.nomad.hcl'"));
    }

    @Test
    void batchJobFailure() throws Exception {
        nomad.on("/v1/evaluation/e1", "{\"Status\":\"complete\",\"DeploymentID\":\"\"}");
        String alloc = """
                [{"ID":"12345678-aaaa","TaskGroup":"app","ClientStatus":"%s","DesiredStatus":"run","JobVersion":4,"TaskStates":{}}]""";
        nomad.on("/v1/job/web/allocations", alloc.formatted("running"), alloc.formatted("complete"));
        run(Result.SUCCESS, "nomadDeploy jobFile: 'web.nomad.hcl', waitForCompletion: true");
        nomad.on("/v1/job/web/allocations", alloc.formatted("running"), alloc.formatted("failed"));
        j.assertLogContains(
                "1 allocation(s) of web failed",
                run(Result.FAILURE, "nomadDeploy jobFile: 'web.nomad.hcl', waitForCompletion: true"));
    }
}
