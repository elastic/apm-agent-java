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
package co.elastic.apm.agent.springai;

import co.elastic.apm.agent.AbstractInstrumentationTest;
import co.elastic.apm.agent.impl.transaction.SpanImpl;
import co.elastic.apm.agent.impl.transaction.TransactionImpl;
import co.elastic.apm.agent.tracer.Outcome;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.server.McpStatelessServerFeatures;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;
import org.springframework.ai.mcp.McpToolUtils;
import org.springframework.ai.mcp.annotation.method.tool.AsyncMcpToolMethodCallback;
import org.springframework.ai.mcp.annotation.method.tool.AsyncStatelessMcpToolMethodCallback;
import org.springframework.ai.mcp.annotation.method.tool.ReturnMode;
import org.springframework.ai.mcp.annotation.method.tool.SyncMcpToolMethodCallback;
import org.springframework.ai.mcp.annotation.method.tool.SyncStatelessMcpToolMethodCallback;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static co.elastic.apm.agent.testutils.assertions.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

class SpringAiMcpServerInstrumentationTest extends AbstractInstrumentationTest {

    private static final String TRACE_ID = "0af7651916cd43dd8448eb211c80319c";
    private static final String PARENT_ID = "b9c7c989f97918e1";

    @Test
    void tracesSynchronousStatefulMcpToolCallWithRemoteParent() throws Exception {
        SyncMcpToolMethodCallback callback = new SyncMcpToolMethodCallback(
            ReturnMode.TEXT, toolMethod(), new TestMcpTools());

        callback.apply(null, request());

        assertTransaction(reporter.getFirstTransaction());
    }

    @Test
    void tracesSynchronousStatelessMcpToolCall() throws Exception {
        SyncStatelessMcpToolMethodCallback callback = new SyncStatelessMcpToolMethodCallback(
            ReturnMode.TEXT, toolMethod(), new TestMcpTools());

        callback.apply(null, request());

        assertTransaction(reporter.getFirstTransaction());
    }

    @Test
    void tracesMcpToolCallWithoutRequestMetadata() throws Exception {
        SyncMcpToolMethodCallback callback = new SyncMcpToolMethodCallback(
            ReturnMode.TEXT, toolMethod(), new TestMcpTools());

        callback.apply(null, new McpSchema.CallToolRequest(
            "weather", Collections.singletonMap("city", "Berlin"), null));

        assertThat(reporter.getFirstTransaction())
            .hasName("tools/call weather")
            .hasOutcome(Outcome.SUCCESS);
    }

    @Test
    void tracesMethodToolCallbackProviderCallWithoutClientTraceContext() {
        McpServerFeatures.SyncToolSpecification specification =
            McpToolUtils.toSyncToolSpecification(methodToolCallback());

        specification.callHandler().apply(mock(McpSyncServerExchange.class), requestWithoutMetadata());

        assertMethodToolCallbackTransactionAndSpan();
    }

    @Test
    void tracesStatelessMethodToolCallbackProviderCallWithoutClientTraceContext() {
        McpStatelessServerFeatures.SyncToolSpecification specification =
            McpToolUtils.toStatelessSyncToolSpecification(methodToolCallback(), null);

        specification.callHandler().apply(McpTransportContext.EMPTY, requestWithoutMetadata());

        assertMethodToolCallbackTransactionAndSpan();
    }

    @Test
    void tracesAsynchronousStatefulMcpToolCallUntilCompletion() throws Exception {
        AsyncMcpToolMethodCallback callback = new AsyncMcpToolMethodCallback(
            ReturnMode.TEXT, asyncToolMethod(), new TestMcpTools());

        callback.apply(null, request()).block();

        assertTransaction(reporter.getFirstTransaction());
    }

    @Test
    void tracesAsynchronousStatelessMcpToolCallUntilCompletion() throws Exception {
        AsyncStatelessMcpToolMethodCallback callback = new AsyncStatelessMcpToolMethodCallback(
            ReturnMode.TEXT, asyncToolMethod(), new TestMcpTools());

        callback.apply(null, request()).block();

        assertTransaction(reporter.getFirstTransaction());
    }

    @Test
    void endsAsynchronousMcpToolCallWhenSubscriptionIsCancelled() throws Exception {
        AsyncMcpToolMethodCallback callback = new AsyncMcpToolMethodCallback(
            ReturnMode.TEXT, neverCompletingToolMethod(), new TestMcpTools());

        Disposable subscription = callback.apply(null, request()).subscribe();
        assertThat(reporter.getTransactions()).isEmpty();
        subscription.dispose();

        assertTransaction(reporter.getFirstTransaction());
    }

