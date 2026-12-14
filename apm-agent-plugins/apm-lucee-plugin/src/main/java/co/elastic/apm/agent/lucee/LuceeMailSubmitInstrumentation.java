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
import static net.bytebuddy.matcher.ElementMatchers.namedOneOf;
import static net.bytebuddy.matcher.ElementMatchers.takesArguments;

/**
 * The submission of a mail: {@code <cfmail>} ({@code Mail#doEndTag}), the part of the work that is done in the request.
 * With the spooler enabled (the default) it only queues the mail, and the delivery is traced separately, as a
 * transaction linked to this span, see {@link LuceeMailQueueInstrumentation}, {@link LuceeMailSpoolerInstrumentation}
 * and {@link LuceeMailSendInstrumentation}.
 * <p>
 * The tag is {@code lucee.runtime.tag.Mail} up to Lucee 7.0 and {@code org.lucee.extension.mail.tag.Mail}
 * (Mail extension) from 7.1. Nothing about the mail itself is reported.
 * </p>
 */
public class LuceeMailSubmitInstrumentation extends LuceeBaseInstrumentation {

    @Override
    public ElementMatcher<? super TypeDescription> getTypeMatcher() {
        return namedOneOf("lucee.runtime.tag.Mail", "org.lucee.extension.mail.tag.Mail");
    }

    @Override
    public ElementMatcher<? super MethodDescription> getMethodMatcher() {
        return named("doEndTag").and(takesArguments(0));
    }

    @Override
    public Collection<String> getInstrumentationGroupNames() {
        return Arrays.asList("lucee", "mail");
    }

    @Override
    public String getAdviceClassName() {
        return "co.elastic.apm.agent.lucee.LuceeMailSubmitInstrumentation$MailSubmitAdvice";
    }

    public static class MailSubmitAdvice {

        @Advice.OnMethodEnter(suppress = Throwable.class, inline = false)
        public static Object onBeforeSubmit() {
            if (tracer == null || tracer.getActive() == null) {
                return null;
            }
            Span<?> span = tracer.currentContext().createSpan();
            if (span == null) {
                return null;
            }
            span.withName("cfmail")
                .withType("app")
                .withSubtype("mailer")
                .withAction("submit")
                .activate();
            return span;
        }

        @Advice.OnMethodExit(suppress = Throwable.class, onThrowable = Throwable.class, inline = false)
        public static void onAfterSubmit(@Advice.Enter @Nullable Object span,
                                         @Advice.Thrown @Nullable Throwable t) {
            if (span != null) {
                LuceeErrors.end((Span<?>) span, t);
            }
        }
    }
}
