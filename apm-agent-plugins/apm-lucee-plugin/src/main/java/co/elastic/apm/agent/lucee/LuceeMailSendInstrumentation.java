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
 * The SMTP conversation of a mail: the span of {@code SMTPClient#_send}, which connects to the server and delivers the
 * message. It is a child of the request when the mail is sent synchronously ({@code spoolenable="false"}), and of the
 * spooler transaction otherwise, see {@link LuceeMailSpoolerInstrumentation}.
 * <p>
 * The class is {@code lucee.runtime.net.smtp.SMTPClient} up to Lucee 7.0 and
 * {@code org.lucee.extension.mail.smtp.SMTPClient} (Mail extension) from 7.1.
 * </p>
 */
public class LuceeMailSendInstrumentation extends LuceeBaseInstrumentation {

    static final String CORE_SPOOLER_TASK = "lucee.runtime.spooler.mail.MailSpoolerTask";
    static final String EXTENSION_SPOOLER_TASK = "org.lucee.extension.mail.spooler.MailSpoolerTask";

    @Override
    public ElementMatcher<? super TypeDescription> getTypeMatcher() {
        return namedOneOf("lucee.runtime.net.smtp.SMTPClient", "org.lucee.extension.mail.smtp.SMTPClient");
    }

    @Override
    public ElementMatcher<? super MethodDescription> getMethodMatcher() {
        // _send(ConfigWeb, Server[])
        return named("_send").and(takesArguments(2));
    }

    @Override
    public Collection<String> getInstrumentationGroupNames() {
        return Arrays.asList("lucee", "mail");
    }

    @Override
    public String getAdviceClassName() {
        return "co.elastic.apm.agent.lucee.LuceeMailSendInstrumentation$MailSendAdvice";
    }

    public static class MailSendAdvice {

        @Advice.OnMethodEnter(suppress = Throwable.class, inline = false)
        public static Object onBeforeSend(@Advice.This Object client,
                                          @Advice.Argument(1) @Nullable Object servers) {
            if (tracer == null || tracer.getActive() == null) {
                return null;
            }
            Object[] server = LuceeMailContext.destination(client, servers);
            // an exit span needs its destination: without the server it is a plain span
            Span<?> span = server != null ? tracer.currentContext().createExitSpan() : tracer.currentContext().createSpan();
            if (span == null) {
                return null;
            }
            span.withName("SMTP send")
                .withType("app")
                .withSubtype("mailer")
                .withAction("send");
            if (server != null) {
                String host = (String) server[0];
                int port = (Integer) server[1];
                span.getContext().getDestination().withAddress(host).withPort(port);
                span.getContext().getServiceTarget().withType("smtp").withHostPortName(host, port).withNameOnlyDestinationResource();
            }
            span.activate();
            return span;
        }

        @Advice.OnMethodExit(suppress = Throwable.class, onThrowable = Throwable.class, inline = false)
        public static void onAfterSend(@Advice.Enter @Nullable Object span,
                                       @Advice.Thrown @Nullable Throwable t) {
            if (span != null) {
                // a failure here reaches the request (synchronous mail) or the spooler transaction, which report it
                LuceeErrors.end((Span<?>) span, t);
            }
        }
    }
}
