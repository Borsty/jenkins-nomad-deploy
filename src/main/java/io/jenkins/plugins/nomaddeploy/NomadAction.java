package io.jenkins.plugins.nomaddeploy;

import hudson.model.Run;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import jenkins.model.RunAction2;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/** The <i>Nomad</i> page of a build. */
@Restricted(NoExternalUse.class)
public class NomadAction implements RunAction2 {
    private final List<NomadRecord> records = new CopyOnWriteArrayList<>();
    private transient Run<?, ?> run;

    /** Adds a record; steps of parallel branches share one action. */
    static void add(Run<?, ?> run, NomadRecord record) {
        synchronized (run) {
            NomadAction action = run.getAction(NomadAction.class);
            if (action == null) {
                action = new NomadAction();
                action.records.add(record);
                run.addAction(action);
            } else {
                action.records.add(record);
            }
        }
    }

    static Optional<NomadRecord> find(Run<?, ?> run, String id) {
        NomadAction action = run.getAction(NomadAction.class);
        return action == null
                ? Optional.empty()
                : action.records.stream().filter(r -> r.getId().equals(id)).findFirst();
    }

    public List<NomadRecord> getRecords() {
        return records;
    }

    public Run<?, ?> getRun() {
        return run;
    }

    @Override
    public void onAttached(Run<?, ?> r) {
        run = r;
    }

    @Override
    public void onLoad(Run<?, ?> r) {
        run = r;
    }

    @Override
    public String getIconFileName() {
        return "symbol-paper-plane-outline";
    }

    @Override
    public String getDisplayName() {
        return "Nomad";
    }

    @Override
    public String getUrlName() {
        return "nomad-deploy";
    }
}
