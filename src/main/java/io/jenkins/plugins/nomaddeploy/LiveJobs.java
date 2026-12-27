package io.jenkins.plugins.nomaddeploy;

import hudson.Extension;
import hudson.ExtensionList;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Asks Nomad from the controller, once for everybody who looks at the same job. */
@Extension
public class LiveJobs {
    private static final Logger LOGGER = Logger.getLogger(LiveJobs.class.getName());
    private static final long FRESH_MILLIS = TimeUnit.SECONDS.toMillis(10);

    private final Map<Deployment.Target, LiveJob> known = new ConcurrentHashMap<>();
    private final Map<String, Object> locks = new ConcurrentHashMap<>();

    static LiveJobs get() {
        return ExtensionList.lookupSingleton(LiveJobs.class);
    }

    /** The last known state, {@code null} before the first question. */
    LiveJob find(Deployment.Target target) {
        return known.get(target);
    }

    /** @param targets all on this cluster */
    void refresh(NomadCluster cluster, List<Deployment.Target> targets) throws InterruptedException {
        synchronized (locks.computeIfAbsent(cluster.getName(), name -> new Object())) {
            String outage = null; // then asking for the other jobs only takes time
            for (Deployment.Target target : targets) {
                LiveJob old = known.get(target);
                if (old != null && System.currentTimeMillis() - old.readAt < FRESH_MILLIS) {
                    continue;
                }
                LiveJob live = outage == null ? read(cluster, target) : LiveJob.unknown(outage);
                known.put(target, live);
                outage = live.error;
            }
        }
    }

    private static LiveJob read(NomadCluster cluster, Deployment.Target target) throws InterruptedException {
        try {
            NomadClient client = new NomadClient(HttpCall::send, cluster, cluster.findTokenForController());
            client.setNamespace(target.namespace());
            return LiveJob.read(client, target, DeploymentHistory.get());
        } catch (NomadException e) {
            return LiveJob.unknown(e.getMessage());
        } catch (IOException e) {
            LOGGER.log(Level.FINE, "Cannot read " + target, e);
            return LiveJob.unknown("Jenkins cannot reach this cluster");
        }
    }
}
