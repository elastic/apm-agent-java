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
import static net.bytebuddy.matcher.ElementMatchers.hasSuperType;
import static net.bytebuddy.matcher.ElementMatchers.isPublic;
import static net.bytebuddy.matcher.ElementMatchers.namedOneOf;

import java.util.Collection;
import java.util.Arrays;
import lucee.commons.io.res.Resource;

public class LuceeResourceInstrumentation extends LuceeBaseInstrumentation {
    // lucee.commons.io.res.Resource#*
    @Override
    public ElementMatcher<? super TypeDescription> getTypeMatcher() {
        return hasSuperType(named("lucee.commons.io.res.Resource"));
    }

    @Override
    public ElementMatcher<? super MethodDescription> getMethodMatcher() {
        // only the operations that may do I/O, not the accessors (getName, getPath, toString, hashCode...)
        return isPublic().and(namedOneOf(
            "exists", "isFile", "isDirectory", "length", "lastModified",
            "list", "listResources",
            "getInputStream", "getOutputStream", "copyTo", "copyFrom", "moveTo", "renameTo",
            "createFile", "createNewFile", "createDirectory", "mkdir", "mkdirs", "remove", "delete"));
    }

    @Override
    public Collection<String> getInstrumentationGroupNames() {
        return Arrays.asList("lucee", "resource");
    }

    @Override
    public String getAdviceClassName() {
        return "co.elastic.apm.agent.lucee.LuceeResourceInstrumentation$CfResourceAdvice";
    }
    public static class CfResourceAdvice {

        @Advice.OnMethodEnter(suppress = Throwable.class, inline = false)
        public static Object onBeforeExecute(
                @Advice.Origin("#t") String className,
                @Advice.Origin("#m") String methodName,
                @Advice.This(optional = true) Resource res
            ) {

            if (tracer == null || tracer.getActive() == null) {
                return null;
            }

            if (res != null) {
                try {
                    if (LuceeErrors.isInternalPath(res.getAbsolutePath())) {
                        return null;
                    }
                } catch (Throwable e) {}
            }

            int lastDot = className.lastIndexOf('.');
            String baseClass = lastDot >= 0 ? className.substring(lastDot + 1) : className;
            String fileName = "Unknown";
            if (res != null) {
                try {
                    fileName = res.getName();
                } catch (Throwable e) {}
            }

            
            Span<?> span = tracer.currentContext().createSpan();
            if (span == null) {
                return null;
            }
            span
                .withName(fileName)
                .withType("app")
                .withSubtype("resource")
                .withAction(baseClass + ":" + methodName);
            span.activate();
            return new Object[]{span, System.nanoTime()};
        }

        @Advice.OnMethodExit(suppress = Throwable.class, onThrowable = Throwable.class, inline = false)
        public static void onAfterExecute(@Advice.Enter @Nullable Object enter,
                                          @Advice.Thrown @Nullable Throwable t) {
            if (enter != null) {
                final Span<?> span = (Span<?>) ((Object[]) enter)[0];
                final long startNanos = (Long) ((Object[]) enter)[1];
                try {
                    if (t != null && !LuceeErrors.isNotFound(t)) {
                        span.captureException(t);
                    }
                    // very short file accesses are noise, let the agent discard them
                    if ((System.nanoTime() - startNanos) / 1000 < 500) {
                        span.requestDiscarding();
                    }
                } finally {
                    span.deactivate().end();
                }
            }
        }
    }
}
