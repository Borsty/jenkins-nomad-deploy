package io.jenkins.plugins.nomaddeploy;

import hudson.Extension;
import hudson.model.RootAction;
import jenkins.model.Jenkins;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/** Optional shortcut to {@link NomadClusters} in the menu bar of Jenkins. */
@Extension
@Restricted(NoExternalUse.class)
public class NomadMenuItem implements RootAction {
    /** {@code null} hides the item. */
    @Override
    public String getIconFileName() {
        boolean visible =
                NomadConfiguration.get().isShowInMenu() && Jenkins.get().hasPermission(Jenkins.ADMINISTER);
        return visible ? "symbol-paper-plane-outline" : null;
    }

    @Override
    public String getDisplayName() {
        return "Nomad clusters";
    }

    @Override
    public String getUrlName() {
        return "/manage/nomad-clusters"; // the slash makes it relative to Jenkins, not to this action
    }
}
