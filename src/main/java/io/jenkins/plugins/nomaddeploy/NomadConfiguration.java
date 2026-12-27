package io.jenkins.plugins.nomaddeploy;

import hudson.Extension;
import hudson.ExtensionList;
import java.util.ArrayList;
import java.util.List;
import jenkins.model.GlobalConfiguration;
import org.jenkinsci.Symbol;
import org.kohsuke.stapler.DataBoundSetter;

/** Stores the Nomad clusters; {@link NomadClusters} is the page to edit them. */
@Extension
@Symbol("nomadDeploy")
public class NomadConfiguration extends GlobalConfiguration {
    private List<NomadCluster> clusters = new ArrayList<>();
    private boolean showInMenu;
    private boolean showOnJobPages = true;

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

    public boolean isShowInMenu() {
        return showInMenu;
    }

    @DataBoundSetter
    public void setShowInMenu(boolean showInMenu) {
        this.showInMenu = showInMenu;
        save();
    }

    public boolean isShowOnJobPages() {
        return showOnJobPages;
    }

    /** What runs on the clusters a job deploys to, above its builds. */
    @DataBoundSetter
    public void setShowOnJobPages(boolean showOnJobPages) {
        this.showOnJobPages = showOnJobPages;
        save();
    }
}