    @Test
    void capturesMcpToolArgumentsAndResultWhenEnabled() throws Exception {
        doReturn(true).when(config.getConfig(SpringAiConfiguration.class)).isCaptureSpringAiContent();
        SyncMcpToolMethodCallback callback = new SyncMcpToolMethodCallback(
            ReturnMode.TEXT, toolMethod(), new TestMcpTools());

        callback.apply(null, request());

        assertThat(reporter.getFirstTransaction())
            .hasOtelAttribute("gen_ai.tool.call.arguments", "{\"city\":\"Berlin\"}")
            .hasOtelAttribute("gen_ai.tool.call.result", "[{\"text\":\"sunny\"}]");
    }

    @Test
    void marksMcpToolErrorResultAsFailure() throws Exception {
        SyncMcpToolMethodCallback callback = new SyncMcpToolMethodCallback(
            ReturnMode.TEXT, failingToolMethod(), new TestMcpTools());

        McpSchema.CallToolResult result = callback.apply(null, request());

        assertThat(result.isError()).isTrue();
        assertThat(reporter.getFirstTransaction()).hasOutcome(Outcome.FAILURE);
    }

    private static void assertTransaction(TransactionImpl transaction) {
        assertThat(transaction)
            .hasName("tools/call weather")
            .hasType("request")
            .hasOutcome(Outcome.SUCCESS)
            .hasOtelAttribute("mcp.method.name", "tools/call")
            .hasOtelAttribute("gen_ai.operation.name", "execute_tool")
            .hasOtelAttribute("gen_ai.tool.name", "weather");
        assertThat(transaction.getTraceContext().getTraceId().toString()).isEqualTo(TRACE_ID);
        assertThat(transaction.getTraceContext().getParentId().toString()).isEqualTo(PARENT_ID);
    }

    private void assertMethodToolCallbackTransactionAndSpan() {
        TransactionImpl transaction = reporter.getFirstTransaction();
        assertThat(transaction)
            .hasName("tools/call weather")
            .hasType("request")
            .hasOutcome(Outcome.SUCCESS);
        assertThat(transaction.getTraceContext().getParentId().isEmpty()).isTrue();

        SpanImpl span = reporter.getFirstSpan();
        assertThat(span)
            .hasName("execute_tool weather")
            .hasParent(transaction);
        assertThat(reporter.getSpans()).hasSize(1);
    }

    private static McpSchema.CallToolRequest request() {
        Map<String, Object> arguments = Collections.singletonMap("city", "Berlin");
        Map<String, Object> meta = new HashMap<>();
        meta.put("traceparent", "00-" + TRACE_ID + "-" + PARENT_ID + "-01");
        return new McpSchema.CallToolRequest("weather", arguments, meta);
    }

    private static McpSchema.CallToolRequest requestWithoutMetadata() {
        return new McpSchema.CallToolRequest(
            "weather", Collections.singletonMap("city", "Berlin"), null);
    }

    private static ToolCallback methodToolCallback() {
        return MethodToolCallbackProvider.builder()
            .toolObjects(new MethodToolProviderTools())
            .build()
            .getToolCallbacks()[0];
    }

    private static Method toolMethod() throws NoSuchMethodException {
        return TestMcpTools.class.getDeclaredMethod("weather");
    }

    private static Method asyncToolMethod() throws NoSuchMethodException {
        return TestMcpTools.class.getDeclaredMethod("asyncWeather");
    }

    private static Method neverCompletingToolMethod() throws NoSuchMethodException {
        return TestMcpTools.class.getDeclaredMethod("neverCompletingWeather");
    }

    private static Method failingToolMethod() throws NoSuchMethodException {
        return TestMcpTools.class.getDeclaredMethod("failingWeather");
    }

    static class TestMcpTools {
        public String weather() {
            return "sunny";
        }

        public Mono<String> asyncWeather() {
            return Mono.just("sunny");
        }

        public Mono<String> neverCompletingWeather() {
            return Mono.never();
        }

        public String failingWeather() {
            throw new IllegalStateException("weather service unavailable");
        }
    }

    static class MethodToolProviderTools {
        @Tool(name = "weather", description = "Gets the weather")
        public String weather(@ToolParam(description = "City") String city) {
            return "sunny in " + city;
        }
    }
}
