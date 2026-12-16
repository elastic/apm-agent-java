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
import io.modelcontextprotocol.server.McpStatelessServerFeatures;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.NamedElement;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.matcher.ElementMatcher;

import javax.annotation.Nullable;

import static net.bytebuddy.matcher.ElementMatchers.isStatic;
import static net.bytebuddy.matcher.ElementMatchers.nameContains;
import static net.bytebuddy.matcher.ElementMatchers.named;
import static net.bytebuddy.matcher.ElementMatchers.returns;
import static net.bytebuddy.matcher.ElementMatchers.takesArgument;
import static net.bytebuddy.matcher.ElementMatchers.takesArguments;

public class McpStatelessSyncToolSpecificationInstrumentation extends AbstractSpringAiInstrumentation {

    @Override
    public ElementMatcher<? super NamedElement> getTypeMatcherPreFilter() {
        return nameContains("McpToolUtils");
    }

    @Override
    public ElementMatcher<? super TypeDescription> getTypeMatcher() {
        return named("org.springframework.ai.mcp.McpToolUtils");
    }

    @Override
    public ElementMatcher<? super MethodDescription> getMethodMatcher() {
        return named("toStatelessSyncToolSpecification")
            .and(isStatic())
            .and(takesArguments(2))
            .and(takesArgument(0, named("org.springframework.ai.tool.ToolCallback")))
            .and(returns(named("io.modelcontextprotocol.server.McpStatelessServerFeatures$SyncToolSpecification")));
    }

    @Override
    public String getAdviceClassName() {
        return getClass().getName() + "$McpStatelessSyncToolSpecificationAdvice";
    }

    public static class McpStatelessSyncToolSpecificationAdvice {

        @Nullable
        @Advice.AssignReturned.ToReturned
        @Advice.OnMethodExit(suppress = Throwable.class, onThrowable = Throwable.class, inline = false)
        public static McpStatelessServerFeatures.SyncToolSpecification onExit(
            @Advice.Origin Class<?> utilityClass,
            @Advice.Return @Nullable McpStatelessServerFeatures.SyncToolSpecification specification,
            @Advice.Thrown @Nullable Throwable thrown) {
            if (thrown != null || specification == null) {
                return specification;
            }
            return SpringAiMcpServerHelper.wrapStatelessSyncToolSpecification(
                specification, PrivilegedActionUtils.getClassLoader(utilityClass));
        }
    }
}
