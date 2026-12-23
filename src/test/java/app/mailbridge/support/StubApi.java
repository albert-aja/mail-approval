package app.mailbridge.support;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

/** A scripted approval API on localhost. With nothing queued it answers success. */
public final class StubApi {

    public record Reply(int status, String body, Map<String, String> headers, long delayMillis) {
    }

    public record Request(String body, com.sun.net.httpserver.Headers headers) {
    }

    private final Deque<Reply> replies = new ConcurrentLinkedDeque<>();
    public final List<Request> requests = new CopyOnWriteArrayList<>();
    private final HttpServer server;

    public StubApi() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/", exchange -> {
            requests.add(new Request(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8),
                    exchange.getRequestHeaders()));
            Reply reply = replies.poll();
            if (reply == null) {
                reply = new Reply(200, "{\"success\":\"true\",\"message\":\"done\"}", Map.of(), 0);
            }
            try {
                Thread.sleep(reply.delayMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            reply.headers().forEach((k, v) -> exchange.getResponseHeaders().add(k, v));
            byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(reply.status(), body.length == 0 ? -1 : body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r);
            t.setDaemon(true);
            return t;
        }));
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/approve";
    }

    public void reply(int status, String body) {
        replies.add(new Reply(status, body, Map.of(), 0));
    }

    public void reply(Reply reply) {
        replies.add(reply);
    }

    public void reset() {
        replies.clear();
        requests.clear();
    }
}
