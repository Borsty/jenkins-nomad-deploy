package io.jenkins.plugins.nomaddeploy;

import java.io.IOException;

/** Nomad answered with an HTTP error. */
class NomadException extends IOException {
    private static final long serialVersionUID = 1L;

    private final int status;

    NomadException(int status, String message) {
        super(message);
        this.status = status;
    }

    int getStatus() {
        return status;
    }
}
