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
import io.modelcontextprotocol.client.McpAsyncClient;
import io.modelcontextprotocol.spec.McpSchema;
import net.bytebuddy.ByteBuddy;
import net.bytebuddy.asm.Advice;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static co.elastic.apm.agent.testutils.assertions.Assertions.assertThat;
import static net.bytebuddy.matcher.ElementMatchers.named;

class McpClientTraceContextInstrumentationTest extends AbstractInstrumentationTest {

    @Test
    void adviceCanTransformMcpAsyncClient() {
        assertThat(new ByteBuddy()
            .redefine(McpAsyncClient.class)
            .visit(Advice.to(McpClientTraceContextInstrumentation.McpClientTraceContextAdvice.class)
                .on(named("callTool")))
            .make()
            .getBytes()).isNotEmpty();
    }

    @Test
    void propagatesActiveClientSpanToMcpServerTransaction() {
        TransactionImpl clientTransaction = startTestRootTransaction();
        SpanImpl clientToolSpan = clientTransaction.createSpan().activate();
        TransactionImpl serverTransaction = null;
        try {
            Map<String, Object> metadata = Collections.singletonMap("custom", "value");
            McpSchema.CallToolRequest request = new McpSchema.CallToolRequest(
                "weather", Collections.singletonMap("city", "Berlin"), metadata);

            McpSchema.CallToolRequest propagated =
                McpClientTraceContextInstrumentation.withTraceContext(request);

            assertThat(propagated).isNotSameAs(request);
            assertThat(propagated.meta())
                .containsEntry("custom", "value")
                .containsKey("traceparent");
            assertThat(request.meta()).doesNotContainKey("traceparent");

            String traceparent = (String) propagated.meta().get("traceparent");
            assertThat(traceparent).startsWith(
                "00-" + clientToolSpan.getTraceContext().getTraceId() + "-"
                    + clientToolSpan.getTraceContext().getId() + "-");

            serverTransaction = (TransactionImpl) SpringAiMcpServerHelper.startTransaction(
                propagated, getClass().getClassLoader());
            assertThat(serverTransaction).isNotNull();
            assertThat(serverTransaction.getTraceContext().getTraceId())
                .isEqualTo(clientToolSpan.getTraceContext().getTraceId());
            assertThat(serverTransaction.getTraceContext().getParentId())
                .isEqualTo(clientToolSpan.getTraceContext().getId());
        } finally {
            if (serverTransaction != null) {
                serverTransaction.end();
            }
            clientToolSpan.deactivate().end();
            clientTransaction.deactivate().end();
        }
    }

    @Test
    void preservesExistingMcpTraceContext() {
        TransactionImpl transaction = startTestRootTransaction();
        try {
            Map<String, Object> metadata = new HashMap<>();
            metadata.put("traceparent", "00-0af7651916cd43dd8448eb211c80319c-b9c7c989f97918e1-01");
            McpSchema.CallToolRequest request = new McpSchema.CallToolRequest(
                "weather", Collections.emptyMap(), metadata);

            assertThat(McpClientTraceContextInstrumentation.withTraceContext(request)).isSameAs(request);
            assertThat(request.meta()).containsEntry(
                "traceparent", "00-0af7651916cd43dd8448eb211c80319c-b9c7c989f97918e1-01");
        } finally {
            transaction.deactivate().end();
        }
    }
}
