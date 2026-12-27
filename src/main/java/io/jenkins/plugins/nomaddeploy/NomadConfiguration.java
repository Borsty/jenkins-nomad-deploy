package io.jenkins.plugins.nomaddeploy;

import hudson.Extension;
import hudson.ExtensionList;
import java.util.ArrayList;
import java.util.List;
import jenkins.model.GlobalConfiguration;
import org.jenkinsci.Symbol;
import org.kohsuke.stapler.DataBoundSetter;

/** The Nomad clusters in <i>Manage Jenkins » System</i>. */
@Extension
@Symbol("nomadDeploy")
public class NomadConfiguration extends GlobalConfiguration {
    private List<NomadCluster> clusters = new ArrayList<>();

    public NomadConfiguration() {
        load();
    }

    public static NomadConfiguration get() {
        return ExtensionList.lookupSingleton(NomadConfiguration.class);
    }

    public List<NomadCluster> getClusters() {
        return List.copyOf(clusters);
    }

    @DataBoundSetter
    public void setClusters(List<NomadCluster> clusters) {
        this.clusters = clusters == null ? new ArrayList<>() : new ArrayList<>(clusters);
        save();
    }

    @Override
    public boolean configure(org.kohsuke.stapler.StaplerRequest2 req, net.sf.json.JSONObject json)
            throws FormException {
        clusters = new ArrayList<>(); // the form sends nothing when the last cluster was removed
        return super.configure(req, json);
    }
}
