package io.jenkins.plugins.nomaddeploy;

import hudson.AbortException;
import hudson.init.Terminator;
import hudson.model.Run;
import hudson.util.DaemonThreadFactory;
import hudson.util.NamingThreadFactory;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jenkinsci.plugins.workflow.steps.StepContext;
import org.jenkinsci.plugins.workflow.steps.StepExecution;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Runs a step in a background thread and goes on watching the rollout after a Jenkins restart.
 * Public because Jenkins calls the terminator by reflection.
 */
@Restricted(NoExternalUse.class)
public class NomadExecution extends StepExecution {
    private static final long serialVersionUID = 1L;
    private static final Logger LOGGER = Logger.getLogger(NomadExecution.class.getName());
    private static final Set<NomadExecution> ACTIVE = ConcurrentHashMap.newKeySet();
    private static final ExecutorService POOL = Executors.newCachedThreadPool(
            new NamingThreadFactory(new DaemonThreadFactory(), NomadExecution.class.getName()));

    private final NomadStep step;
    private final String recordId = UUID.randomUUID().toString();
    private final RolloutState state = new RolloutState();
    private transient volatile boolean stopped;
    private transient volatile Future<?> worker;

    NomadExecution(NomadStep step, StepContext context) {
        super(context);
        this.step = step;
    }

    @Override
    public boolean start() {
        startWorker();
        return false;
    }

    @Override
    public void onResume() {
        startWorker();
    }

    @Override
    public void stop(Throwable cause) throws Exception {
        stopWorker();
        Run<?, ?> run = getContext().get(Run.class);
        Optional<NomadRecord> running =
                NomadAction.find(run, recordId).filter(r -> r.getStatus() == NomadRecord.Status.RUNNING);
        if (running.isPresent()) {
            running.get()
                    .finish(
                            NomadRecord.Status.ABORTED,
                            state.registered ? "Step aborted; the rollout goes on in Nomad" : "Step aborted");
            run.save();
        }
        getContext().onFailure(cause);
    }

    /** The step resumes with the next start; a thread that outlives this Jenkins must not end it. */
    @Terminator
    public static void stopAllWorkers() {
        ACTIVE.forEach(NomadExecution::stopWorker);
    }

    private void startWorker() {
        ACTIVE.add(this);
        worker = POOL.submit(this::work);
    }

    private void stopWorker() {
        stopped = true;
        worker.cancel(true);
        ACTIVE.remove(this);
    }

    private void work() {
        try {
            Object result = runStep();
            if (!stopped) {
                getContext().onSuccess(result);
            }
        } catch (Exception e) {
            if (stopped) {
                LOGGER.log(Level.FINE, "After the step was stopped", e);
            } else {
                getContext().onFailure(e);
            }
        } finally {
            ACTIVE.remove(this);
        }
    }

    private Object runStep() throws Exception {
        Run<?, ?> run = getContext().get(Run.class);
        NomadRecord record = findOrCreateRecord(run);
        try {
            NomadSession session = new NomadSession(step, getContext(), record, state);
            record.finish(changeAndWatch(session));
            session.log(record.toString());
            return session.result();
        } catch (Exception e) {
            if (!stopped) {
                record.finish(NomadRecord.Status.FAILED, String.valueOf(e.getMessage()));
            }
            throw e instanceof NomadException ? new AbortException(e.getMessage()) : e; // no stack trace in the log
        } finally {
            if (!stopped) {
                run.save();
            }
        }
    }

    private NomadRecord findOrCreateRecord(Run<?, ?> run) throws AbortException {
        Optional<NomadRecord> existing = NomadAction.find(run, recordId);
        if (existing.isPresent()) {
            return existing.get();
        }
        NomadRecord created = new NomadRecord(recordId, step.getDescriptor().getFunctionName(), step.clusterName());
        NomadAction.add(run, created);
        return created;
    }

    private NomadRecord.Status changeAndWatch(NomadSession session) throws Exception {
        if (state.registered) {
            session.log("Jenkins restarted, watching the rollout again");
        } else {
            Optional<NomadRecord.Status> status = step.changeNomad(session);
            if (status.isPresent()) {
                return status.get();
            }
            getContext().get(Run.class).save();
        }
        return new RolloutWatcher(session).await();
    }
}
