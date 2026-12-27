package io.jenkins.plugins.nomaddeploy;

import hudson.Extension;
import hudson.Util;
import hudson.model.AbstractDescribableImpl;
import hudson.model.Descriptor;
import hudson.util.FormValidation;
import jenkins.model.Jenkins;
import org.jenkinsci.Symbol;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.interceptor.RequirePOST;

/** An HCL variable that every deployment to a cluster gets. */
public class ClusterVariable extends AbstractDescribableImpl<ClusterVariable> {
    private final String name;
    private final String value;

    @DataBoundConstructor
    public ClusterVariable(String name, String value) {
        this.name = Util.fixNull(name).trim();
        this.value = Util.fixNull(value);
    }

    public String getName() {
        return name;
    }

    public String getValue() {
        return value;
    }

    @Extension
    @Symbol("nomadVariable")
    public static class DescriptorImpl extends Descriptor<ClusterVariable> {
        @Override
        public String getDisplayName() {
            return "Variable";
        }

        @RequirePOST
        public FormValidation doCheckName(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            return HclVariables.isName(value.trim())
                    ? FormValidation.ok()
                    : FormValidation.error("A variable name such as spring_profile");
        }
    }
}
