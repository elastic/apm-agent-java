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

import co.elastic.apm.agent.sdk.internal.util.PrivilegedActionUtils;
import io.modelcontextprotocol.spec.McpSchema;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.NamedElement;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.matcher.ElementMatcher;
import reactor.core.publisher.Mono;

import javax.annotation.Nullable;

import static net.bytebuddy.matcher.ElementMatchers.nameEndsWith;
import static net.bytebuddy.matcher.ElementMatchers.named;
import static net.bytebuddy.matcher.ElementMatchers.namedOneOf;
import static net.bytebuddy.matcher.ElementMatchers.returns;
import static net.bytebuddy.matcher.ElementMatchers.takesArgument;
import static net.bytebuddy.matcher.ElementMatchers.takesArguments;

public class McpAsyncToolCallbackInstrumentation extends AbstractSpringAiInstrumentation {

    private static final String CALL_TOOL_REQUEST =
        "io.modelcontextprotocol.spec.McpSchema$CallToolRequest";

    @Override
    public ElementMatcher<? super NamedElement> getTypeMatcherPreFilter() {
        return nameEndsWith("McpToolMethodCallback");
    }

    @Override
    public ElementMatcher<? super TypeDescription> getTypeMatcher() {
        return namedOneOf(
            "org.springframework.ai.mcp.annotation.method.tool.AsyncMcpToolMethodCallback",
            "org.springframework.ai.mcp.annotation.method.tool.AsyncStatelessMcpToolMethodCallback");
    }

    @Override
    public ElementMatcher<? super MethodDescription> getMethodMatcher() {
        return named("apply")
            .and(takesArguments(2))
            .and(takesArgument(1, named(CALL_TOOL_REQUEST)))
            .and(returns(named("reactor.core.publisher.Mono")));
    }

    @Override
    public String getAdviceClassName() {
        return getClass().getName() + "$McpAsyncToolCallbackAdvice";
    }

    public static class McpAsyncToolCallbackAdvice {

        @Nullable
        @Advice.AssignReturned.ToReturned
        @Advice.OnMethodExit(suppress = Throwable.class, onThrowable = Throwable.class, inline = false)
        public static Mono<?> onExit(@Advice.Argument(1) McpSchema.CallToolRequest request,
                                     @Advice.Origin Class<?> callbackClass,
                                     @Advice.Return @Nullable Mono<?> result,
                                     @Advice.Thrown @Nullable Throwable thrown) {
            if (thrown != null || result == null) {
                return result;
            }
            return SpringAiMcpServerHelper.wrapAsyncResult(
                request, result, PrivilegedActionUtils.getClassLoader(callbackClass));
        }
    }
}
