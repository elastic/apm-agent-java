/*
 * Licensed to Elasticsearch B.V. under one or more contributor
 * license agreements. See the NOTICE file distributed with
 * this work for additional information regarding copyright
 * ownership. Elasticsearch B.V. licenses this file to you under
 * the Apache License, Version 2.0 (the "License"); you may
 * not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package co.elastic.apm.agent.lucee;

import co.elastic.apm.agent.impl.transaction.SpanImpl;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Calls the internal HTTP helper of the Lucee release under test against a local server.
 */
class LuceeHttpEngineInstrumentationTest extends LuceeInstrumentationTestBase {

    private HttpServer server;
    private final Map<String, String> receivedHeaders = new ConcurrentHashMap<>();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/ok", exchange -> {
            exchange.getRequestHeaders().forEach((k, v) -> receivedHeaders.put(k.toLowerCase(), v.get(0)));
            byte[] body = "ok".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/missing", exchange -> {
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private void get(String path) throws Exception {
        get(new URL("http://localhost:" + server.getAddress().getPort() + path));
    }

    private void get(URL url) throws Exception {
        // 5.x - 7.x have the engine in HTTPEngine4Impl, it moved to HTTPEngine(Basic) in 8.0
        String engine = classExists("lucee.commons.net.http.httpclient.HTTPEngine4Impl")
            ? "lucee.commons.net.http.httpclient.HTTPEngine4Impl" : "lucee.commons.net.http.HTTPEngine";
        LuceeRuntime.invokeStaticWithDefaults(engine, "get", LuceeRuntime.load("lucee.commons.net.http.HTTPResponse"), url);
    }

    private static boolean classExists(String name) {
        try {
            LuceeRuntime.load(name);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    @Test
    void outgoingRequestIsAnExitSpanAndPropagatesTheTraceContext() throws Exception {
        get("/ok");

        SpanImpl span = singleSpan();
        assertThat(span.getNameAsString()).isEqualTo("GET localhost");
        assertThat(span.getType()).isEqualTo("external");
        assertThat(span.getSubtype()).isEqualTo("http");
        assertThat(span.getContext().getHttp().getStatusCode()).isEqualTo(200);
        assertThat(span.getContext().getHttp().getUrl().toString()).endsWith("/ok");
        assertThat(span.getContext().getDestination().getPort()).isEqualTo(server.getAddress().getPort());
        assertThat(receivedHeaders).containsKey("traceparent");
        assertThat(receivedHeaders.get("traceparent")).contains(span.getTraceContext().getTraceId().toString());
    }

    @Test
    void failedCallCapturesTheExceptionAndHasNoStatus() throws Exception {
        int closedPort;
        try (java.net.ServerSocket socket = new java.net.ServerSocket(0, 0, InetAddress.getLoopbackAddress())) {
            closedPort = socket.getLocalPort();
        }

        assertThatThrownBy(() -> get(new URL("http://localhost:" + closedPort + "/")))
            .isInstanceOf(IOException.class);

        SpanImpl span = singleSpan();
        assertThat(span.getNameAsString()).isEqualTo("GET localhost");
        assertThat(span.getContext().getHttp().getStatusCode()).isZero();
        assertThat(reporter.getErrors()).hasSize(1);
    }

    @Test
    void errorStatusIsCaptured() throws Exception {
        get("/missing");

        assertThat(singleSpan().getContext().getHttp().getStatusCode()).isEqualTo(404);
    }
}
