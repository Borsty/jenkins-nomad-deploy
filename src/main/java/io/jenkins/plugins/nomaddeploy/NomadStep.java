package io.jenkins.plugins.nomaddeploy;

import com.cloudbees.plugins.credentials.CredentialsProvider;
import com.cloudbees.plugins.credentials.domains.URIRequirementBuilder;
import hudson.AbortException;
import hudson.FilePath;
import hudson.Util;
import hudson.model.Item;
import hudson.model.Run;
import hudson.model.TaskListener;
import hudson.util.ListBoxModel;
import hudson.util.Secret;
import java.io.IOException;
import java.io.Serializable;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import jenkins.model.Jenkins;
import org.jenkinsci.plugins.plaincredentials.StringCredentials;
import org.jenkinsci.plugins.workflow.steps.Step;
import org.jenkinsci.plugins.workflow.steps.StepContext;
import org.jenkinsci.plugins.workflow.steps.StepDescriptor;
import org.jenkinsci.plugins.workflow.steps.StepExecution;
import org.kohsuke.stapler.AncestorInPath;
import org.kohsuke.stapler.DataBoundSetter;
import org.kohsuke.stapler.interceptor.RequirePOST;

/** Which Nomad to talk to; common to all steps. */
public abstract class NomadStep extends Step implements Serializable {
    private static final long serialVersionUID = 1L;

    private String cluster;
    private String address;
    private String credentialsId;
    private String namespace;
    private int timeoutMinutes = 30;

    public String getCluster() {
        return cluster;
    }

    @DataBoundSetter
    public void setCluster(String cluster) {
        this.cluster = Util.fixEmptyAndTrim(cluster);
    }

    public String getAddress() {
        return address;
    }

    @DataBoundSetter
    public void setAddress(String address) {
        this.address = Util.fixEmptyAndTrim(address);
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

    public int getTimeoutMinutes() {
        return timeoutMinutes;
    }

    @DataBoundSetter
    public void setTimeoutMinutes(int timeoutMinutes) {
        this.timeoutMinutes = Math.max(1, timeoutMinutes);
    }

    /** The configured cluster, the only configured one, or the address given in the step. */
    private NomadCluster resolve() throws AbortException {
        if (address != null) {
            if (cluster != null) {
                // otherwise a pipeline could send the token of a configured cluster to any host
                throw new AbortException("Pass either cluster or address, not both");
            }
            if (!NomadCluster.isHttpUrl(address)) {
                throw new AbortException("Not an http(s) URL: " + address);
            }
            NomadCluster c = new NomadCluster(address, address);
            c.setCredentialsId(credentialsId);
            return c;
        }
        if (credentialsId != null) {
            throw new AbortException("credentialsId only works with address; a cluster has its own credentials");
        }
        List<NomadCluster> clusters = NomadConfiguration.get().getClusters();
        if (cluster == null && clusters.size() == 1) {
            return clusters.get(0);
        }
        NomadCluster c = NomadCluster.find(clusters, cluster);
        if (c == null) {
            throw new AbortException((cluster == null ? "Pass cluster" : "No Nomad cluster named \"" + cluster + "\"")
                    + ". Configured in Manage Jenkins » Nomad clusters: "
                    + clusters.stream().map(NomadCluster::getName).collect(Collectors.joining(", ", "[", "]")));
        }
        return c;
    }

    /** Changes something in Nomad. Returns the final status, or empty if there is a rollout to watch. */
    abstract Optional<NomadRecord.Status> changeNomad(NomadSession session) throws Exception;

    /** Secret HCL variables by name; their values are hidden in everything the step shows. */
    Map<String, String> readSecrets(StepContext context) throws Exception {
        return Map.of();
    }

    @Override
    public StepExecution start(StepContext context) {
        return new NomadExecution(this, context);
    }

    String clusterName() throws AbortException {
        return resolve().getName();
    }

    /** HCL variables the administrator set for the cluster. */
    Map<String, String> clusterVariables() throws AbortException {
        return resolve().variables();
    }

    NomadClient createClient(StepContext context) throws Exception {
        NomadCluster target = resolve();
        Secret token = target.getCredentialsId() == null
                ? null
                : Secret.fromString(secret(context.get(Run.class), target.getCredentialsId(), target.getAddress()));
        NomadClient client = new NomadClient(call -> sendFromAgent(context, call), target, token);
        if (namespace != null) {
            client.setNamespace(namespace);
        }
        return client;
    }

    /** Asks for the workspace every time, because the agent may have reconnected in between. */
    private static HttpCall.Response sendFromAgent(StepContext context, HttpCall call)
            throws IOException, InterruptedException {
        FilePath workspace = context.get(FilePath.class);
        if (workspace == null) {
            throw new IOException("The agent is not connected");
        }
        return workspace.act(call);
    }

    static String secret(Run<?, ?> run, String credentialsId, String uri) throws AbortException {
        StringCredentials credentials = CredentialsProvider.findCredentialById(
                credentialsId,
                StringCredentials.class,
                run,
                uri == null ? List.of() : URIRequirementBuilder.fromUri(uri).build());
        if (credentials == null) {
            throw new AbortException("No secret text credentials \"" + credentialsId + "\" available to this job");
        }
        CredentialsProvider.track(run, credentials);
        return credentials.getSecret().getPlainText().strip(); // a pasted token often ends in a newline
    }

    abstract static class DescriptorBase extends StepDescriptor {
        /** The argument that says what the step works on. */
        abstract String mainArgument();

        /** Shown next to the step name, for example in the Pipeline Graph View. */
        @Override
        public String argumentsToString(Map<String, Object> arguments) {
            return Stream.of(mainArgument(), "cluster")
                    .map(arguments::get)
                    .filter(Objects::nonNull)
                    .map(Object::toString)
                    .collect(Collectors.joining(" → "));
        }

        @Override
        public Set<? extends Class<?>> getRequiredContext() {
            return Set.of(Run.class, TaskListener.class, FilePath.class);
        }

        @RequirePOST
        public ListBoxModel doFillClusterItems(@AncestorInPath Item item) {
            ListBoxModel items = new ListBoxModel();
            items.add("", "");
            if (item == null ? !Jenkins.get().hasPermission(Jenkins.ADMINISTER) : !item.hasPermission(Item.CONFIGURE)) {
                return items;
            }
            NomadConfiguration.get().getClusters().forEach(c -> items.add(c.getName()));
            return items;
        }
    }
}
