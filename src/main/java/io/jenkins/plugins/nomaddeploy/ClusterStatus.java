package io.jenkins.plugins.nomaddeploy;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/** How a cluster is doing right now, seen from the controller. */
@Restricted(NoExternalUse.class)
public final class ClusterStatus {
    private static final long MAX_NANOS_FOR_STATS = TimeUnit.SECONDS.toNanos(10);

    private final List<NodeStatus> nodes = new ArrayList<>();
    private final Map<String, Integer> jobs = new TreeMap<>();
    private final List<String> problems = new ArrayList<>();
    private String leader = "";
    private String error;

    private ClusterStatus() {}

    static ClusterStatus read(NomadCluster cluster) throws InterruptedException {
        ClusterStatus status = new ClusterStatus();
        try {
            NomadClient client = new NomadClient(HttpCall::send, cluster, cluster.findTokenForController());
            client.setNamespace("*");
            status.leader = client.leader();
            status.readParts(client);
        } catch (IOException e) {
            status.error = e.getMessage() == null ? e.toString() : e.getMessage();
        }
        return status;
    }

    private void readParts(NomadClient client) throws IOException, InterruptedException {
        readPart(
                "jobs",
                () -> client.jobs().forEach(job -> jobs.merge(job.path("Status").asText(), 1, Integer::sum)));
        readPart("nodes", () -> client.nodes().forEach(node -> nodes.add(new NodeStatus(node))));
        readPart("reserved resources", () -> addAllocations(client.activeAllocations()));
        readPart("real load of the nodes", () -> readStats(client));
    }

    private interface Part {
        void read() throws IOException, InterruptedException;
    }

    /** An ACL token may be allowed to see only a part. */
    private void readPart(String name, Part part) throws IOException, InterruptedException {
        try {
            part.read();
        } catch (NomadException e) {
            problems.add("Cannot show the " + name + ": " + e.getMessage());
        }
    }

    private void addAllocations(JsonNode allocations) {
        Map<String, NodeStatus> byId = nodes.stream().collect(Collectors.toMap(NodeStatus::getId, n -> n));
        for (JsonNode allocation : allocations) {
            NodeStatus node = byId.get(allocation.path("NodeID").asText());
            if (node != null) {
                node.addAllocation(allocation);
            }
        }
    }

    private void readStats(NomadClient client) throws IOException, InterruptedException {
        long start = System.nanoTime();
        for (NodeStatus node : nodes) {
            if (System.nanoTime() - start > MAX_NANOS_FOR_STATS) {
                problems.add("Reading the real load took too long, some nodes are missing");
                return;
            }
            if (node.isReady()) {
                readStats(client, node);
            }
        }
    }

    /** One client that does not answer must not hide the load of the others. */
    private static void readStats(NomadClient client, NodeStatus node) throws IOException, InterruptedException {
        try {
            node.setStats(client.nodeStats(node.getId()));
        } catch (NomadException e) {
            if (e.getStatus() == HttpURLConnection.HTTP_FORBIDDEN) {
                throw e;
            }
        }
    }

    public String getError() {
        return error;
    }

    public List<String> getProblems() {
        return problems;
    }

    /** Empty while the servers have not elected one. */
    public String getLeader() {
        return leader;
    }

    public List<NodeStatus> getNodes() {
        return nodes;
    }

    public long getReadyNodes() {
        return nodes.stream().filter(NodeStatus::isReady).count();
    }

    public int getAllocations() {
        return nodes.stream().mapToInt(NodeStatus::getAllocations).sum();
    }

    /** Usually one version; two during an upgrade. */
    public String getVersions() {
        return nodes.stream().map(NodeStatus::getVersion).distinct().sorted().collect(Collectors.joining(", "));
    }

    public String getJobs() {
        return jobs.isEmpty()
                ? "none"
                : jobs.entrySet().stream()
                        .map(e -> e.getValue() + " " + e.getKey())
                        .collect(Collectors.joining(", "));
    }

    /** The load of all ready nodes by column title; {@code null} if unknown. */
    public Map<String, Usage> getTotals() {
        Map<String, Usage> totals = new LinkedHashMap<>();
        totals.put("CPU reserved", total(NodeStatus::getReservedCpu));
        totals.put("CPU used", total(NodeStatus::getUsedCpu));
        totals.put("Memory reserved", total(NodeStatus::getReservedMemory));
        totals.put("Memory used", total(NodeStatus::getUsedMemory));
        return totals;
    }

    private Usage total(Function<NodeStatus, Usage> column) {
        return nodes.stream()
                .filter(NodeStatus::isReady)
                .map(column)
                .filter(Objects::nonNull)
                .reduce(Usage::plus)
                .orElse(null);
    }
}
