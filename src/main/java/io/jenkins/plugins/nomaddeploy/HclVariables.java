package io.jenkins.plugins.nomaddeploy;

import hudson.AbortException;
import java.util.Collection;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Pipeline values as an HCL2 variables file. */
final class HclVariables {
    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_-]*");

    private HclVariables() {}

    static String render(Map<String, ?> vars) throws AbortException {
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, ?> e : vars.entrySet()) {
            if (!isName(e.getKey())) {
                throw new AbortException("Not a valid HCL variable name: " + e.getKey());
            }
            out.append(e.getKey()).append(" = ").append(value(e.getValue())).append('\n');
        }
        return out.toString();
    }

    /** Nomad's API silently ignores undeclared variables, so a typo would deploy the default value. */
    static void checkDeclared(String jobFile, Collection<String> names) throws AbortException {
        for (String name : names) {
            if (!isDeclared(jobFile, name)) {
                throw new AbortException("The job file declares no variable \"" + name + "\"");
            }
        }
    }

    static boolean isDeclared(String jobFile, String name) {
        return Pattern.compile("(?m)^\\s*variable\\s+\"?" + Pattern.quote(name) + "\"?\\s*\\{")
                .matcher(jobFile)
                .find();
    }

    /** Whether a variables file sets the variable; indented lines belong to a map. */
    static boolean isSet(String variablesFile, String name) {
        return Pattern.compile("(?m)^" + Pattern.quote(name) + "\\s*=")
                .matcher(variablesFile)
                .find();
    }

    static boolean isName(String name) {
        return NAME.matcher(name).matches();
    }

    private static String value(Object o) {
        if (o == null || o instanceof Number || o instanceof Boolean) {
            return String.valueOf(o);
        }
        if (o instanceof Collection<?> c) {
            return c.stream().map(HclVariables::value).collect(Collectors.joining(", ", "[", "]"));
        }
        if (o instanceof Map<?, ?> m) {
            return m.entrySet().stream()
                    .map(e -> quote(String.valueOf(e.getKey())) + " = " + value(e.getValue()))
                    .collect(Collectors.joining(", ", "{", "}"));
        }
        return quote(o.toString()); // HCL converts "3" for a number variable itself
    }

    private static String quote(String s) {
        return '"'
                + s.replace("\\", "\\\\")
                        .replace("\"", "\\\"")
                        .replace("\n", "\\n")
                        .replace("\r", "\\r")
                        .replace("\t", "\\t")
                        .replace("${", "$${")
                        .replace("%{", "%%{")
                + '"';
    }
}
