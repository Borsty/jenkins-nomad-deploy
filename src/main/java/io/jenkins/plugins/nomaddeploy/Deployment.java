package io.jenkins.plugins.nomaddeploy;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import hudson.Util;
import java.util.List;

/** Remembers which build registered which version of a Nomad job. Saved, so it outlives the build. */
class Deployment {
    /** What Nomad or an autoscaler changes without changing what runs. */
    private static final List<String> BOOKKEEPING = List.of(
            "Version",
            "VersionTag",
            "Stable",
            "Stop",
            "Status",
            "StatusDescription",
            "SubmitTime",
            "CreateIndex",
            "ModifyIndex",
            "JobModifyIndex");

    /** A Nomad job on a cluster. */
    record Target(String cluster, String namespace, String nomadJob) {}

    private final String cluster;
    private final String namespace;
    private final String nomadJob;
    private final long version;
    private final long createIndex;
    private final String fingerprint;
    private final String project;
    private final int build;
    private final long timestamp;

    /** @param job as Nomad returns it after the registration */
    Deployment(Target target, JsonNode job, String project, int build) {
        this(
                target,
                job.path("Version").asLong(),
                job.path("CreateIndex").asLong(),
                fingerprint(job),
                project,
                build,
                System.currentTimeMillis());
    }

    private Deployment(
            Target target,
            long version,
            long createIndex,
            String fingerprint,
            String project,
            int build,
            long timestamp) {
        cluster = target.cluster();
        namespace = target.namespace();
        nomadJob = target.nomadJob();
        this.version = version;
        this.createIndex = createIndex;
        this.fingerprint = fingerprint;
        this.project = project;
        this.build = build;
        this.timestamp = timestamp;
    }

    Deployment withProject(String newName) {
        return new Deployment(target(), version, createIndex, fingerprint, newName, build, timestamp);
    }

    Target target() {
        return new Target(cluster, namespace, nomadJob);
    }

    /** Full name of the Jenkins job. */
    String getProject() {
        return project;
    }

    int getBuild() {
        return build;
    }

    long getTimestamp() {
        return timestamp;
    }

    /** Versions start again when a job was purged, the index does not. */
    boolean isVersionOf(JsonNode job) {
        return version == job.path("Version").asLong()
                && createIndex == job.path("CreateIndex").asLong();
    }

    /** True for another version with the same content too: Nomad makes one to roll back, to scale and to stop. */
    boolean hasContentOf(String otherFingerprint) {
        return fingerprint.equals(otherFingerprint);
    }

    static String fingerprint(JsonNode job) {
        JsonNode content = job.deepCopy();
        if (content instanceof ObjectNode object) {
            object.remove(BOOKKEEPING);
        }
        content.path("TaskGroups").forEach(group -> ((ObjectNode) group).remove("Count"));
        return Util.getDigestOf(sorted(content));
    }

    /** Nomad returns the configuration of a task in a different order every time. */
    private static String sorted(JsonNode content) {
        try {
            return NomadClient.JSON
                    .writer(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                    .writeValueAsString(NomadClient.JSON.convertValue(content, Object.class));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
