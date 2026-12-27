package io.jenkins.plugins.nomaddeploy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import hudson.model.Item;
import java.net.URL;
import java.util.List;
import jenkins.model.Jenkins;
import org.htmlunit.HttpMethod;
import org.htmlunit.WebRequest;
import org.htmlunit.WebResponse;
import org.jenkinsci.plugins.workflow.cps.CpsFlowDefinition;
import org.jenkinsci.plugins.workflow.job.WorkflowJob;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class LiveTest {
    private static final Deployment.Target WEB = new Deployment.Target("test", "default", "web");

    private JenkinsRule j;
    private FakeNomad nomad;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        j = rule;
        nomad = new FakeNomad()
                .on("/v1/deployment/d1", FakeNomad.deployment("successful", "done", 2, 0, false))
                .on("/v1/job/web/summary", "{\"Summary\":{\"app\":{\"Running\":2}}}")
                .on("/v1/job/web/deployment", "null")
                .on("/v1/job/web", web(4, "web:1.2652.7", 2));
        NomadConfiguration.get().setClusters(List.of(new NomadCluster("test", nomad.url())));
    }

    @AfterEach
    void tearDown() {
        nomad.close();
    }

    private static String web(int version, String image, int count) {
        return """
                {"ID":"web","Type":"service","Status":"running","Version":%d,"CreateIndex":3,"ModifyIndex":%d,"Stop":false,
                 "TaskGroups":[{"Name":"app","Count":%d,"Tasks":[
                   {"Name":"proxy","Lifecycle":{"Hook":"prestart"},"Config":{"image":"envoy:9"}},
                   {"Name":"srv","Config":{"image":"registry:5000/%s","command":"run"}}]}]}""".formatted(version, version, count, image);
    }

    private WorkflowJob deploy(String name) throws Exception {
        WorkflowJob job = j.jenkins.getItemByFullName(name, WorkflowJob.class);
        if (job == null) {
            job = j.createProject(WorkflowJob.class, name);
            job.setDefinition(new CpsFlowDefinition(
                    "node { writeFile file: 'web.nomad.hcl', text: 'job \"web\" {}'\n nomadDeploy 'web.nomad.hcl' }",
                    true));
        }
        j.buildAndAssertSuccess(job);
        return job;
    }

    private WebResponse status(JenkinsRule.WebClient client, WorkflowJob job, String cluster) throws Exception {
        WebRequest request = new WebRequest(
                new URL(j.getURL(), job.getUrl() + "nomad-live/status?cluster=" + cluster), HttpMethod.POST);
        client.addCrumb(request);
        return client.withThrowExceptionOnFailingStatusCode(false)
                .getPage(request)
                .getWebResponse();
    }

    /** What the table says about the only job, without the 10 seconds for which an answer counts as fresh. */
    private static LiveRow row(WorkflowJob job) throws Exception {
        LiveJob live = LiveJob.read(
                new NomadClient(
                        HttpCall::send, NomadConfiguration.get().getClusters().get(0), null),
                WEB,
                DeploymentHistory.get());
        return new LiveRow(job, WEB, live);
    }

    @Test
    void showsVersionBuildAndStatusOnTheJobPage() throws Exception {
        WorkflowJob job = deploy("shop");
        assertTrue(j.createWebClient().getPage(job).asNormalizedText().contains("Live on Nomad"));
        String html = status(j.createWebClient(), job, "test").getContentAsString();
        assertTrue(html.contains("<td>1.2652.7</td>"), "tag without the one of the sidecar: " + html);
        assertTrue(html.contains("job/shop/1/\">#1</a>") && html.contains("2/2"), html);
        assertFalse(html.contains("<img"), html);
        assertEquals(404, status(j.createWebClient(), job, "other").getStatusCode());
    }

    @Test
    void findsTheBuildAfterScalingAndRollback() throws Exception {
        WorkflowJob job = deploy("shop");
        nomad.on("/v1/job/web", web(5, "web:1.2652.8", 2));
        deploy("shop");
        assertEquals("#2", row(job).getBuildName());

        nomad.on("/v1/job/web", web(6, "web:1.2652.8", 9));
        assertEquals("#2", row(job).getBuildName(), "scaled");
        assertEquals("Partly running", row(job).getStatus());

        nomad.on(
                "/v1/job/web",
                web(7, "web:1.2652.7", 2).replace("\"image\":\"registry:5000/web:1.2652.7\",\"command\":\"run\"", """
                                "command":"run","image":"registry:5000/web:1.2652.7\""""));
        assertEquals("#1", row(job).getBuildName(), "same content in another order");
        assertEquals("rolled back from #2", row(job).getNote());

        nomad.on("/v1/job/web", web(8, "web:by-hand", 2));
        assertTrue(row(job).isWithoutOrigin());
        assertEquals("by-hand", row(job).getRelease());
    }

    @Test
    void namesTheOtherJobOnlyToThoseWhoMaySeeIt() throws Exception {
        WorkflowJob develop = deploy("develop");
        deploy("feature");
        assertEquals("feature #1", row(develop).getBuildName());

        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(new MockAuthorizationStrategy()
                .grant(Jenkins.READ)
                .everywhere()
                .toEveryone()
                .grant(Item.READ)
                .onItems(develop)
                .to("dev"));
        JenkinsRule.WebClient client = j.createWebClient();
        client.login("dev");
        String html = status(client, develop, "test").getContentAsString();
        assertTrue(html.contains("another job #1") && !html.contains("feature"), html);
        client.login("stranger");
        assertEquals(404, status(client, develop, "test").getStatusCode());
    }

    @Test
    void showsRolloutsAndProblems() throws Exception {
        WorkflowJob job = deploy("shop");
        String deployment = """
                {"JobVersion":4,"JobCreateIndex":3,"Status":"%s","TaskGroups":{"app":
                 {"DesiredTotal":2,"HealthyAllocs":1,"DesiredCanaries":%d,"Promoted":false}}}""";
        nomad.on("/v1/job/web/deployment", deployment.formatted("running", 0));
        assertEquals("Rolling out 1/2", row(job).getStatus() + " " + row(job).getInstances());
        nomad.on("/v1/job/web/deployment", deployment.formatted("running", 1));
        assertEquals("Canary, not promoted yet", row(job).getStatus());
        nomad.on("/v1/job/web/deployment", deployment.formatted("failed", 0));
        assertEquals("Rollout failed", row(job).getStatus());
        nomad.on(
                "/v1/job/web/deployment",
                deployment.formatted("failed", 0).replace("\"JobVersion\":4", "\"JobVersion\":3"));
        assertEquals("Running", row(job).getStatus(), "the failed one was another version");
        nomad.on("/v1/job/web/summary", "{\"Summary\":{\"app\":{\"Running\":0}}}");
        assertEquals("Not running", row(job).getStatus());
        nomad.on("/v1/job/web", web(4, "web:1", 2).replace("\"Stop\":false", "\"Stop\":true"));
        assertEquals("Stopped", row(job).getStatus());
        nomad.on("/v1/job/web", "HTTP 404 job not found");
        assertEquals("Not in Nomad", row(job).getStatus());
    }

    @Test
    void showsAnUnreachableCluster() throws Exception {
        WorkflowJob job = deploy("shop");
        nomad.close();
        String html = status(j.createWebClient(), job, "test").getContentAsString();
        assertTrue(html.contains("Jenkins cannot reach this cluster") && html.contains("Unknown"), html);
    }

    @Test
    void canBeTurnedOff() throws Exception {
        WorkflowJob job = deploy("shop");
        NomadConfiguration.get().setShowOnJobPages(false);
        assertFalse(j.createWebClient().getPage(job).asNormalizedText().contains("Live on Nomad"));
        assertEquals(404, status(j.createWebClient(), job, "test").getStatusCode());
    }

    @Test
    void remembersDeploymentsAfterRenamingAndForgetsOldOnes() throws Exception {
        WorkflowJob job = deploy("shop");
        job.renameTo("store");
        assertEquals("#1", row(job).getBuildName());

        JsonNode other = NomadClient.JSON.readTree(web(5, "web:2", 2));
        DeploymentHistory.get().add(new Deployment(WEB, other, "deleted", 1));
        for (int i = 1; i <= 20; i++) {
            DeploymentHistory.get().add(new Deployment(WEB, other, "busy", i));
        }
        assertEquals(List.of(), DeploymentHistory.get().targetsOf("deleted"));
        assertEquals(List.of(WEB), DeploymentHistory.get().targetsOf("store"), "still exists");
        assertEquals(List.of(WEB), new DeploymentHistory().targetsOf("store"), "read from the file");
    }
}
