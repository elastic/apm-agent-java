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

import co.elastic.apm.agent.impl.transaction.SpanImpl;
import co.elastic.apm.agent.impl.transaction.TransactionImpl;
import co.elastic.apm.agent.tracer.Outcome;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The mail classes are in the Lucee core up to 7.0 (the tests are skipped from 7.1, where they are in the Mail
 * extension). The real classes are driven without a configuration, so the methods fail once the advice has run.
 */
class LuceeMailInstrumentationTest extends LuceeInstrumentationTestBase {

    private static final String CLIENT = "lucee.runtime.net.smtp.SMTPClient";
    private static final String TASK = "lucee.runtime.spooler.mail.MailSpoolerTask";

    // a short exit span would be held back until its parent ends
    @org.junit.jupiter.api.BeforeEach
    void noSpanCompression() {
        disableSpanCompression();
    }

    private static void assumeCoreMail() {
        try {
            LuceeRuntime.load(CLIENT);
        } catch (Exception | LinkageError e) {
            // in the Mail extension (7.1+), or needing a mail library that this classpath does not have
            org.junit.jupiter.api.Assumptions.assumeTrue(false, "the mail classes can't be loaded: " + e);
        }
    }

    private static Object client() throws Exception {
        return LuceeRuntime.newInstance(CLIENT);
    }

    @Test
    void synchronousSendIsASpanOfTheRequest() throws Exception {
        assumeCoreMail();
        try {
            LuceeRuntime.invoke(client(), "_send", null, null);
        } catch (Exception expected) {
        }

        SpanImpl span = singleSpan();
        assertThat(span.getNameAsString()).isEqualTo("SMTP send");
        assertThat(span.getType()).isEqualTo("app");
        assertThat(span.getSubtype()).isEqualTo("mailer");
        assertThat(span.getAction()).isEqualTo("send");
    }

    @Test
    void spoolerAttemptIsATransactionThatKeepsTheFailure() throws Exception {
        assumeCoreMail();
        // the spooler thread has no transaction
        tracer.currentTransaction().deactivate().end();
        reporter.reset();

        Object task = LuceeRuntime.newInstance(TASK, client(), null, 0L);
        try {
            LuceeRuntime.invoke(task, "execute", (Object) null);
        } catch (Exception expected) {
        }

        assertThat(reporter.getTransactions()).hasSize(1);
        TransactionImpl transaction = reporter.getFirstTransaction();
        assertThat(transaction.getNameAsString()).isEqualTo("Lucee mail spooler");
        assertThat(transaction.getType()).isEqualTo("scheduled");
        assertThat(transaction.getOutcome()).isEqualTo(Outcome.FAILURE);
        assertThat(reporter.getErrors()).hasSize(1);
        // the SMTP conversation is a child
        assertThat(reporter.getSpans()).extracting(SpanImpl::getNameAsString).containsExactly("SMTP send");
    }

    @Test
    void attemptInsideARequestIsNotATransactionOfItsOwn() throws Exception {
        assumeCoreMail();
        Object task = LuceeRuntime.newInstance(TASK, client(), null, 0L);
        try {
            LuceeRuntime.invoke(task, "execute", (Object) null);
        } catch (Exception expected) {
        }
        // only the test transaction
        assertThat(tracer.currentTransaction().getNameAsString()).isEqualTo("lucee test");
        assertThat(reporter.getTransactions()).isEmpty();
    }
}
