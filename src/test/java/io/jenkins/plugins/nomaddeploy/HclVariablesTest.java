package io.jenkins.plugins.nomaddeploy;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import hudson.AbortException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class HclVariablesTest {
    @Test
    void rendersEveryType() throws Exception {
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("image", "app:1.2");
        vars.put("count", 3);
        vars.put("debug", true);
        vars.put("dcs", List.of("a", "b"));
        vars.put("meta", Map.of("k", 1));
        vars.put("none", null);
        assertEquals("""
                image = "app:1.2"
                count = 3
                debug = true
                dcs = ["a", "b"]
                meta = {"k" = 1}
                none = null
                """, HclVariables.render(vars));
    }

    @Test
    void valuesCannotInjectHcl() throws Exception {
        assertEquals(
                "a = \"x\\\"\\nb = \\\\ $${env} %%{if}\"\n",
                HclVariables.render(Map.of("a", "x\"\nb = \\ ${env} %{if}")));
        assertThrows(AbortException.class, () -> HclVariables.render(Map.of("a = 1\nb", "x")));
    }

    @Test
    void undeclaredVariablesFail() {
        String job = "variable \"image\" { type = string }\nvariable count {}\n";
        assertDoesNotThrow(() -> HclVariables.checkDeclared(job, List.of("image", "count")));
        assertThrows(AbortException.class, () -> HclVariables.checkDeclared(job, List.of("imge")));
    }
}
