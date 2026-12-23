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

import co.elastic.apm.agent.MockReporter;
import co.elastic.apm.agent.test.AgentFileAccessor;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.extension.TestWatcher;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Runs the agent in an official Lucee docker image, and checks what it reports for the pages of src/test/resources/webroot.
 * One subclass per supported Lucee line, which only gives the image tag.
 * <p>
 * The tests of the pages are independent: each of them clears what the mock APM server received, requests its page
 * and waits for the events of it.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class AbstractLuceeIT {

    private static final String AGENT_IN_CONTAINER = "/agent/elastic-apm-agent.jar";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** The port Tomcat listens on in the Lucee images, whatever port they declare as exposed. */
    private static final int HTTP_PORT = 8888;

    private final String imageTag;
    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

    /** A failure on its own says little: shows what the agent and Lucee logged, which is also kept in the container logs. */
    @RegisterExtension
    final TestWatcher showLogsOnFailure = new TestWatcher() {
        @Override
        public void testFailed(ExtensionContext context, Throwable cause) {
            System.err.println("---- " + context.getDisplayName() + " failed on lucee/lucee:" + imageTag + ", what the agent and Lucee logged:");
            System.err.println(relevant(lucee.getLogs()));
            try {
                // a mail that could not be delivered is recorded there by Lucee itself
                System.err.println("---- mail.log of Lucee:");
                System.err.println(lucee.execInContainer("sh", "-c", "find /opt/lucee -name mail.log -exec tail -n 40 {} +").getStdout());
            } catch (Exception e) {
                System.err.println("mail.log not available: " + e);
            }
        }
    };

    private MockApmServer apm;
    private GenericContainer<?> mailtrap;
    private GenericContainer<?> lucee;

    /**
     * @param imageTag  tag of the lucee/lucee image
     */
    AbstractLuceeIT(String imageTag) {
        this.imageTag = imageTag;
    }

    @BeforeAll
    void startContainers() {
        apm = new MockApmServer().withNetwork(Network.SHARED).withNetworkAliases("apm-server");
        apm.start();

        // receives the mails of the pages and shows them in its API
        mailtrap = new GenericContainer<>("axllent/mailpit:v1.21")
            .withNetwork(Network.SHARED).withNetworkAliases("mailtrap")
            .withExposedPorts(8025)
            .waitingFor(Wait.forHttp("/api/v1/messages").forPort(8025));
        mailtrap.start();

        lucee = new GenericContainer<>("lucee/lucee:" + imageTag)
            .withNetwork(Network.SHARED)
            .withExposedPorts(HTTP_PORT)
            .withCopyFileToContainer(MountableFile.forHostPath(AgentFileAccessor.getPathToJavaagent()), AGENT_IN_CONTAINER)
            .withCopyFileToContainer(MountableFile.forClasspathResource("webroot"), "/var/www")
            .withEnv("LUCEE_JAVA_OPTS", "-Xms64m -Xmx768m -javaagent:" + AGENT_IN_CONTAINER)
            .withEnv("ELASTIC_APM_SERVER_URL", "http://apm-server:8080")
            .withEnv("ELASTIC_APM_SERVICE_NAME", "lucee-it")
            // events are sent as soon as they are complete: when the transaction is there, so are its spans and errors
            .withEnv("ELASTIC_APM_REPORT_SYNC", "true")
            .withEnv("ELASTIC_APM_METRICS_INTERVAL", "0s")
            .withEnv("ELASTIC_APM_CENTRAL_CONFIG", "false")
            .withEnv("ELASTIC_APM_SPAN_COMPRESSION_ENABLED", "false")
            .withEnv("ELASTIC_APM_LOG_LEVEL", "DEBUG")
            .withStartupTimeout(Duration.ofMinutes(5))
            .waitingFor(Wait.forHttp("/ok.cfm").forPort(HTTP_PORT).forStatusCode(200));
        lucee.start();
    }

    @AfterAll
    void stopContainers() {
        for (GenericContainer<?> container : new GenericContainer<?>[]{lucee, mailtrap, apm}) {
            if (container != null) {
                container.stop();
            }
        }
    }

    /** What the agent reported is checked against the intake schemas, whatever the test looked at. */
    @AfterEach
    void reportedEventsMatchTheIntakeSchemas() {
        MockReporter schemas = new MockReporter();
        for (JsonNode event : apm.events()) {
            if (event.has("transaction")) {
                schemas.verifyTransactionSchema(event.get("transaction"));
            } else if (event.has("span")) {
                schemas.verifySpanSchema(event.get("span"));
            } else if (event.has("error")) {
                schemas.verifyErrorSchema(event.get("error"));
            }
        }
    }

    @BeforeEach
    void clear() throws Exception {
        apm.reset();
        mailtrapRequest("DELETE");
    }

    // ------------------------------------------------------------------------------------------------ the checks

    @Test
    void lockSpans() throws Exception {
        Scenario scenario = run("/lock.cfm");
        assertThat(scenario.transaction).isNotNull();
        assertThat(scenario.spansNamed("CFLock named:live-lock")).hasSize(1);
        assertThat(scenario.spansNamed("CFLock named:live-lock").get(0).path("action").asText()).isEqualTo("lock-exclusive");
        assertThat(scenario.spansNamed("CFLock scoped:application")).hasSize(1);
        assertThat(scenario.spansNamed("CFLock scoped:application").get(0).path("action").asText()).isEqualTo("lock-shared");
        assertThat(scenario.errors).isEmpty();
    }

    @Test
    void cfhttpIsAnExternalSpanAndPropagatesTheTrace() throws Exception {
        Scenario scenario = run("/http.cfm");
        List<JsonNode> external = scenario.spans("external", "http", null);
        assertThat(external).as(scenario.toString()).isNotEmpty();
        List<LoggedRequest> echoed = apm.requestsTo("/echo");
        assertThat(echoed).hasSize(1);
        String traceparent = echoed.get(0).getHeader("traceparent");
        assertThat(traceparent).contains(scenario.transaction.get("trace_id").asText());
        assertThat(scenario.errors).isEmpty();
    }

    @Test
    void abortAndLocationAreNotErrors() throws Exception {
        assertThat(run("/abort.cfm").errors).isEmpty();
        assertThat(run("/location.cfm").errors).isEmpty();
    }

    @Test
    void uncaughtErrorIsReportedOnce() throws Exception {
        // handled by onError of the application, and ending in the error page of Lucee
        for (String page : new String[]{"/error.cfm", "/plain/error.cfm"}) {
            Scenario scenario = run(page);
            assertThat(scenario.errorMessages()).as(page).hasSize(1).allMatch(m -> m.contains("live-boom"));
        }
    }

    @Test
    void caughtErrorsAndMissingFileAreNotReported() throws Exception {
        Scenario scenario = run("/caught.cfm");
        assertThat(scenario.transaction).isNotNull();
        assertThat(scenario.errorMessages()).isEmpty();
    }

    @Test
    void cfexecuteSpanDoesNotReportArguments() throws Exception {
        Scenario scenario = run("/execute.cfm");
        assertThat(scenario.spans("process", null, null).size() + scenario.spans(null, "execute", "process").size())
            .as(scenario.toString()).isGreaterThan(0);
        assertThat(scenario.spansNamed("Execute echo")).isNotEmpty();
        assertThat(scenario.dump()).doesNotContain("live-secret-argument");
    }

    @Test
    void duplicateAndJavaCallsAreSpans() throws Exception {
        Scenario scenario = run("/java.cfm");
        assertThat(scenario.spansWithAction("duplicate")).as(scenario.toString()).isNotEmpty();
        assertThat(scenario.spansWithAction("createObject").size() + scenario.spansWithAction("javaCall").size())
            .as(scenario.toString()).isGreaterThan(0);
    }

    @Test
    void internalRequestIsASpan() throws Exception {
        // the public internalRequest() exists since Lucee 6.0.0.161, before there is only _internalRequest()
        String page = imageTag.matches("5\\..*") ? "/internal5.cfm" : "/internal.cfm";
        Scenario scenario = run(page);
        assertThat(scenario.spansWithAction("internalRequest")).as(scenario + " " + scenario.body).isNotEmpty();
    }

    @Test
    void internalRequestInsideAnotherSpanKeepsTheActivationStackConsistent() throws Exception {
        // the hook of the application is a span, and it is active while the internal request runs
        String page = imageTag.matches("5\\..*") ? "/nested5/index.cfm" : "/nested/index.cfm";
        Scenario scenario = run(page);
        List<JsonNode> hooks = scenario.spansWithAction("onRequestStart");
        List<JsonNode> internal = scenario.spansWithAction("internalRequest");
        assertThat(hooks).as(scenario.toString()).hasSize(1);
        assertThat(internal).as(scenario.toString()).hasSize(1);
        assertThat(internal.get(0).path("parent_id").asText()).as("the internal request is a child of the hook")
            .isEqualTo(hooks.get(0).get("id").asText());
        assertThat(lucee.getLogs()).as("the agent complains when a context is deactivated out of order")
            .doesNotContain("Deactivating a context");
    }

    @Test
    void mailIsSubmittedInTheRequestAndDeliveredByTheSpoolerInTheSameTrace() throws Exception {
        Scenario scenario = run("/mail.cfm");
        List<JsonNode> submit = scenario.spansWithAction("submit");
        assertThat(submit).as(scenario.toString()).hasSize(1);
        assertThat(submit.get(0).path("name").asText()).isEqualTo("cfmail");

        JsonNode delivery = spoolerTransaction(scenario.transaction.get("trace_id").asText());
        assertThat(delivery.path("type").asText()).isEqualTo("scheduled");
        assertThat(delivery.path("parent_id").asText()).as("the delivery continues the submission").isEqualTo(submit.get(0).get("id").asText());
        assertThat(delivery.path("outcome").asText()).isEqualTo("success");

        String id = delivery.get("id").asText();
        List<JsonNode> sends = Scenario.spansOf(apm.events(), id).stream()
            .filter(s -> "mailer".equals(s.path("subtype").asText()) && "send".equals(s.path("action").asText())).collect(java.util.stream.Collectors.toList());
        assertThat(sends).isNotEmpty();
        assertThat(sends.get(0).toString()).contains("mailtrap");
        assertThat(Scenario.errorsOf(apm.events(), id)).isEmpty();

        await().atMost(30, TimeUnit.SECONDS).untilAsserted(() ->
            assertThat(mailtrapRequest("GET")).contains("live-mail-subject"));
        // what the mail is about is the application's business, not the monitoring's
        String reported = apm.events().toString();
        assertThat(reported).doesNotContain("to-live@example.test", "live-mail-subject", "live-mail-body");
    }

    @Test
    void failedDeliveryIsAFailedTransactionWithTheError() throws Exception {
        Scenario scenario = run("/mail-refused.cfm");
        // the request itself is fine, the failure happens in the spooler
        assertThat(scenario.status).isEqualTo(200);
        assertThat(scenario.errors).isEmpty();

        JsonNode delivery = spoolerTransaction(scenario.transaction.get("trace_id").asText());
        assertThat(delivery.path("outcome").asText()).isEqualTo("failure");
        await().atMost(30, TimeUnit.SECONDS).untilAsserted(() ->
            assertThat(Scenario.errorsOf(apm.events(), delivery.get("id").asText())).isNotEmpty());
        assertThat(mailtrapRequest("GET")).doesNotContain("live-mail-subject");
    }

    @Test
    void synchronousMailIsASpanOfTheRequest() throws Exception {
        Scenario scenario = run("/mail-sync.cfm");
        assertThat(scenario.spansWithAction("submit")).as(scenario.toString()).isNotEmpty();
        assertThat(scenario.spans(null, "mailer", "send")).as(scenario.toString()).isNotEmpty();
        assertThat(scenario.errors).isEmpty();
        await().atMost(30, TimeUnit.SECONDS).untilAsserted(() ->
            assertThat(mailtrapRequest("GET")).contains("live-mail-subject"));
    }

    // ------------------------------------------------------------------------------------------------ helpers

    /** The log of the container is mostly the debug output of the agent tracing types and spans: keeps the end of what is worth reading. */
    private static String relevant(String logs) {
        List<String> lines = java.util.Arrays.stream(logs.split("\n"))
            // what the plugin logged, the warnings and the errors: the rest is the agent tracing every type and span
            .filter(l -> l.contains("agent.lucee.") || l.matches(".* (WARN|ERROR) .*") || l.contains("Exception"))
            .collect(java.util.stream.Collectors.toList());
        return String.join("\n", lines.subList(Math.max(0, lines.size() - 150), lines.size()));
    }

    /** Requests the page, and returns what the agent reported for it. */
    private Scenario run(String path) throws Exception {
        apm.reset();
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(
            "http://" + lucee.getHost() + ":" + lucee.getMappedPort(HTTP_PORT) + path)).timeout(Duration.ofSeconds(60)).GET().build(),
            HttpResponse.BodyHandlers.ofString());

        JsonNode transaction = await().atMost(30, TimeUnit.SECONDS).pollInterval(500, TimeUnit.MILLISECONDS)
            .until(() -> transactionOf(path), t -> t != null);
        return new Scenario(response.statusCode(), response.body(), transaction, apm.events());
    }

    private JsonNode transactionOf(String path) {
        JsonNode found = null;
        for (JsonNode event : apm.events()) {
            if (event.has("transaction")
                && path.equals(event.get("transaction").path("context").path("request").path("url").path("pathname").asText())) {
                found = event.get("transaction");
            }
        }
        return found;
    }

    /** The transaction of the first delivery attempt of the mail submitted in the trace. */
    private JsonNode spoolerTransaction(String traceId) {
        Supplier<JsonNode> find = () -> {
            for (JsonNode event : apm.events()) {
                if (event.has("transaction")
                    && "Lucee mail spooler".equals(event.get("transaction").path("name").asText())
                    && traceId.equals(event.get("transaction").path("trace_id").asText())) {
                    return event.get("transaction");
                }
            }
            return null;
        };
        // the spooler tries the delivery in its own thread, shortly after the submission
        return await().atMost(60, TimeUnit.SECONDS).pollInterval(500, TimeUnit.MILLISECONDS).until(find::get, t -> t != null);
    }

    private String mailtrapRequest(String method) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(
                "http://" + mailtrap.getHost() + ":" + mailtrap.getMappedPort(8025) + "/api/v1/messages"))
                .method(method, HttpRequest.BodyPublishers.noBody()).build(),
            HttpResponse.BodyHandlers.ofString()).body();
    }
}
