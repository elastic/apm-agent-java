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
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.matcher.ElementMatcher;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.Collection;

import static net.bytebuddy.matcher.ElementMatchers.isDeclaredBy;
import static net.bytebuddy.matcher.ElementMatchers.named;
import static net.bytebuddy.matcher.ElementMatchers.namedOneOf;
import static net.bytebuddy.matcher.ElementMatchers.takesArgument;
import static net.bytebuddy.matcher.ElementMatchers.takesArguments;

/**
 * Reports the CFML errors that nobody caught.
 * <p>
 * Lucee never lets such an exception out of the request: it hands it to {@code ApplicationListener#onError}, which runs the
 * {@code onError} function of the {@code Application.cfc} or the error template, and the servlet container only sees a
 * response (a 500 with the default settings). So the servlet instrumentation reports nothing, and this is the only
 * place where the error is reported.
 * </p>
 * <p>
 * The listener implementations are not interchangeable: {@code MixedAppListener} calls {@code ModernAppListener#onError}
 * or {@code ClassicAppListener#_onError}, and {@code ClassicAppListener#onError} calls {@code _onError}. The methods
 * instrumented are the ones all paths end in, so an error is reported once.
 * Control flow ({@code cfabort}, {@code cflocation}) is not an error, see {@link LuceeErrors}.
 * </p>
 */
public class LuceeErrorInstrumentation extends LuceeBaseInstrumentation {

    private static final String MODERN = "lucee.runtime.listener.ModernAppListener";
    private static final String CLASSIC = "lucee.runtime.listener.ClassicAppListener";
    private static final String NONE = "lucee.runtime.listener.NoneAppListener";

    @Override
    public ElementMatcher<? super TypeDescription> getTypeMatcher() {
        return namedOneOf(MODERN, CLASSIC, NONE);
    }

    @Override
    public ElementMatcher<? super MethodDescription> getMethodMatcher() {
        return takesArguments(2)
            .and(takesArgument(1, named("lucee.runtime.exp.PageException")))
            .and(isDeclaredBy(named(CLASSIC)).and(named("_onError"))
                .or(isDeclaredBy(namedOneOf(MODERN, NONE)).and(named("onError"))));
    }

    @Override
    public Collection<String> getInstrumentationGroupNames() {
        return Arrays.asList("lucee", "error");
    }

    @Override
    public String getAdviceClassName() {
        return "co.elastic.apm.agent.lucee.LuceeErrorInstrumentation$OnErrorAdvice";
    }

    public static class OnErrorAdvice {

        @Advice.OnMethodEnter(suppress = Throwable.class, inline = false)
        public static void onError(@Advice.Argument(1) @Nullable Throwable pageException) {
            if (tracer == null || pageException == null) {
                return;
            }
            AbstractSpan<?> active = tracer.getActive();
            Throwable error = LuceeErrors.reportable(pageException);
            if (active != null && error != null) {
                active.captureException(error);
            }
        }
    }
}
