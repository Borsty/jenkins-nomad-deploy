package io.jenkins.plugins.nomaddeploy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** Answers like Nomad 2.1 (shapes taken from a real one). The last answer of a path is repeated. */
class FakeNomad implements AutoCloseable {
    record Request(String method, String path, String query, String token, String body) {}

    final List<Request> requests = new CopyOnWriteArrayList<>();
    private final Map<String, Deque<String>> answers = new ConcurrentHashMap<>();
    private final HttpServer server;

    FakeNomad() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", this::handle);
        server.start();
        on("/v1/jobs/parse", "{\"ID\":\"web\",\"Name\":\"web\",\"Type\":\"service\",\"Namespace\":null}");
        on("/v1/job/web/plan", """
                {"JobModifyIndex":7,"FailedTGAllocs":null,"Warnings":"",
                 "Annotations":{"DesiredTGUpdates":{"app":{"DestructiveUpdate":2,"Ignore":0}}},
                 "Diff":{"Type":"Edited","Fields":null,"TaskGroups":[{"Name":"app","Tasks":[{"Name":"srv","Fields":[
                    {"Name":"Env[DB_PASSWORD]","Old":"old-secret","New":"new-secret","Type":"Edited"}],
                  "Objects":[{"Name":"Config","Fields":[
                    {"Name":"image","Old":"web:1","New":"web:2","Type":"Edited"},
                    {"Name":"command","Old":"x","New":"x","Type":"None"}]}]}]}]}}""");
        on("/v1/jobs", "{\"EvalID\":\"e1\",\"JobModifyIndex\":8}");
        on("/v1/job/web", "{\"ID\":\"web\",\"Version\":4}");
        on("/v1/evaluation/e1", "{\"Status\":\"complete\",\"DeploymentID\":\"d1\",\"FailedTGAllocs\":null}");
    }

    static String deployment(String status, String description, int healthy, int canaries, boolean promoted) {
        return """
                {"ID":"d1","JobID":"web","JobVersion":4,"Status":"%s","StatusDescription":"%s","TaskGroups":{"app":
                 {"DesiredTotal":2,"PlacedAllocs":2,"HealthyAllocs":%d,"UnhealthyAllocs":0,"DesiredCanaries":%d,
                  "Promoted":%b,"AutoPromote":false}}}""".formatted(status, description, healthy, canaries, promoted);
    }

    FakeNomad on(String path, String... bodies) {
        answers.put(path, new ArrayDeque<>(List.of(bodies)));
        return this;
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    List<String> bodies(String path) {
        return requests.stream()
                .filter(r -> r.path.equals(path) && r.method.equals("POST"))
                .map(Request::body)
                .toList();
    }

    private void handle(HttpExchange x) throws IOException {
        String path = x.getRequestURI().getPath();
        requests.add(new Request(
                x.getRequestMethod(),
                path,
                x.getRequestURI().getQuery(),
                x.getRequestHeaders().getFirst("X-Nomad-Token"),
                new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
        Deque<String> queue = answers.get(path);
        String body;
        int status = 200;
        if (queue == null) {
            status = 404;
            body = "no such thing";
        } else {
            synchronized (queue) {
                body = queue.size() > 1 ? queue.poll() : queue.peek();
            }
            if (body.startsWith("HTTP ")) {
                status = Integer.parseInt(body.substring(5, 8));
                body = body.substring(8).strip();
            }
        }
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        x.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        x.getResponseBody().write(bytes);
        x.close();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
