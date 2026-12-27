package io.jenkins.plugins.nomaddeploy;

import com.fasterxml.jackson.databind.node.ObjectNode;
import hudson.AbortException;
import hudson.FilePath;
import hudson.model.Run;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jenkinsci.plugins.workflow.steps.StepContext;
import org.kohsuke.stapler.DataBoundSetter;

/** A step that reads a job file. */
public abstract class JobFileStep extends NomadStep {
    private static final long serialVersionUID = 1L;

    private final String jobFile;
    private LinkedHashMap<String, Object> vars = new LinkedHashMap<>();
    private ArrayList<String> varFiles = new ArrayList<>();
    private LinkedHashMap<String, String> secretVars = new LinkedHashMap<>();

    protected JobFileStep(String jobFile) {
        this.jobFile = jobFile;
    }

    public String getJobFile() {
        return jobFile;
    }

    public Map<String, Object> getVars() {
        return vars;
    }

    @DataBoundSetter
    public void setVars(Map<String, Object> vars) {
        this.vars = new LinkedHashMap<>();
        if (vars != null) {
            vars.forEach((k, v) -> this.vars.put(k, plain(v)));
        }
    }

    public List<String> getVarFiles() {
        return varFiles;
    }

    @DataBoundSetter
    public void setVarFiles(List<String> varFiles) {
        this.varFiles = varFiles == null ? new ArrayList<>() : new ArrayList<>(varFiles);
    }

    public Map<String, String> getSecretVars() {
        return secretVars;
    }

    /** HCL variable name to the ID of secret text credentials. */
    @DataBoundSetter
    public void setSecretVars(Map<String, String> secretVars) {
        this.secretVars = new LinkedHashMap<>();
        if (secretVars != null) {
            secretVars.forEach((k, v) -> this.secretVars.put(k, String.valueOf((Object) v)));
        }
    }

    /** Groovy values (GString, lazy collections) as plain serializable Java ones. */
    private static Object plain(Object o) {
        if (o == null || o instanceof Number || o instanceof Boolean) {
            return o;
        }
        if (o instanceof Collection<?> c) {
            ArrayList<Object> list = new ArrayList<>();
            c.forEach(x -> list.add(plain(x)));
            return list;
        }
        if (o instanceof Map<?, ?> m) {
            LinkedHashMap<String, Object> map = new LinkedHashMap<>();
            m.forEach((k, v) -> map.put(String.valueOf(k), plain(v)));
            return map;
        }
        return o.toString();
    }

    @Override
    Map<String, String> readSecrets(StepContext context) throws Exception {
        Map<String, String> values = new LinkedHashMap<>();
        for (Map.Entry<String, String> variable : secretVars.entrySet()) {
            values.put(variable.getKey(), secret(context.get(Run.class), variable.getValue(), null));
        }
        return values;
    }

    /** Reads the job file and lets Nomad parse it. */
    ObjectNode parseJob(NomadSession session) throws Exception {
        FilePath workspace = session.context.get(FilePath.class);
        String text = read(workspace, jobFile);
        Map<String, Object> variables = new LinkedHashMap<>(vars);
        variables.putAll(session.getSecretVariables());
        if (text.stripLeading().startsWith("{")) {
            if (!variables.isEmpty() || !varFiles.isEmpty()) {
                throw new AbortException("A JSON job file has no variables; use the HCL file");
            }
            return NomadClient.parseJson(text);
        }
        HclVariables.checkDeclared(text, variables.keySet());
        String fileVariables = readVarFiles(workspace);
        clusterDefaults(session, text, fileVariables).forEach(variables::putIfAbsent);
        try {
            return session.client.parseHcl(text, fileVariables + HclVariables.render(variables));
        } catch (NomadException e) {
            throw new AbortException(jobFile + ": " + session.mask(e.getMessage()));
        }
    }

    /** The variables of the cluster that the job declares and the step does not set itself. */
    private Map<String, String> clusterDefaults(NomadSession session, String jobFileText, String fileVariables)
            throws AbortException {
        Map<String, String> defaults = new LinkedHashMap<>();
        for (Map.Entry<String, String> variable : clusterVariables().entrySet()) {
            String name = variable.getKey();
            if (!HclVariables.isDeclared(jobFileText, name)) {
                session.log("The job file declares no variable \"" + name + "\", ignoring the one of the cluster");
            } else if (vars.containsKey(name)
                    || secretVars.containsKey(name)
                    || HclVariables.isSet(fileVariables, name)) {
                session.log("The step overrides the cluster variable \"" + name + "\"");
            } else {
                session.log("Cluster variable " + name + " = " + variable.getValue());
                defaults.put(name, variable.getValue());
            }
        }
        return defaults;
    }

    private String readVarFiles(FilePath workspace) throws Exception {
        StringBuilder contents = new StringBuilder();
        for (String file : varFiles) {
            contents.append(read(workspace, file)).append('\n');
        }
        return contents.toString();
    }

    private static String read(FilePath workspace, String file) throws Exception {
        FilePath path = workspace.child(file);
        if (!path.exists()) {
            throw new AbortException("No such file in the workspace: " + file);
        }
        return path.readToString();
    }
}
