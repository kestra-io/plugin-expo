package io.kestra.plugin.expo;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import com.sun.net.httpserver.HttpServer;
import io.kestra.core.junit.annotations.KestraTest;
import io.kestra.core.models.property.Property;
import io.kestra.core.runners.RunContextFactory;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

@KestraTest
class ExpoSendTest {
    @Inject
    private RunContextFactory runContextFactory;

    @Test
    void run_chunksRecipientsBy100() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/send", exchange -> {
            calls.incrementAndGet();
            byte[] response = "{\"data\":[{\"status\":\"ok\",\"id\":\"1\"}]}".getBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();

        try {
            List<String> tokens = IntStream.range(0, 250).mapToObj(i -> "ExponentPushToken[" + i + "]").toList();

            ExpoSend task = ExpoSend.builder()
                .url(Property.ofValue("http://127.0.0.1:" + server.getAddress().getPort() + "/send"))
                .to(Property.ofValue(tokens))
                .title(Property.ofValue("Hello"))
                .body(Property.ofValue("World"))
                .data(Property.ofValue(Map.of("k", "v")))
                .build();

            ExpoSend.Output output = task.run(runContextFactory.of());

            assertThat(calls.get(), is(3));
            assertThat(output.getTickets().size(), is(3));
        } finally {
            server.stop(0);
        }
    }
}
