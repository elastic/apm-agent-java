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

import co.elastic.apm.agent.impl.error.ErrorCaptureImpl;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What ends up reported when Lucee gives up on a request ({@code ApplicationListener#onError}), with the real
 * Lucee classes: the page context is missing, so the listeners fail once the advice has run.
 */
class LuceeErrorInstrumentationTest extends LuceeInstrumentationTestBase {

    private static Object pageException(String message) throws Exception {
        return LuceeRuntime.newInstance("lucee.runtime.exp.ApplicationException", message);
    }

    private static void onError(String listener, boolean staticMethod, Object pageException) throws Exception {
        try {
            if (staticMethod) {
                LuceeRuntime.invokeStatic(listener, "_onError", null, pageException);
            } else {
                LuceeRuntime.invoke(LuceeRuntime.newInstance(listener), "onError", null, pageException);
            }
        } catch (Exception expectedWithoutPageContext) {
        }
    }

    @Test
    void uncaughtErrorIsReportedOnceWithTheCfmlException() throws Exception {
        Object pe = pageException("boom");
        onError("lucee.runtime.listener.ClassicAppListener", true, pe);

        assertThat(reporter.getErrors()).hasSize(1);
        ErrorCaptureImpl error = reporter.getFirstError();
        assertThat(error.getException()).isSameAs(pe);
    }

    @Test
    void everyListenerReportsItsErrors() throws Exception {
        onError("lucee.runtime.listener.ModernAppListener", false, pageException("modern"));
        onError("lucee.runtime.listener.NoneAppListener", false, pageException("none"));
        // MixedAppListener is not exercised: it reads the type of the page context first, and ends in the Modern
        // or Classic one above, which is why it is not instrumented itself (one error, not two)
        onError("lucee.runtime.listener.ClassicAppListener", false, pageException("classic"));

        assertThat(reporter.getErrors()).hasSize(3);
    }

    @Test
    void abortIsControlFlowNotAnError() throws Exception {
        Object abort = LuceeRuntime.invokeStatic("lucee.runtime.exp.Abort", "newInstance", 1);
        onError("lucee.runtime.listener.ClassicAppListener", true, abort);
        onError("lucee.runtime.listener.NoneAppListener", false, abort);

        assertThat(reporter.getErrors()).isEmpty();
    }

    @Test
    void errorWrappedByTheApplicationListenerIsReportedAsTheOriginalOne() throws Exception {
        Object pe = pageException("in onRequestStart");
        Object wrapped = LuceeRuntime.newInstance("lucee.runtime.listener.ModernAppListenerException", pe, "onRequestStart");
        onError("lucee.runtime.listener.ClassicAppListener", true, wrapped);

        assertThat(reporter.getErrors()).hasSize(1);
        assertThat(reporter.getFirstError().getException()).isSameAs(pe);
    }

    @Test
    void abortThroughASpanIsNotAnError() throws Exception {
        Object abort = LuceeRuntime.invokeStatic("lucee.runtime.exp.Abort", "newInstance", 1);
        Throwable t = (Throwable) abort;
        assertThat(LuceeErrors.isSilentAbort(t)).isTrue();
        assertThat(LuceeErrors.reportable(t)).isNull();
        assertThat(LuceeErrors.reportable((Throwable) pageException("x"))).isNotNull();
    }

    @Test
    void notFoundIsAnAnswerNotAFailure() {
        assertThat(LuceeErrors.isNotFound(new java.nio.file.NoSuchFileException("/x/y.class"))).isTrue();
        assertThat(LuceeErrors.isNotFound(new java.io.FileNotFoundException("/x/y"))).isTrue();
        assertThat(LuceeErrors.isNotFound(new java.io.IOException("disk full"))).isFalse();
        assertThat(LuceeErrors.isInternalPath("/var/lucee/webcontext/abc/cfclasses/CF_x/_a_cfm$cf.class")).isTrue();
        assertThat(LuceeErrors.isInternalPath("/var/www/html/20/v1.cfm")).isFalse();
    }
}
