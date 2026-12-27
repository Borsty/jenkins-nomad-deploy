package io.jenkins.plugins.nomaddeploy;

import hudson.remoting.Callable;
import hudson.remoting.VirtualChannel;
import java.io.File;
import java.io.IOException;
import jenkins.MasterToSlaveFileCallable;

/** Runs a request on the machine a workspace is on. */
class Relay extends MasterToSlaveFileCallable<HttpCall.Response> {
    private static final long serialVersionUID = 1L;

    private final Callable<HttpCall.Response, IOException> call;

    Relay(Callable<HttpCall.Response, IOException> call) {
        this.call = call;
    }

    @Override
    public HttpCall.Response invoke(File workspace, VirtualChannel channel) throws IOException {
        return call.call();
    }
}
