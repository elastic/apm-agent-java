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
import static net.bytebuddy.matcher.ElementMatchers.takesArguments;
import static net.bytebuddy.matcher.ElementMatchers.takesArgument;

import java.util.Collection;
import java.util.Arrays;


public class LuceeJavaObjectInstrumentation extends LuceeBaseInstrumentation {
// lucee.runtime.compiler.CFMLCompilerImpl#_compile(ConfigImpl config, PageSource ps, SourceCode sc, String className,
// TagLib[] tld, FunctionLib[] fld, Resource classRootDir, boolean returnValue, boolean ignoreScopes)

    // lucee.runtime.compiler.CFMLCompilerImpl#_compile
    @Override
    public ElementMatcher<? super TypeDescription> getTypeMatcher() {
        return named("lucee.runtime.java.JavaObject");
    }

    @Override
    public ElementMatcher<? super MethodDescription> getMethodMatcher() {
        return named("call")
            .and(takesArguments(3))
            .and(takesArgument(1, String.class));

    }

    @Override
    public Collection<String> getInstrumentationGroupNames() {
        return Arrays.asList("lucee", "java-call");
    }

    @Override
    public String getAdviceClassName() {
        return "co.elastic.apm.agent.lucee.LuceeJavaObjectInstrumentation$CfJavaObjAdvice";
    }
    public static class CfJavaObjAdvice {

        @Advice.OnMethodEnter(suppress = Throwable.class, inline = false)
        public static Object onBeforeExecute(
                @Advice.Argument(value=1) @Nullable String methodName,
                @Advice.This() @Nullable Object obj) {

            if (tracer == null || tracer.getActive() == null || methodName == null || obj == null) {
                return null;
            }

            
            Span<?> span = tracer.currentContext().createSpan();
            if (span == null) {
                return null;
            }
            span
                .withName(getJavaClassName(obj) + "." + methodName + "()")
                .withType("app")
                .withSubtype("internal")
                .withAction("javaCall");

            span.activate();
            return span;
        }

        // lucee.runtime.java.JavaObject is a core class, only reachable reflectively
        private static String getJavaClassName(Object javaObject) {
            try {
                return String.valueOf(javaObject.getClass().getMethod("getClazz").invoke(javaObject));
            } catch (Exception e) {
                return "unknown";
            }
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
