package io.jenkins.plugins.nomaddeploy;

import hudson.Extension;
import hudson.model.Descriptor;
import hudson.model.ManagementLink;
import hudson.util.HttpResponses;
import jakarta.servlet.ServletException;
import java.util.List;
import jenkins.model.Jenkins;
import net.sf.json.JSONObject;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.stapler.HttpResponse;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.StaplerRequest2;
import org.kohsuke.stapler.interceptor.RequirePOST;

/** <i>Manage Jenkins » Nomad clusters</i>: how the clusters are doing, and their configuration. */
@Extension
@Restricted(NoExternalUse.class)
public class NomadClusters extends ManagementLink {
    @Override
    public String getIconFileName() {
        return "symbol-paper-plane-outline";
    }

    @Override
    public String getDisplayName() {
        return "Nomad clusters";
    }

    @Override
    public String getDescription() {
        return "Status and load of the Nomad clusters, and what pipelines need to deploy to them.";
    }

    @Override
    public String getUrlName() {
        return "nomad-clusters";
    }

    @Override
    public Category getCategory() {
        return Category.CONFIGURATION;
    }

    public NomadConfiguration getConfiguration() {
        return NomadConfiguration.get();
    }

    public List<NomadCluster> getClusters() {
        return getConfiguration().getClusters();
    }

    /** The page loads the status of each cluster by itself, so a slow cluster does not hold up the others. */
    @RequirePOST
    public HttpResponse doStatus(@QueryParameter String cluster) throws InterruptedException {
        Jenkins.get().checkPermission(Jenkins.ADMINISTER);
        NomadCluster found = NomadCluster.find(getClusters(), cluster);
        return found == null
                ? HttpResponses.notFound()
                : HttpResponses.forwardToView(ClusterStatus.read(found), "status");
    }

    @RequirePOST
    public HttpResponse doConfigSubmit(StaplerRequest2 req) throws ServletException, Descriptor.FormException {
        Jenkins.get().checkPermission(Jenkins.ADMINISTER);
        JSONObject form = req.getSubmittedForm();
        Object clusters = form.get("clusters"); // missing when the last cluster was removed
        getConfiguration().setClusters(req.bindJSONToList(NomadCluster.class, clusters));
        getConfiguration().setShowInMenu(form.optBoolean("showInMenu"));
        getConfiguration().setShowOnJobPages(form.optBoolean("showOnJobPages"));
        return HttpResponses.redirectTo(".");
    }
}
