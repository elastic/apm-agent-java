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

import co.elastic.apm.agent.tracer.GlobalTracer;
import co.elastic.apm.agent.tracer.TraceState;
import co.elastic.apm.agent.tracer.Tracer;
import io.modelcontextprotocol.spec.McpSchema;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.NamedElement;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.matcher.ElementMatcher;

import java.util.HashMap;
import java.util.Map;

import static net.bytebuddy.asm.Advice.AssignReturned.ToArguments.ToArgument;
import static net.bytebuddy.matcher.ElementMatchers.named;
import static net.bytebuddy.matcher.ElementMatchers.takesArgument;
import static net.bytebuddy.matcher.ElementMatchers.takesArguments;

public class McpClientTraceContextInstrumentation extends AbstractSpringAiInstrumentation {

    private static final String MCP_ASYNC_CLIENT = "io.modelcontextprotocol.client.McpAsyncClient";
    private static final String CALL_TOOL_REQUEST =
        "io.modelcontextprotocol.spec.McpSchema$CallToolRequest";
    private static final Tracer tracer = GlobalTracer.get();

    @Override
    public ElementMatcher<? super NamedElement> getTypeMatcherPreFilter() {
        return named(MCP_ASYNC_CLIENT);
    }

    @Override
    public ElementMatcher<? super TypeDescription> getTypeMatcher() {
        return named(MCP_ASYNC_CLIENT);
    }

    @Override
    public ElementMatcher<? super MethodDescription> getMethodMatcher() {
        return named("callTool")
            .and(takesArguments(1))
            .and(takesArgument(0, named(CALL_TOOL_REQUEST)));
    }

    @Override
    public String getAdviceClassName() {
        return getClass().getName() + "$McpClientTraceContextAdvice";
    }

    static McpSchema.CallToolRequest withTraceContext(McpSchema.CallToolRequest request) {
        TraceState<?> context = tracer.currentContext();
        Map<String, Object> metadata = request.meta();
        if (context.isEmpty()
            || metadata != null && !context.isPropagationRequired(metadata, McpMetaHeaderAccessor.INSTANCE)) {
            return request;
        }

        Map<String, Object> metadataWithContext = metadata == null
            ? new HashMap<>()
            : new HashMap<>(metadata);
        context.propagateContext(
            metadataWithContext, McpMetaHeaderAccessor.INSTANCE, McpMetaHeaderAccessor.INSTANCE);
        return new McpSchema.CallToolRequest(request.name(), request.arguments(), metadataWithContext);
    }

    public static class McpClientTraceContextAdvice {

        @Advice.AssignReturned.ToArguments(@ToArgument(0))
        @Advice.OnMethodEnter(suppress = Throwable.class, inline = false)
        public static McpSchema.CallToolRequest onEnter(
            @Advice.Argument(0) McpSchema.CallToolRequest request) {
            return request == null ? null : withTraceContext(request);
        }
    }
}
