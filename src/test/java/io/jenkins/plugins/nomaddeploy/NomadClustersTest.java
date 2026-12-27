package io.jenkins.plugins.nomaddeploy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URL;
import java.util.List;
import jenkins.model.Jenkins;
import org.htmlunit.HttpMethod;
import org.htmlunit.WebRequest;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.MockAuthorizationStrategy;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class NomadClustersTest {
    private static final String NODES = """
            [{"ID":"n1","Name":"node-1","Datacenter":"dc1","Version":"2.1.1","Status":"ready","SchedulingEligibility":"eligible",
              "NodeResources":{"Cpu":{"CpuShares":4200},"Memory":{"MemoryMB":4096}},
              "ReservedResources":{"Cpu":{"CpuShares":200},"Memory":{"MemoryMB":0}}},
             {"ID":"n2","Name":"node-2","Datacenter":"dc1","Version":"2.1.1","Status":"down","SchedulingEligibility":"eligible",
              "NodeResources":{"Cpu":{"CpuShares":4000},"Memory":{"MemoryMB":4096}},"ReservedResources":null}]""";
    private static final String ALLOCATIONS = """
            [{"NodeID":"n1","AllocatedResources":{
               "Tasks":{"migrate":{"Cpu":{"CpuShares":1500},"Memory":{"MemoryMB":512}},
                        "app":{"Cpu":{"CpuShares":900},"Memory":{"MemoryMB":3800}},
                        "proxy":{"Cpu":{"CpuShares":100},"Memory":{"MemoryMB":100}}},
               "TaskLifecycles":{"migrate":{"Hook":"prestart","Sidecar":false},"app":null,
                                 "proxy":{"Hook":"prestart","Sidecar":true}}}}]""";

    private JenkinsRule j;
    private FakeNomad nomad;

    @BeforeEach
    void setUp(JenkinsRule rule) throws Exception {
        j = rule;
        nomad = new FakeNomad()
                .on("/v1/status/leader", "\"10.0.0.1:4647\"")
                .on("/v1/jobs", "[{\"Status\":\"running\"},{\"Status\":\"running\"},{\"Status\":\"dead\"}]")
                .on("/v1/nodes", NODES)
                .on("/v1/allocations", ALLOCATIONS)
                .on("/v1/client/stats", """
                        {"CPUTicksConsumed":2100,"Memory":{"Used":1073741824,"Total":4294967296}}""");
        NomadConfiguration.get().setClusters(List.of(new NomadCluster("prod", nomad.url())));
    }

    @AfterEach
    void tearDown() {
        nomad.close();
    }

    private String status(String cluster) throws Exception {
        WebRequest request =
                new WebRequest(new URL(j.getURL(), "manage/nomad-clusters/status?cluster=" + cluster), HttpMethod.POST);
        JenkinsRule.WebClient client = j.createWebClient();
        client.addCrumb(request);
        return client.getPage(request).getWebResponse().getContentAsString();
    }

    @Test
    void readsTheLoadLikeTheScheduler() throws Exception {
        ClusterStatus status =
                ClusterStatus.read(NomadConfiguration.get().getClusters().get(0));
        assertEquals("1 dead, 2 running", status.getJobs());
        assertEquals(1, status.getReadyNodes());
        NodeStatus node = status.getNodes().get(0);
        assertEquals("1.6 / 4.0 GHz", node.getReservedCpu().getText(), "prestart ends before the app starts");
        assertEquals("3.8 / 4.0 GiB", node.getReservedMemory().getText());
        assertTrue(node.getReservedMemory().isHigh());
        assertEquals(50, node.getUsedCpu().getPercent());
        assertEquals(25, node.getUsedMemory().getPercent());
        assertEquals(
                "1.6 / 4.0 GHz", status.getTotals().get("CPU reserved").getText(), "without the node that is down");
        assertTrue(nomad.requests.stream()
                .filter(r -> r.path().equals("/v1/jobs"))
                .allMatch(r -> r.query().contains("namespace=*")));
    }

    @Test
    void showsTheStatus() throws Exception {
        String html = status("prod");
        assertTrue(html.contains("10.0.0.1:4647") && html.contains("1 of 2"), html);
        assertTrue(html.contains("<svg class=\"icon-sm\"") && !html.contains("<img"), "icons: " + html);
        assertTrue(html.contains("node-1") && html.contains("width=\"40%\""), html);
        assertTrue(j.createWebClient()
                .goTo("manage")
                .asNormalizedText()
                .contains("Status and load of the Nomad clusters"));
        HtmlPage page = j.createWebClient().goTo("manage/nomad-clusters");
        assertTrue(page.asNormalizedText().contains(nomad.url()));
        long breadcrumbs = page.querySelectorAll(".jenkins-breadcrumbs__list-item").stream()
                .filter(item -> item.getTextContent().contains("Nomad clusters"))
                .count();
        assertEquals(1, breadcrumbs);
    }

    @Test
    void showsWhatTheTokenMaySee() throws Exception {
        nomad.on("/v1/nodes", "HTTP 403 Permission denied <b>");
        String html = status("prod");
        assertTrue(html.contains("Cannot show the nodes: Nomad answered HTTP 403"), html);
        assertTrue(html.contains("2 running"), html);
        assertFalse(html.contains("<b>"), html);
    }

    @Test
    void oneSilentNodeDoesNotHideTheRest() throws Exception {
        nomad.on("/v1/client/stats", "HTTP 500 No path to node");
        String html = status("prod");
        assertTrue(html.contains("width=\"40%\"") && !html.contains("Cannot show"), html);
    }

    @Test
    void unreachableCluster() throws Exception {
        nomad.close();
        assertTrue(status("prod").contains("No connection from the controller"));
    }

    @Test
    void menuItemIsOptional() throws Exception {
        String link = "/manage/nomad-clusters\"";
        assertFalse(j.createWebClient()
                .goTo("")
                .getWebResponse()
                .getContentAsString()
                .contains(link));
        NomadConfiguration.get().setShowInMenu(true);
        String html = j.createWebClient().goTo("").getWebResponse().getContentAsString();
        assertTrue(html.contains(j.contextPath + link), html);
    }

    @Test
    void onlyForAdministrators() throws Exception {
        j.jenkins.setSecurityRealm(j.createDummySecurityRealm());
        j.jenkins.setAuthorizationStrategy(
                new MockAuthorizationStrategy().grant(Jenkins.READ).everywhere().toEveryone());
        JenkinsRule.WebClient client = j.createWebClient().withThrowExceptionOnFailingStatusCode(false);
        client.login("user");
        for (String page : List.of("", "configure", "status?cluster=prod", "configSubmit")) {
            WebRequest request = new WebRequest(new URL(j.getURL(), "manage/nomad-clusters/" + page), HttpMethod.POST);
            client.addCrumb(request);
            assertEquals(403, client.getPage(request).getWebResponse().getStatusCode(), page);
        }
        assertTrue(nomad.requests.isEmpty());
        NomadConfiguration.get().setShowInMenu(true);
        assertFalse(client.goTo("").asNormalizedText().contains("Nomad clusters"));
    }
}
