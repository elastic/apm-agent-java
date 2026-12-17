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

import co.elastic.apm.agent.sdk.logging.Logger;
import co.elastic.apm.agent.sdk.logging.LoggerFactory;
import co.elastic.apm.agent.tracer.AbstractSpan;
import co.elastic.apm.agent.tracer.Outcome;
import co.elastic.apm.agent.tracer.Span;

import javax.annotation.Nullable;
import java.lang.reflect.Method;

/**
 * What Lucee throws, and what is worth reporting as an error.
 * <p>
 * {@code cfabort}, {@code cflocation}, {@code cfcontent}... end a request by throwing {@code lucee.runtime.exp.Abort}.
 * That is control flow, Lucee itself ignores it ({@code Abort.isSilentAbort}), and so do we.
 * A request timeout is also an {@code Abort}, but it is a real error.
 * </p>
 * <p>
 * An exception is reported once, where Lucee gives up on the request ({@link LuceeErrorInstrumentation}).
 * An exception passing through one of our spans only marks the span as failed: it may well be caught by a
 * {@code try/catch} in the CFML code, and when it is not it is reported at the end of the request anyway.
 * </p>
 */
final class LuceeErrors {

    private static final Logger logger = LoggerFactory.getLogger(LuceeErrors.class);

    private static final String ABORT = "lucee.runtime.exp.Abort";
    private static final String REQUEST_TIMEOUT = "lucee.runtime.exp.RequestTimeoutException";

    private LuceeErrors() {
    }

    /**
     * Lucee wraps exceptions raised while calling an {@code Application.cfc} event, and boxes them when they have to cross
     * code that doesn't declare them. The wrapper's stack trace points at Lucee, the wrapped one at the CFML code.
     */
    static Throwable unwrap(Throwable t) {
        for (int i = 0; i < 5 && t != null; i++) {
            String name = t.getClass().getName();
            if (!name.endsWith("ModernAppListenerException") && !name.endsWith("PageExceptionBox")) {
                break;
            }
            Throwable inner = null;
            try {
                Method m = t.getClass().getMethod("getPageException");
                inner = (Throwable) m.invoke(t);
            } catch (Throwable e) {
                // keep what we have: the error is reported wrapped, a Lucee change is the likely cause
                logger.debug("Failed to unwrap the Lucee exception {}", t.getClass().getName(), e);
            }
            if (inner == null || inner == t) {
                break;
            }
            t = inner;
        }
        return t;
    }

    /**
     * Same decision as {@code Abort.isSilentAbort}, without the dependency on a Lucee core class.
     */
    static boolean isSilentAbort(@Nullable Throwable t) {
        t = unwrap(t);
        boolean abort = false;
        for (Class<?> c = t == null ? null : t.getClass(); c != null; c = c.getSuperclass()) {
            String name = c.getName();
            if (name.equals(REQUEST_TIMEOUT)) {
                return false;
            }
            abort |= name.equals(ABORT);
        }
        return abort;
    }

    /**
     * Exception to report for something thrown through one of our spans: nothing for control flow.
     */
    @Nullable
    static Throwable reportable(@Nullable Throwable t) {
        return t == null || isSilentAbort(t) ? null : unwrap(t);
    }

    /**
     * The span (or transaction) failed, the error itself is reported at the end of the request if nobody handles it.
     */
    static void markFailed(AbstractSpan<?> span, @Nullable Throwable t) {
        if (reportable(t) != null) {
            span.withOutcome(Outcome.FAILURE);
        }
    }

    /**
     * Ends a span for which the failure itself is not reported as an error.
     */
    static void end(Span<?> span, @Nullable Throwable t) {
        try {
            markFailed(span, t);
        } finally {
            span.deactivate().end();
        }
    }

    /**
     * A file that is not there is an answer, not a failure: Lucee looks for the compiled class of a template before
     * compiling it, and checks that a file exists by opening it.
     */
    static boolean isNotFound(@Nullable Throwable t) {
        return t instanceof java.io.FileNotFoundException || t instanceof java.nio.file.NoSuchFileException;
    }

    /**
     * Lucee's own files (compiled classes of the templates), not the application's.
     */
    static boolean isInternalPath(@Nullable String path) {
        return path != null && (path.contains("/cfclasses/") || path.contains("\\cfclasses\\"));
    }
}
