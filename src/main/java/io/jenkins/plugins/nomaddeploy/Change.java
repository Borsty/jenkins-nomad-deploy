package io.jenkins.plugins.nomaddeploy;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.regex.Pattern;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/** One changed field of a Nomad plan. */
@Restricted(NoExternalUse.class)
public class Change {
    /** Only user-defined keys such as {@code Env[DB_PASSWORD]}, not Nomad's own fields. */
    private static final Pattern SENSITIVE_NAME =
            Pattern.compile("(?i)\\[.*(passw|passphrase|secret|token|credential|api.?key|private.?key)");

    private static final int MAX_VALUE_LENGTH = 1000;

    private final String type;
    private final String path;
    private final String oldValue;
    private final String newValue;

    Change(String type, String path, String oldValue, String newValue) {
        this.type = type;
        this.path = path;
        this.oldValue = oldValue;
        this.newValue = newValue;
    }

    /** {@code +}, {@code -} or {@code ~} */
    public String getSymbol() {
        return switch (type) {
            case "Added" -> "+";
            case "Deleted" -> "-";
            default -> "~";
        };
    }

    public String getPath() {
        return path;
    }

    public String getOldValue() {
        return oldValue;
    }

    public String getNewValue() {
        return newValue;
    }

    @Override
    public String toString() {
        return getSymbol() + " " + path + ": "
                + switch (getSymbol()) {
                    case "+" -> quote(newValue);
                    case "-" -> quote(oldValue);
                    default -> quote(oldValue) + " → " + quote(newValue);
                };
    }

    private static String quote(String s) {
        return '"' + s.replaceAll("\\R", "\\\\n") + '"';
    }

    /** The changed fields of a plan; for a new job there is nothing to compare. */
    static List<Change> of(JsonNode diff, Collection<String> secrets) {
        List<Change> changes = new ArrayList<>();
        if (!isNewJob(diff)) {
            collect(diff, "", secrets, changes);
        }
        return changes;
    }

    static boolean isNewJob(JsonNode diff) {
        return diff.path("Type").asText().equals("Added");
    }

    private static void collect(JsonNode node, String path, Collection<String> secrets, List<Change> changes) {
        for (JsonNode field : node.path("Fields")) {
            if (!field.path("Type").asText().equals("None")) {
                changes.add(ofField(field, path, secrets));
            }
        }
        for (String children : List.of("Objects", "TaskGroups", "Tasks")) {
            for (JsonNode child : node.path(children)) {
                collect(child, path + child.path("Name").asText() + " › ", secrets, changes);
            }
        }
    }

    /** If one side is secret, so is the other: after a rotation only the new value is known. */
    private static Change ofField(JsonNode field, String path, Collection<String> secrets) {
        String name = field.path("Name").asText();
        String oldValue = field.path("Old").asText("");
        String newValue = field.path("New").asText("");
        boolean secret =
                SENSITIVE_NAME.matcher(name).find() || containsAny(oldValue, secrets) || containsAny(newValue, secrets);
        return new Change(
                field.path("Type").asText(), path + name, display(oldValue, secret), display(newValue, secret));
    }

    private static boolean containsAny(String value, Collection<String> secrets) {
        return secrets.stream().anyMatch(secret -> !secret.isEmpty() && value.contains(secret));
    }

    private static String display(String value, boolean secret) {
        return secret && !value.isEmpty() ? Text.MASK : Text.cut(value, MAX_VALUE_LENGTH);
    }
}
