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
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LuceeLockInstrumentationTest extends LuceeInstrumentationTestBase {

    // Lock.doStartTag needs a PageContext, which is not available here: the span must be reported anyway,
    // marked as failed, as the instrumented method fails after the advice has started the span
    private static void startTagIgnoringFailure(Object lock) throws Exception {
        try {
            LuceeRuntime.invoke(lock, "doStartTag");
        } catch (Exception expected) {
        }
    }

    @Test
    void namedExclusiveLock() throws Exception {
        Object lock = LuceeRuntime.newInstance("lucee.runtime.tag.Lock");
        setField(lock, "name", "myLock");
        startTagIgnoringFailure(lock);

        SpanImpl span = singleSpan();
        assertThat(span.getNameAsString()).isEqualTo("CFLock named:myLock");
        assertThat(span.getType()).isEqualTo("app");
        assertThat(span.getSubtype()).isEqualTo("internal");
        assertThat(span.getAction()).isEqualTo("lock-exclusive");
        // the failure of the tag is not reported by the span, the end of the request does it if nobody handles it
        assertThat(reporter.getErrors()).isEmpty();
        assertThat(span.getOutcome()).isEqualTo(co.elastic.apm.agent.tracer.Outcome.FAILURE);
    }

    @Test
    void scopedReadOnlyLock() throws Exception {
        Object lock = LuceeRuntime.newInstance("lucee.runtime.tag.Lock");
        setField(lock, "scope", (short) 3);
        setField(lock, "type", (short) 0);
        startTagIgnoringFailure(lock);

        SpanImpl span = singleSpan();
        assertThat(span.getNameAsString()).isEqualTo("CFLock scoped:session");
        assertThat(span.getAction()).isEqualTo("lock-shared");
    }

    @Test
    void anonymousLock() throws Exception {
        Object lock = LuceeRuntime.newInstance("lucee.runtime.tag.Lock");
        setField(lock, "id", "abc");
        startTagIgnoringFailure(lock);

        assertThat(singleSpan().getNameAsString()).isEqualTo("CFLock anonymous:id-abc");
    }
}
