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
package co.elastic.apm.lucee;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.matching.RequestPatternBuilder;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

import static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder.responseDefinition;
import static com.github.tomakehurst.wiremock.client.WireMock.any;

/**
 * A mock APM server: accepts everything, and gives back what the agent sent as events, and what other clients sent to it.
 */
class MockApmServer extends GenericContainer<MockApmServer> {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private WireMock wireMock;

    MockApmServer() {
        super("wiremock/wiremock:3.13.2");
        addExposedPorts(8080);
        waitStrategy = Wait.forHealthcheck();
    }

    @Override
    protected void containerIsStarted(com.github.dockerjava.api.command.InspectContainerResponse containerInfo) {
        super.containerIsStarted(containerInfo);
        wireMock = WireMock.create().host(getHost()).port(getMappedPort(8080)).build();
        wireMock.register(any(com.github.tomakehurst.wiremock.matching.UrlPattern.ANY).willReturn(responseDefinition().withStatus(200)));
    }

    void reset() {
        wireMock.resetRequests();
    }

    /** All the events (transactions, spans, errors, ...) of the intake requests received so far. */
    List<JsonNode> events() {
        List<JsonNode> events = new ArrayList<>();
        for (LoggedRequest request : wireMock.find(RequestPatternBuilder.newRequestPattern().withUrl("/intake/v2/events"))) {
            for (String line : inflate(request.getBody()).split("\n")) {
                if (!line.isBlank()) {
                    try {
                        events.add(MAPPER.readTree(line));
                    } catch (Exception e) {
                        throw new IllegalStateException(line, e);
                    }
                }
            }
        }
        return events;
    }

    /** The requests that some other client, like the cfhttp tag, sent to the path of this server. */
    List<LoggedRequest> requestsTo(String path) {
        return wireMock.find(RequestPatternBuilder.newRequestPattern().withUrl(path));
    }

    private static String inflate(byte[] input) {
        // wiremock gives the raw request body, which the agent compressed
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(input);
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            while (!inflater.finished()) {
                int count = inflater.inflate(buffer);
                if (count == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                    break;
                }
                output.write(buffer, 0, count);
            }
            return output.toString(StandardCharsets.UTF_8);
        } catch (DataFormatException e) {
            throw new IllegalStateException(e);
        } finally {
            inflater.end();
        }
    }
}
