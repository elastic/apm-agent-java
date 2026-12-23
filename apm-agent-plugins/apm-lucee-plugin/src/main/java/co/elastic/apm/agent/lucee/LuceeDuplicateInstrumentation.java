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
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.matcher.ElementMatcher;

import javax.annotation.Nullable;

import static net.bytebuddy.matcher.ElementMatchers.named;

import java.util.Collection;
import java.util.Arrays;

public class LuceeDuplicateInstrumentation extends LuceeBaseInstrumentation {
    // lucee.runtime.op.Duplicator#duplicate
    @Override
    public ElementMatcher<? super TypeDescription> getTypeMatcher() {
        return named("lucee.runtime.op.Duplicator");
    }

    @Override
    public ElementMatcher<? super MethodDescription> getMethodMatcher() {
        return named("duplicate");
    }

    @Override
    public Collection<String> getInstrumentationGroupNames() {
        return Arrays.asList("lucee", "duplicate");
    }

    @Override
    public String getAdviceClassName() {
        return "co.elastic.apm.agent.lucee.LuceeDuplicateInstrumentation$CfDuplicateAdvice";
    }
    public static class CfDuplicateAdvice {
        private static final ThreadLocal<Boolean> DUPLICATING = new ThreadLocal<>();


        @Advice.OnMethodEnter(suppress = Throwable.class, inline = false)
        public static Object onBeforeExecute() {

            if (tracer == null || tracer.getActive() == null) {
                return null;
            }
            if (DUPLICATING.get() != null) {
                // nested duplication, already covered by the outer span
                return null;
            }
            // the flag is set before anything that may fail, and cleared on any failure, as the exit advice
            // is not called when the enter advice fails: it can't be left set
            DUPLICATING.set(Boolean.TRUE);
            try {
                Span<?> span = tracer.currentContext().createSpan();
                if (span == null) {
                    DUPLICATING.remove();
                    return null;
                }
                span
                    .withName("Duplication")
                    .withType("app")
                    .withSubtype("internal")
                    .withAction("duplicate");
                ((Span<?>) span).activate();
                return span;
            } catch (Throwable t) {
                DUPLICATING.remove();
                throw t;
            }
        }

        @Advice.OnMethodExit(suppress = Throwable.class, onThrowable = Throwable.class, inline = false)
        public static void onAfterExecute(@Advice.Enter @Nullable Object span,
                                          @Advice.Thrown @Nullable Throwable t) {
            if (span != null) {
                try {
                    LuceeErrors.markFailed((Span<?>) span, t);
                } finally {
                    DUPLICATING.remove();
                    ((Span<?>)span).deactivate().end();
                }
            }
        }
    }
}
