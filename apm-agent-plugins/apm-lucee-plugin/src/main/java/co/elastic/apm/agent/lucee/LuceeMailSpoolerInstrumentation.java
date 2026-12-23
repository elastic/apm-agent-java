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

import co.elastic.apm.agent.sdk.internal.util.PrivilegedActionUtils;
import co.elastic.apm.agent.tracer.Transaction;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.matcher.ElementMatcher;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.Collection;
import java.util.Map;

import static net.bytebuddy.matcher.ElementMatchers.named;
import static net.bytebuddy.matcher.ElementMatchers.namedOneOf;
import static net.bytebuddy.matcher.ElementMatchers.takesArguments;

/**
 * Traces the sending of a {@code <cfmail>} by the mail spooler, where its failures are.
 * <p>
 * By default Lucee does not send the mail in the request: it queues it, and a spooler thread sends it later, and
 * retries it when it fails. A failed delivery is therefore not an error of the request, nobody sees it but the mail log.
 * Each attempt made by the spooler ({@code MailSpoolerTask#execute} or {@code #doExecute}) is reported as a transaction of its own, of type
 * {@code scheduled}, with the failure as the error of that transaction. It continues the trace of the {@code <cfmail>}
 * that queued the mail ({@link LuceeMailSubmitInstrumentation}), so that both halves are in the same trace.
 * </p>
 * <p>
 * The classes are in the core up to Lucee 7.0 and in the Mail extension from 7.1.
 * Nothing about the mail (recipients, subject, body, server credentials) is reported.
 * </p>
 */
public class LuceeMailSpoolerInstrumentation extends LuceeBaseInstrumentation {

    @Override
    public ElementMatcher<? super TypeDescription> getTypeMatcher() {
        return namedOneOf(LuceeMailSendInstrumentation.CORE_SPOOLER_TASK, LuceeMailSendInstrumentation.EXTENSION_SPOOLER_TASK);
    }

    @Override
    public ElementMatcher<? super MethodDescription> getMethodMatcher() {
        // execute(Config) up to the mail extension 1.1.0.17. Later versions of the extension (Lucee 8) leave it to the
        // final execute(Config) of SpoolerTaskSupport and implement doExecute(Config) instead. When both are declared
        // the attempt is only reported once, the second one is nested in the first one
        return namedOneOf("execute", "doExecute").and(takesArguments(1));
    }

    @Override
    public Collection<String> getInstrumentationGroupNames() {
        return Arrays.asList("lucee", "mail");
    }

    @Override
    public String getAdviceClassName() {
        return "co.elastic.apm.agent.lucee.LuceeMailSpoolerInstrumentation$MailSpoolerAdvice";
    }

    public static class MailSpoolerAdvice {

        @Advice.OnMethodEnter(suppress = Throwable.class, inline = false)
        public static Object onBeforeExecute(@Advice.Origin Class<?> clazz,
                                             @Advice.This Object task) {
            if (tracer == null) {
                return null;
            }
            if (tracer.getActive() != null) {
                // already in a request: the send itself is a span, see LuceeMailSendInstrumentation
                return null;
            }
            ClassLoader classLoader = PrivilegedActionUtils.getClassLoader(clazz);
            // continues the trace of the cfmail that queued the mail, when it is known
            String id = LuceeMailContext.taskId(task);
            Map<String, String> submission = id != null ? LuceeMailContext.SUBMISSIONS.get(id) : null;
            Transaction<?> transaction = submission != null
                ? tracer.startChildTransaction(submission, LuceeMailContext.GETTER, classLoader)
                : tracer.startRootTransaction(classLoader);
            if (transaction == null) {
                return null;
            }
            transaction.withName("Lucee mail spooler")
                .withType("scheduled")
                .activate();
            transaction.setFrameworkName("Lucee");
            return transaction;
        }

        @Advice.OnMethodExit(suppress = Throwable.class, onThrowable = Throwable.class, inline = false)
        public static void onAfterExecute(@Advice.Enter @Nullable Object transaction,
                                          @Advice.Thrown @Nullable Throwable t) {
            if (transaction instanceof Transaction<?>) {
                Transaction<?> tx = (Transaction<?>) transaction;
                try {
                    tx.captureException(LuceeErrors.reportable(t));
                    LuceeErrors.markFailed(tx, t);
                } finally {
                    tx.deactivate().end();
                }
            }
        }
    }
}
