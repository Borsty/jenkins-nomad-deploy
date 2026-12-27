package io.jenkins.plugins.nomaddeploy;

import com.cloudbees.plugins.credentials.CredentialsMatchers;
import com.cloudbees.plugins.credentials.CredentialsProvider;
import com.cloudbees.plugins.credentials.common.StandardListBoxModel;
import com.cloudbees.plugins.credentials.domains.URIRequirementBuilder;
import hudson.AbortException;
import hudson.Extension;
import hudson.Util;
import hudson.model.AbstractDescribableImpl;
import hudson.model.Descriptor;
import hudson.security.ACL;
import hudson.util.FormValidation;
import hudson.util.ListBoxModel;
import hudson.util.Secret;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import jenkins.model.Jenkins;
import org.jenkinsci.Symbol;
import org.jenkinsci.plugins.plaincredentials.StringCredentials;
import org.kohsuke.stapler.DataBoundConstructor;
import org.kohsuke.stapler.DataBoundSetter;
import org.kohsuke.stapler.QueryParameter;
import org.kohsuke.stapler.interceptor.RequirePOST;

/** A Nomad cluster an administrator configured; pipelines only use its name. */
public class NomadCluster extends AbstractDescribableImpl<NomadCluster> {
    private final String name;
    private final String address;
    private String credentialsId;
    private String namespace;
    private String region;
    private String caCertificate;
    private List<ClusterVariable> vars = new ArrayList<>();

    @DataBoundConstructor
    public NomadCluster(String name, String address) {
        this.name = Util.fixNull(name).trim();
        this.address = Util.fixNull(address).trim();
    }

    public String getName() {
        return name;
    }

    public String getAddress() {
        return address;
    }

    public String getCredentialsId() {
        return credentialsId;
    }

    @DataBoundSetter
    public void setCredentialsId(String credentialsId) {
        this.credentialsId = Util.fixEmptyAndTrim(credentialsId);
    }

    public String getNamespace() {
        return namespace;
    }

    @DataBoundSetter
    public void setNamespace(String namespace) {
        this.namespace = Util.fixEmptyAndTrim(namespace);
    }

    public String getRegion() {
        return region;
    }

    @DataBoundSetter
    public void setRegion(String region) {
        this.region = Util.fixEmptyAndTrim(region);
    }

    public String getCaCertificate() {
        return caCertificate;
    }

    @DataBoundSetter
    public void setCaCertificate(String caCertificate) {
        this.caCertificate = Util.fixEmptyAndTrim(caCertificate);
    }

    public List<ClusterVariable> getVars() {
        return vars == null ? List.of() : List.copyOf(vars); // null in configurations saved before 0.3
    }

    /** HCL variables for every deployment to this cluster. */
    @DataBoundSetter
    public void setVars(List<ClusterVariable> vars) {
        this.vars = vars == null ? new ArrayList<>() : new ArrayList<>(vars);
    }

    Map<String, String> variables() {
        Map<String, String> variables = new LinkedHashMap<>();
        getVars().forEach(variable -> variables.put(variable.getName(), variable.getValue()));
        return variables;
    }

    /** The ACL token for requests outside of a job, {@code null} without ACLs. */
    Secret findTokenForController() throws AbortException {
        if (credentialsId == null) {
            return null;
        }
        StringCredentials credentials = CredentialsMatchers.firstOrNull(
                CredentialsProvider.lookupCredentialsInItemGroup(
                        StringCredentials.class,
                        Jenkins.get(),
                        ACL.SYSTEM2,
                        URIRequirementBuilder.fromUri(address).build()),
                CredentialsMatchers.withId(credentialsId));
        if (credentials == null) {
            throw new AbortException("No global secret text credentials \"" + credentialsId
                    + "\"; those in a folder only work in its jobs");
        }
        return Secret.fromString(credentials.getSecret().getPlainText().strip());
    }

    static boolean isHttpUrl(String address) {
        try {
            URI uri = URI.create(address);
            return uri.getHost() != null && ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    @Extension
    @Symbol("nomadCluster")
    public static class DescriptorImpl extends Descriptor<NomadCluster> {
        @Override
        public String getDisplayName() {
            return "Nomad cluster";
        }

        @RequirePOST
        public FormValidation doCheckName(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            return FormValidation.validateRequired(value);
        }

        @RequirePOST
        public FormValidation doCheckAddress(@QueryParameter String value) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            return isHttpUrl(value.trim())
                    ? FormValidation.ok()
                    : FormValidation.error("An http(s) URL such as https://nomad.example.com:4646");
        }

        @RequirePOST
        public ListBoxModel doFillCredentialsIdItems(
                @QueryParameter String address, @QueryParameter String credentialsId) {
            StandardListBoxModel items = new StandardListBoxModel();
            if (!Jenkins.get().hasPermission(Jenkins.ADMINISTER)) {
                return items.includeCurrentValue(credentialsId);
            }
            return items.includeEmptyValue()
                    .includeMatchingAs(
                            ACL.SYSTEM2,
                            Jenkins.get(),
                            StringCredentials.class,
                            URIRequirementBuilder.fromUri(address).build(),
                            CredentialsMatchers.always())
                    .includeCurrentValue(credentialsId);
        }

        @RequirePOST
        public FormValidation doTestConnection(
                @QueryParameter String address,
                @QueryParameter String credentialsId,
                @QueryParameter String namespace,
                @QueryParameter String region,
                @QueryParameter String caCertificate) {
            Jenkins.get().checkPermission(Jenkins.ADMINISTER);
            if (!isHttpUrl(address.trim())) {
                return FormValidation.error("The address is not an http(s) URL");
            }
            NomadCluster cluster = new NomadCluster("test", address);
            cluster.setCredentialsId(credentialsId);
            cluster.setNamespace(namespace);
            cluster.setRegion(region);
            cluster.setCaCertificate(caCertificate);
            try {
                NomadClient client = new NomadClient(HttpCall::send, cluster, cluster.findTokenForController());
                return FormValidation.ok(
                        "Connected, %d job(s) in namespace %s", client.jobCount(), client.getNamespace());
            } catch (AbortException e) {
                return FormValidation.error(e.getMessage());
            } catch (IOException e) {
                return FormValidation.error("No connection from the controller: " + e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return FormValidation.error("Interrupted");
            }
        }
    }

    static NomadCluster find(List<NomadCluster> clusters, String name) {
        return clusters.stream().filter(c -> c.name.equals(name)).findFirst().orElse(null);
    }
}
