package io.jenkins.plugins.nomaddeploy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import hudson.AbortException;
import hudson.util.Secret;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** The part of the <a href="https://developer.hashicorp.com/nomad/api-docs">Nomad HTTP API</a> the steps need. */
class NomadClient {
    static final ObjectMapper JSON = new ObjectMapper();

    /** Sends a request from wherever the cluster is reachable. */
    interface Transport {
        HttpCall.Response send(HttpCall call) throws IOException, InterruptedException;
    }

    private final Transport transport;
    private final NomadCluster cluster;
    private final String address;
    private final Secret token;
    private String namespace;

    /** @param token ACL token, {@code null} for a cluster without ACLs */
    NomadClient(Transport transport, NomadCluster cluster, Secret token) {
        this.transport = transport;
        this.cluster = cluster;
        this.token = token;
        address = cluster.getAddress().replaceAll("/+$", "");
        namespace = cluster.getNamespace() == null ? "default" : cluster.getNamespace();
    }

    String getNamespace() {
        return namespace;
    }

    void setNamespace(String namespace) {
        this.namespace = namespace;
    }

    /** The output of {@code nomad job run -output}, or the job in it. */
    static ObjectNode parseJson(String jobFile) throws IOException {
        JsonNode json = JSON.readTree(jobFile);
        JsonNode job = json.has("Job") ? json.get("Job") : json;
        if (!job.hasNonNull("ID")) {
            throw new AbortException("The JSON job file has no Job.ID (create it with 'nomad job run -output')");
        }
        return (ObjectNode) job;
    }

    ObjectNode parseHcl(String jobFile, String variables) throws IOException, InterruptedException {
        ObjectNode body = JSON.createObjectNode();
        body.put("JobHCL", jobFile);
        body.put("Canonicalize", true);
        body.put("Variables", variables);
        return (ObjectNode) request("/v1/jobs/parse", body);
    }

    JsonNode plan(ObjectNode job) throws IOException, InterruptedException {
        ObjectNode body = JSON.createObjectNode();
        body.set("Job", job);
        body.put("Diff", true);
        return request(jobPath(job.get("ID").asText()) + "/plan", body);
    }

    /** Registers the job only if nobody changed it since the plan. */
    JsonNode register(ObjectNode job, long jobModifyIndex) throws IOException, InterruptedException {
        ObjectNode body = JSON.createObjectNode();
        body.set("Job", job);
        body.put("EnforceIndex", true);
        body.put("JobModifyIndex", jobModifyIndex);
        return request("/v1/jobs", body);
    }

    JsonNode promote(String deploymentId) throws IOException, InterruptedException {
        ObjectNode body = JSON.createObjectNode();
        body.put("DeploymentID", deploymentId);
        body.put("All", true);
        return request("/v1/deployment/promote/" + encode(deploymentId), body);
    }

    JsonNode revert(String jobId, long version) throws IOException, InterruptedException {
        ObjectNode body = JSON.createObjectNode();
        body.put("JobID", jobId);
        body.put("JobVersion", version);
        return request(jobPath(jobId) + "/revert", body);
    }

    int jobCount() throws IOException, InterruptedException {
        return jobs().size();
    }

    JsonNode jobs() throws IOException, InterruptedException {
        return get("/v1/jobs");
    }

    /** Address of the leading server; empty without one. */
    String leader() throws IOException, InterruptedException {
        return get("/v1/status/leader").asText();
    }

    JsonNode nodes() throws IOException, InterruptedException {
        return get("/v1/nodes?resources=true");
    }

    /** Allocations that occupy resources. */
    JsonNode activeAllocations() throws IOException, InterruptedException {
        String filter = "ClientStatus == \"running\" or ClientStatus == \"pending\"";
        return get("/v1/allocations?resources=true&task_states=false&filter=" + encode(filter));
    }

    JsonNode nodeStats(String nodeId) throws IOException, InterruptedException {
        return get("/v1/client/stats?node_id=" + encode(nodeId));
    }

    /** Allocations Nomad could not place yet. */
    int queuedAllocations(String jobId) throws IOException, InterruptedException {
        int queued = 0;
        for (JsonNode group : summary(jobId).path("Summary")) {
            queued += group.path("Queued").asInt();
        }
        return queued;
    }

    /** How many allocations of each group are in which state. */
    JsonNode summary(String jobId) throws IOException, InterruptedException {
        return get(jobPath(jobId) + "/summary");
    }

    /** Of any version of the job. */
    JsonNode latestDeployment(String jobId) throws IOException, InterruptedException {
        return get(jobPath(jobId) + "/deployment");
    }

    JsonNode job(String jobId) throws IOException, InterruptedException {
        return get(jobPath(jobId));
    }

    JsonNode versions(String jobId) throws IOException, InterruptedException {
        return get(jobPath(jobId) + "/versions").path("Versions");
    }

    JsonNode jobAllocations(String jobId) throws IOException, InterruptedException {
        return get(jobPath(jobId) + "/allocations");
    }

    JsonNode evaluation(String id) throws IOException, InterruptedException {
        return get("/v1/evaluation/" + encode(id));
    }

    JsonNode deployment(String id) throws IOException, InterruptedException {
        return get("/v1/deployment/" + encode(id));
    }

    JsonNode deploymentAllocations(String id) throws IOException, InterruptedException {
        return get("/v1/deployment/allocations/" + encode(id));
    }

    JsonNode allocation(String id) throws IOException, InterruptedException {
        return get("/v1/allocation/" + encode(id));
    }

    String stderrTail(String allocationId, String task, int bytes) throws IOException, InterruptedException {
        String query = "?type=stderr&plain=true&origin=end&offset=" + bytes + "&task=" + encode(task);
        return send("/v1/client/fs/logs/" + encode(allocationId) + query, null);
    }

    String jobUrl(String jobId) {
        return address + "/ui/jobs/" + encode(jobId + "@" + namespace);
    }

    private JsonNode get(String path) throws IOException, InterruptedException {
        return request(path, null);
    }

    private JsonNode request(String path, JsonNode body) throws IOException, InterruptedException {
        String answer = send(path, body);
        JsonNode node = answer.isBlank() ? null : JSON.readTree(answer);
        return node == null || node.isNull() ? JsonNodeFactory.instance.missingNode() : node;
    }

    private String send(String path, JsonNode body) throws IOException, InterruptedException {
        String url = address + path + (path.contains("?") ? "&" : "?") + "namespace=" + encode(namespace)
                + (cluster.getRegion() == null ? "" : "&region=" + encode(cluster.getRegion()));
        HttpCall.Response response = transport.send(
                new HttpCall(url, token, cluster.getCaCertificate(), body == null ? null : body.toString()));
        if (response.status() / 100 != 2) {
            String message = response.body().strip();
            throw new NomadException(
                    response.status(),
                    "Nomad answered HTTP " + response.status() + " for " + path.replaceAll("\\?.*", "")
                            + (message.isEmpty() ? "" : ": " + Text.cut(message, 2000)));
        }
        return response.body();
    }

    private static String jobPath(String jobId) {
        return "/v1/job/" + encode(jobId);
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
