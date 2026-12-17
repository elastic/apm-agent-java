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

import co.elastic.apm.agent.tracer.Span;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.matcher.ElementMatcher;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.Collection;

import static net.bytebuddy.matcher.ElementMatchers.named;
import static net.bytebuddy.matcher.ElementMatchers.takesArguments;

/**
 * Instruments {@code <cfexecute>} ({@code lucee.runtime.tag.Execute#doEndTag}), which starts an external process and waits
 * for it (up to the {@code timeout} attribute), so the span is the time the request spent waiting for that process.
 * <p>
 * Only the name of the program is reported, never its arguments, as they often carry credentials or user data.
 * The program is the {@code name} attribute, or, when there is none, the first word of the tag body.
 * </p>
 */
public class LuceeExecuteInstrumentation extends LuceeBaseInstrumentation {

    // lucee.runtime.tag.Execute#doEndTag
    @Override
    public ElementMatcher<? super TypeDescription> getTypeMatcher() {
        return named("lucee.runtime.tag.Execute");
    }

    @Override
    public ElementMatcher<? super MethodDescription> getMethodMatcher() {
        return named("doEndTag").and(takesArguments(0));
    }

    @Override
    public Collection<String> getInstrumentationGroupNames() {
        return Arrays.asList("lucee", "execute");
    }

    @Override
    public String getAdviceClassName() {
        return "co.elastic.apm.agent.lucee.LuceeExecuteInstrumentation$ExecuteAdvice";
    }

    /**
     * {@code /usr/bin/ffmpeg -i in.mp4 out.mp3} gives {@code ffmpeg}.
     */
    static String programName(@Nullable String command) {
        if (command == null) {
            return "unknown";
        }
        String program = command.trim();
        int end = -1;
        if (program.startsWith("\"")) {
            // a quoted path may contain spaces: it ends at the closing quote, whatever follows are arguments
            end = program.indexOf('"', 1);
            program = end > 0 ? program.substring(1, end) : program.substring(1);
        }
        int space = program.indexOf(' ');
        if (space > 0 && end <= 0) {
            program = program.substring(0, space);
        }
        int slash = Math.max(program.lastIndexOf('/'), program.lastIndexOf('\\'));
        program = program.substring(slash + 1);
        return program.isEmpty() ? "unknown" : program;
    }

    public static class ExecuteAdvice {

        @Advice.OnMethodEnter(suppress = Throwable.class, inline = false)
        public static Object onBeforeExecute(@Advice.FieldValue("name") @Nullable String name,
                                             @Advice.FieldValue("body") @Nullable String body) {
            if (tracer == null || tracer.getActive() == null) {
                return null;
            }
            Span<?> span = tracer.currentContext().createSpan();
            if (span == null) {
                return null;
            }
            span.withName("Execute " + programName(name != null ? name : body))
                .withType("process")
                .withAction("execute")
                .activate();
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
