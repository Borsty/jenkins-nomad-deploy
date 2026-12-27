package io.jenkins.plugins.nomaddeploy;

import java.io.Serializable;

/** What a step must remember to go on watching a rollout after a Jenkins restart. */
class RolloutState implements Serializable {
    private static final long serialVersionUID = 1L;
    static final long UNKNOWN_VERSION = -1;

    String jobId;
    String namespace;
    String url;
    long version = UNKNOWN_VERSION;
    String evaluationId = "";
    String deploymentId = "";
    long deadline;
    boolean changed = true;
    boolean registered;
    boolean promoteCanaries;
    boolean waitForCompletion;
}
