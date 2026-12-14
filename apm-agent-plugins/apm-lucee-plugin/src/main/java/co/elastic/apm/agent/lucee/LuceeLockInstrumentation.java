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

/**
 * Instruments {@code <cflock>} ({@code lucee.runtime.tag.Lock#doStartTag}), which is where a thread may wait for the lock,
 * so the span duration is the time spent waiting plus the time spent holding it.
 * <p>
 * The tag attributes are only available as private fields, they are read by the advice before the method runs
 * ({@code scope} and {@code type} are {@code short}s, declaring them as {@code int} makes the advice not apply).
 * {@code scope} is 0 (none), 1 (server), 2 (application), 3 (session) or 4 (request), and a lock without scope is
 * identified by its {@code name} or, for an anonymous one, by the {@code id} Lucee generates for the tag.
 * {@code type} is 0 for a read only (shared) and 1 for an exclusive lock.
 * </p>
 */
public class LuceeLockInstrumentation extends LuceeBaseInstrumentation {
    // lucee.runtime.tag.Lock#doStartTag
    @Override
    public ElementMatcher<? super TypeDescription> getTypeMatcher() {
        return named("lucee.runtime.tag.Lock");
    }

    @Override
    public ElementMatcher<? super MethodDescription> getMethodMatcher() {
        return named("doStartTag");
    }

    @Override
    public Collection<String> getInstrumentationGroupNames() {
        return Arrays.asList("lucee", "lock");
    }

    @Override
    public String getAdviceClassName() {
        return "co.elastic.apm.agent.lucee.LuceeLockInstrumentation$CfLockAdvice";
    }
    public static class CfLockAdvice {

        @Advice.OnMethodEnter(suppress = Throwable.class, inline = false)
        public static Object onBeforeExecute(
                @Advice.FieldValue(value="scope") short scope,
                @Advice.FieldValue(value="name") @Nullable String name,
                @Advice.FieldValue(value="type") short type,
                @Advice.FieldValue(value="id") @Nullable String id) {

            if (tracer == null || tracer.getActive() == null) {
                return null;
            }
            String lockName = "unknown";
            switch(scope) {
                case 1: // SCOPE_SERVER
                    lockName = "scoped:server";
                    break;
                case 2: // SCOPE_APPLICATION
                    lockName = "scoped:application";
                    break;
                case 3: // SCOPE_SESSION
                    lockName = "scoped:session";
                    break;
                case 4: // SCOPE_REQUEST
                    lockName = "scoped:request";
                    break;
                default:
                    if (name != null) {
                        lockName = "named:"+name;
                    } else {
                        lockName = "anonymous:id-"+id;
                    }
            }
            
            Span<?> span = tracer.currentContext().createSpan();
            if (span == null) {
                return null;
            }
            span
                .withName("CFLock " + lockName)
                .withType("app")
                .withSubtype("internal")
                .withAction((type==0)?"lock-shared":"lock-exclusive");
            span.activate();
            return span;
        }

        @Advice.OnMethodExit(suppress = Throwable.class, onThrowable = Throwable.class, inline = false)
        public static void onAfterExecute(@Advice.Enter @Nullable Object span,
                                          @Advice.Thrown @Nullable Throwable t) {
            if (span != null) {
                LuceeErrors.end((Span<?>) span, t);
            }
        }
    }
}
