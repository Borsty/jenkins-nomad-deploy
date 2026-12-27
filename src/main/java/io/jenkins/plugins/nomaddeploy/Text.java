package io.jenkins.plugins.nomaddeploy;

import java.util.Collection;

final class Text {
    static final String MASK = "****";

    private Text() {}

    static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    static String lastLines(String s, int lines) {
        String[] all = s.stripTrailing().split("\\R");
        return String.join("\n", java.util.Arrays.asList(all).subList(Math.max(0, all.length - lines), all.length));
    }

    static String mask(String s, Collection<String> secrets) {
        if (s == null) {
            return null;
        }
        for (String secret : secrets) {
            if (!secret.isEmpty()) {
                s = s.replace(secret, MASK);
            }
        }
        return s;
    }
}
