package io.jenkins.plugins.nomaddeploy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.jenkins.plugins.casc.misc.ConfiguredWithCode;
import io.jenkins.plugins.casc.misc.JenkinsConfiguredWithCodeRule;
import io.jenkins.plugins.casc.misc.junit.jupiter.WithJenkinsConfiguredWithCode;
import java.util.List;
import java.util.Map;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.Test;

@WithJenkinsConfiguredWithCode
class ConfigurationTest {
    @Test
    @ConfiguredWithCode("casc.yaml")
    void configurationAsCodeAndFormRoundTrip(JenkinsConfiguredWithCodeRule j) throws Exception {
        check();
        j.configRoundtrip(); // Manage Jenkins » System must leave the clusters alone
        check();
        saveForm(j);
        check();
        NomadConfiguration.get().setClusters(List.of());
        saveForm(j);
        assertTrue(NomadConfiguration.get().getClusters().isEmpty());
    }

    private static void saveForm(JenkinsConfiguredWithCodeRule j) throws Exception {
        HtmlPage page = j.createWebClient().goTo("manage/nomad-clusters/configure");
        j.submit(page.getFormByName("config"));
    }

    private static void check() {
        assertTrue(NomadConfiguration.get().isShowInMenu());
        NomadCluster c = NomadConfiguration.get().getClusters().get(0);
        assertEquals("prod", c.getName());
        assertEquals("https://nomad.example.com:4646", c.getAddress());
        assertEquals("nomad-prod", c.getCredentialsId());
        assertEquals("web", c.getNamespace());
        assertEquals(Map.of("spring_profile", "prod"), c.variables());
    }
}
