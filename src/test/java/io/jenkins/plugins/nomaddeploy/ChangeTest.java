package io.jenkins.plugins.nomaddeploy;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class ChangeTest {
    private static List<String> describe(String fields, String... secrets) throws Exception {
        String diff = "{\"Type\":\"Edited\",\"Fields\":[" + fields + "]}";
        return Change.of(NomadClient.JSON.readTree(diff), List.of(secrets)).stream()
                .map(Change::toString)
                .toList();
    }

    private static String field(String type, String name, String oldValue, String newValue) {
        return "{\"Type\":\"%s\",\"Name\":\"%s\",\"Old\":\"%s\",\"New\":\"%s\"}"
                .formatted(type, name, oldValue, newValue);
    }

    @Test
    void showsAddedDeletedAndEditedFields() throws Exception {
        String fields = String.join(
                ",",
                field("Added", "Env[A]", "", "1"),
                field("Deleted", "Env[B]", "2", ""),
                field("Edited", "Count", "3", "4"),
                field("None", "Type", "service", "service"));
        assertEquals(List.of("+ Env[A]: \"1\"", "- Env[B]: \"2\"", "~ Count: \"3\" → \"4\""), describe(fields));
    }

    @Test
    void rotatedSecretHidesTheOldValueToo() throws Exception {
        assertEquals(
                List.of("~ Env[DB]: \"****\" → \"****\""),
                describe(field("Edited", "Env[DB]", "previous", "current"), "current"));
    }

    @Test
    void sensitiveNamesAreHiddenButNotNomadsOwnFields() throws Exception {
        String fields = field("Edited", "Env[API_TOKEN]", "a", "b") + "," + field("Edited", "SecretsMB", "0", "1");
        assertEquals(List.of("~ Env[API_TOKEN]: \"****\" → \"****\"", "~ SecretsMB: \"0\" → \"1\""), describe(fields));
    }

    @Test
    void newJobHasNothingToCompare() throws Exception {
        String diff = "{\"Type\":\"Added\",\"Fields\":[" + field("Added", "Name", "", "web") + "]}";
        assertEquals(List.of(), Change.of(NomadClient.JSON.readTree(diff), List.of()));
    }
}
