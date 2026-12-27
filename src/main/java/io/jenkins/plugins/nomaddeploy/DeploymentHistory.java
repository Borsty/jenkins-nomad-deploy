package io.jenkins.plugins.nomaddeploy;

import com.fasterxml.jackson.databind.JsonNode;
import hudson.Extension;
import hudson.ExtensionList;
import hudson.XmlFile;
import hudson.model.Item;
import hudson.model.listeners.ItemListener;
import hudson.security.ACL;
import hudson.security.ACLContext;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import jenkins.model.Jenkins;

/** The deployments of all jobs, in one file of their own because old builds get deleted. */
@Extension
public class DeploymentHistory extends ItemListener {
    private static final Logger LOGGER = Logger.getLogger(DeploymentHistory.class.getName());
    private static final int KEPT_PER_TARGET = 20;

    /** Oldest first; replaced as a whole, never changed. */
    private volatile List<Deployment> deployments;

    static DeploymentHistory get() {
        return ExtensionList.lookupSingleton(DeploymentHistory.class);
    }

    private static XmlFile file() {
        return new XmlFile(Jenkins.XSTREAM2, new File(Jenkins.get().getRootDir(), "nomad-deployments.xml"));
    }

    @SuppressWarnings("unchecked")
    private synchronized List<Deployment> saved() {
        if (deployments == null) {
            deployments = List.of();
            try {
                if (file().exists()) {
                    deployments = List.copyOf((List<Deployment>) file().read());
                }
            } catch (IOException | RuntimeException e) {
                LOGGER.log(Level.WARNING, "Cannot read " + file() + ", starting a new one", e);
            }
        }
        return deployments;
    }

    private void replace(List<Deployment> changed) {
        deployments = List.copyOf(changed);
        try {
            file().write(new ArrayList<>(changed));
        } catch (IOException e) {
            LOGGER.log(Level.WARNING, "Cannot save " + file(), e);
        }
    }

    synchronized void add(Deployment deployment) {
        List<Deployment> changed = new ArrayList<>(saved());
        changed.add(deployment);
        replace(withoutOld(changed));
    }

    /** Keeps the newest of each target, and the last one of every job that still exists. */
    private static List<Deployment> withoutOld(List<Deployment> all) {
        Map<Deployment.Target, Integer> counts = new HashMap<>();
        Set<List<Object>> seen = new HashSet<>();
        List<Deployment> kept = new ArrayList<>();
        for (int i = all.size() - 1; i >= 0; i--) {
            Deployment candidate = all.get(i);
            boolean isLastOfJob = seen.add(List.of(candidate.target(), candidate.getProject()));
            boolean isRecent = counts.merge(candidate.target(), 1, Integer::sum) <= KEPT_PER_TARGET;
            if (isRecent || isLastOfJob && exists(candidate.getProject())) {
                kept.add(0, candidate);
            }
        }
        return kept;
    }

    private static boolean exists(String project) {
        try (ACLContext ignored = ACL.as2(ACL.SYSTEM2)) {
            return Jenkins.get().getItemByFullName(project) != null;
        }
    }

    /** Where a Jenkins job deployed to so far. */
    List<Deployment.Target> targetsOf(String project) {
        return saved().stream()
                .filter(d -> d.getProject().equals(project))
                .map(Deployment::target)
                .distinct()
                .toList();
    }

    /** The deployment that a job in Nomad comes from. */
    Optional<Deployment> findOrigin(Deployment.Target target, JsonNode job) {
        List<Deployment> candidates = of(target);
        String fingerprint = Deployment.fingerprint(job);
        return last(candidates.stream().filter(d -> d.isVersionOf(job)).toList())
                .or(() -> last(candidates.stream()
                        .filter(d -> d.hasContentOf(fingerprint))
                        .toList()));
    }

    Optional<Deployment> findNewest(Deployment.Target target) {
        return last(of(target));
    }

    private List<Deployment> of(Deployment.Target target) {
        return saved().stream().filter(d -> d.target().equals(target)).toList();
    }

    private static Optional<Deployment> last(List<Deployment> list) {
        return list.isEmpty() ? Optional.empty() : Optional.of(list.get(list.size() - 1));
    }

    @Override
    public synchronized void onLocationChanged(Item item, String oldFullName, String newFullName) {
        if (saved().stream().anyMatch(d -> d.getProject().equals(oldFullName))) {
            replace(saved().stream()
                    .map(d -> d.getProject().equals(oldFullName) ? d.withProject(newFullName) : d)
                    .toList());
        }
    }
}
