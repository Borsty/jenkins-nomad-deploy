package io.jenkins.plugins.nomaddeploy;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/** Where the canaries of a deployment listen, so that a pipeline can test exactly them. */
final class Canaries {
    private Canaries() {}

    /** One map per healthy canary; plain collections, because the pipeline gets them. */
    static ArrayList<Map<String, Object>> find(NomadClient client, String deploymentId)
            throws IOException, InterruptedException {
        ArrayList<Map<String, Object>> canaries = new ArrayList<>();
        for (JsonNode allocation : client.deploymentAllocations(deploymentId)) {
            if (isHealthyCanary(allocation)) {
                canaries.add(describe(client.allocation(allocation.path("ID").asText())));
            }
        }
        return canaries;
    }

    private static boolean isHealthyCanary(JsonNode allocation) {
        JsonNode health = allocation.path("DeploymentStatus");
        return health.path("Canary").asBoolean()
                && health.path("Healthy").asBoolean()
                && allocation.path("ClientStatus").asText().equals("running");
    }

    private static Map<String, Object> describe(JsonNode allocation) {
        Map<String, Object> canary = new LinkedHashMap<>();
        canary.put("allocation", allocation.path("ID").asText());
        canary.put("group", allocation.path("TaskGroup").asText());
        canary.put("node", allocation.path("NodeName").asText());
        canary.put("ports", ports(allocation));
        return canary;
    }

    /** Label to host:port, of the ports in the network block of the group. */
    private static Map<String, String> ports(JsonNode allocation) {
        Map<String, String> ports = new LinkedHashMap<>();
        for (JsonNode port :
                allocation.path("AllocatedResources").path("Shared").path("Ports")) {
            String host = port.path("HostIP").asText();
            ports.put(
                    port.path("Label").asText(),
                    (host.contains(":") ? "[" + host + "]" : host) + ":"
                            + port.path("Value").asInt());
        }
        return ports;
    }
}
