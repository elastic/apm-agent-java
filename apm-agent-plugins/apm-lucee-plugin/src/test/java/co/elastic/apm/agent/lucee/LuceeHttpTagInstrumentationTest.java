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

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The cfhttp tag itself, with the real Lucee class: Http.doEndTag needs a PageContext, which is not available here,
 * so it fails once the advice has run, and what the advice did is what is checked.
 */
class LuceeHttpTagInstrumentationTest extends LuceeInstrumentationTestBase {

    @Test
    void cfhttpIsAnExitSpanAndSendsTheTraceContext() throws Exception {
        Object tag = LuceeRuntime.newInstance("lucee.runtime.tag.Http");
        setField(tag, "url", "http://localhost:8200/echo");
        try {
            LuceeRuntime.invoke(tag, "doEndTag");
        } catch (Exception expected) {
        }

        SpanImpl span = singleSpan();
        assertThat(span.getType()).isEqualTo("external");
        assertThat(span.getSubtype()).isEqualTo("http");
        assertThat(span.getNameAsString()).isEqualTo("GET localhost");
        // the trace context is sent as a header of the request
        List<?> params = (List<?>) getField(tag, "params");
        List<Object> names = new java.util.ArrayList<>();
        for (Object param : params) {
            names.add(LuceeRuntime.invoke(param, "getName"));
        }
        assertThat(names).contains("traceparent");
    }
}
