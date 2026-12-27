package io.jenkins.plugins.nomaddeploy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.jenkins.plugins.casc.misc.ConfiguredWithCode;
import io.jenkins.plugins.casc.misc.JenkinsConfiguredWithCodeRule;
import io.jenkins.plugins.casc.misc.junit.jupiter.WithJenkinsConfiguredWithCode;
import java.util.List;
import org.junit.jupiter.api.Test;

@WithJenkinsConfiguredWithCode
class ConfigurationTest {
    @Test
    @ConfiguredWithCode("casc.yaml")
    void configurationAsCodeAndFormRoundTrip(JenkinsConfiguredWithCodeRule j) throws Exception {
        check();
        j.configRoundtrip();
        check();
        NomadConfiguration.get().setClusters(List.of());
        j.configRoundtrip();
        assertTrue(NomadConfiguration.get().getClusters().isEmpty());
    }

    private static void check() {
        NomadCluster c = NomadConfiguration.get().getClusters().get(0);
        assertEquals("prod", c.getName());
        assertEquals("https://nomad.example.com:4646", c.getAddress());
        assertEquals("nomad-prod", c.getCredentialsId());
        assertEquals("web", c.getNamespace());
    }
}
