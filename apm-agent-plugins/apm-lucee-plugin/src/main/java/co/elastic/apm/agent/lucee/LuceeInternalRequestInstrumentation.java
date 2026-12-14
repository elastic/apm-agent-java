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

import co.elastic.apm.agent.tracer.AbstractSpan;
import co.elastic.apm.agent.tracer.Span;
import co.elastic.apm.agent.tracer.Transaction;
import co.elastic.apm.agent.tracer.dispatch.AbstractHeaderGetter;
import co.elastic.apm.agent.tracer.dispatch.TextHeaderGetter;
import co.elastic.apm.agent.tracer.dispatch.TextHeaderSetter;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.matcher.ElementMatcher;

import javax.annotation.Nullable;

import static net.bytebuddy.matcher.ElementMatchers.named;
import static net.bytebuddy.matcher.ElementMatchers.hasSuperType;
import static net.bytebuddy.matcher.ElementMatchers.takesArguments;
import static net.bytebuddy.matcher.ElementMatchers.takesArgument;
import static net.bytebuddy.matcher.ElementMatchers.returns;

import java.util.Collection;
import java.util.HashMap;
import java.util.Arrays;
import java.util.Map;

import lucee.runtime.type.Struct;
import lucee.runtime.PageContext;

public class LuceeInternalRequestInstrumentation extends LuceeBaseInstrumentation {

    private static final String INTERNAL_REQUEST = "internalRequest";
    private static final String GROUP = "internal-request";
    private static final String LUCEE_RUNTIME_TYPE_STRUCT = "lucee.runtime.type.Struct";

    @Override
    public ElementMatcher<? super TypeDescription> getTypeMatcher() {
        return hasSuperType(named("lucee.runtime.functions.system.InternalRequest"));
    }

    @Override
    public ElementMatcher<? super MethodDescription> getMethodMatcher() {
        // 5.3: call(pc, template, method, Struct urls, Struct forms, Struct cookies, Struct headers, Object body,
        //       String charset, boolean addToken)
        // 5.4: call(pc, template, method, Object urls, Object forms, Struct cookies, Struct headers, Object body,
        //       String charset, boolean addToken, boolean throwonerror)
        return named("call")
            .and(takesArguments(10).or(takesArguments(11)))
            .and(takesArgument(0, named("lucee.runtime.PageContext")))
            .and(takesArgument(1, String.class))
            .and(takesArgument(2, String.class))
            .and(takesArgument(7, Object.class))
            .and(takesArgument(8, String.class))
            .and(takesArgument(9, boolean.class))
            .and(returns(named(LUCEE_RUNTIME_TYPE_STRUCT)));
    }

    @Override
    public Collection<String> getInstrumentationGroupNames() {
        return Arrays.asList("lucee", GROUP);
    }

    @Override
    public String getAdviceClassName() {
        return CfInternalRequestAdvice.class.getName();
    }

    public static class CfInternalRequestAdvice {

        @Advice.OnMethodEnter(suppress = Throwable.class, inline = false)
        public static Object onBeforeExecute(
            @Advice.Origin Class<?> clazz,
            @Advice.Argument(value=0) @Nullable PageContext pc,
            @Advice.Argument(value=1) @Nullable String template,
            @Advice.Argument(value=2) @Nullable String method
            ) {

            if (tracer == null || tracer.getActive() == null || tracer.currentTransaction() == null
                || pc == null || template == null || method == null) {
                return null;
            }

            
            final AbstractSpan<?> currentTransaction = tracer.currentTransaction();
            Span<?> span = tracer.currentContext().createSpan();
            if (span == null) {
                return null;
            }
            span
                .withName("internalRequest " + method + " " +template)
                .withType("app")
                .withSubtype("internal")
                .withAction(INTERNAL_REQUEST);
            span.activate();

            Map<String, String> headersMap = new HashMap<>();
            tracer.currentContext().propagateContext(headersMap, new LuceeIRHeaderSetter(), null);

            ((Span<?>)span).deactivate();
            ((Transaction<?>)currentTransaction).deactivate();

            final Transaction<?> childTransaction = tracer.startChildTransaction(
                headersMap, new LuceeIRHeaderGetter(), clazz.getClassLoader());

            if (childTransaction != null) {
                childTransaction.withName(method + " " + template);
                childTransaction.setFrameworkName("Lucee");
                childTransaction.withType(INTERNAL_REQUEST);
                childTransaction.activate();
            } else {
                ((Transaction<?>)currentTransaction).activate();
                ((Span<?>)span).activate();
            }
            AbstractSpan<?>[] retval = new AbstractSpan[3];
            retval[0] = childTransaction;
            retval[1] = span;
            retval[2] = currentTransaction;
            return retval;
        }

        @Advice.OnMethodExit(suppress = Throwable.class, onThrowable = Throwable.class, inline = false)
        public static void onAfterExecute(@Advice.Enter @Nullable Object enter,
                                          @Advice.Thrown @Nullable Throwable t) {
            if (enter == null) {
                return;
            }
            AbstractSpan<?>[] spans = (AbstractSpan<?>[]) enter;
            // null when no child transaction could be started, then the parent transaction and the span are still active
            Transaction<?> child = (Transaction<?>) spans[0];
            Span<?> span = (Span<?>) spans[1];
            Transaction<?> parent = (Transaction<?>) spans[2];
            try {
                if (child != null) {
                    LuceeErrors.markFailed(child, t);
                }
                LuceeErrors.markFailed(span, t);
            } finally {
                if (child != null) {
                    child.deactivate().end();
                    parent.activate();
                    span.activate(); // To make sure we end with the span active
                }
                span.deactivate().end();
            }
        }

        private static class LuceeIRHeaderSetter implements TextHeaderSetter<Map<String, String>> {

            @Override
            public void setHeader(String headerName, String headerValue, Map<String, String> headersMap) {
                headersMap.put(headerName, headerValue);
            }
        }

        private static class LuceeIRHeaderGetter extends AbstractHeaderGetter<String, Map<String, String>>
            implements TextHeaderGetter<Map<String, String>> {

            @Nullable
            @Override
            public String getFirstHeader(String headerName, Map<String, String> headersMap) {
                return headersMap.get(headerName);
            }

        }

    }
}
