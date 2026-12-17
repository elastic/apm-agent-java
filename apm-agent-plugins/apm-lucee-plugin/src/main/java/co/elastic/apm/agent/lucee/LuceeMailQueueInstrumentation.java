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

import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.matcher.ElementMatcher;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

import static net.bytebuddy.matcher.ElementMatchers.named;
import static net.bytebuddy.matcher.ElementMatchers.namedOneOf;
import static net.bytebuddy.matcher.ElementMatchers.takesArguments;

/**
 * Where a mail is queued: the spooler gives the task its id ({@code SpoolerTaskSupport#setId}) when {@code <cfmail>} adds it,
 * in the request, and starts the thread that delivers it right after. The id is what the delivery (a transaction of its
 * own, on the spooler thread) uses to continue the trace of the {@code cfmail} span that is active here, see
 * {@link LuceeMailContext}. It has to be recorded here, before the spooler thread starts, and not once the task has been
 * added: the delivery can already be running by then.
 * <p>
 * {@code SpoolerTaskSupport} is in the core up to Lucee 7.0, and a copy is in the Mail extension from 7.1.
 * </p>
 */
public class LuceeMailQueueInstrumentation extends LuceeBaseInstrumentation {

    @Override
    public ElementMatcher<? super TypeDescription> getTypeMatcher() {
        return namedOneOf("lucee.runtime.spooler.SpoolerTaskSupport", "org.lucee.extension.mail.spooler.SpoolerTaskSupport");
    }

    @Override
    public ElementMatcher<? super MethodDescription> getMethodMatcher() {
        return named("setId").and(takesArguments(1));
    }

    @Override
    public Collection<String> getInstrumentationGroupNames() {
        return Arrays.asList("lucee", "mail");
    }

    @Override
    public String getAdviceClassName() {
        return "co.elastic.apm.agent.lucee.LuceeMailQueueInstrumentation$MailQueueAdvice";
    }

    public static class MailQueueAdvice {

        @Advice.OnMethodExit(suppress = Throwable.class, inline = false)
        public static void onAfterSetId(@Advice.This Object task, @Advice.Argument(0) @Nullable String id) {
            if (tracer == null || tracer.getActive() == null || id == null || !LuceeMailContext.isMailTask(task)) {
                return;
            }
            Map<String, String> headers = new HashMap<>();
            tracer.currentContext().propagateContext(headers, LuceeMailContext.SETTER, null);
            LuceeMailContext.SUBMISSIONS.put(id, headers);
        }
    }
}
