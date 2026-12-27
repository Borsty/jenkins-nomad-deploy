package io.jenkins.plugins.nomaddeploy;

import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/** A task of a failed rollout. A class, because XStream cannot store records. */
@Restricted(NoExternalUse.class)
public class FailedTask {
    private final String name;
    private final String allocation;
    private final String events;
    private final String stderr;

    FailedTask(String name, String allocation, String events, String stderr) {
        this.name = name;
        this.allocation = allocation;
        this.events = events;
        this.stderr = stderr;
    }

    public String getName() {
        return name;
    }

    public String getAllocation() {
        return allocation;
    }

    public String getEvents() {
        return events;
    }

    public String getStderr() {
        return stderr;
    }
}
