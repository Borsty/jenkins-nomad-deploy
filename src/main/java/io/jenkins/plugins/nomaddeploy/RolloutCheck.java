package io.jenkins.plugins.nomaddeploy;

import java.util.Optional;

/** Looks at a rollout once. */
interface RolloutCheck {
    /**
     * @return the final status, empty while the rollout is in progress
     * @throws hudson.AbortException if the rollout failed
     */
    Optional<NomadRecord.Status> check() throws Exception;
}
