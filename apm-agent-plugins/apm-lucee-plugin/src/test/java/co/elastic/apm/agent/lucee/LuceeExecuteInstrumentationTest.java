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

class LuceeExecuteInstrumentationTest extends LuceeInstrumentationTestBase {

    // Execute.doEndTag needs a PageContext, which is not available here: the span is reported anyway,
    // as the instrumented method fails after the advice has started the span
    private static void endTagIgnoringFailure(Object execute) throws Exception {
        try {
            LuceeRuntime.invoke(execute, "doEndTag");
        } catch (Exception expected) {
        }
    }

    @Test
    void spanNamedAfterTheProgramOnly() throws Exception {
        Object execute = LuceeRuntime.newInstance("lucee.runtime.tag.Execute");
        setField(execute, "name", "/usr/bin/ffmpeg -i secret-token.mp4 out.mp3");
        endTagIgnoringFailure(execute);

        SpanImpl span = singleSpan();
        assertThat(span.getNameAsString()).isEqualTo("Execute ffmpeg");
        assertThat(span.getType()).isEqualTo("process");
        assertThat(span.getAction()).isEqualTo("execute");
        assertThat(span.getNameAsString()).doesNotContain("secret");
        assertThat(reporter.getErrors()).isEmpty();
    }

    @Test
    void programFromTheBodyWhenThereIsNoName() throws Exception {
        Object execute = LuceeRuntime.newInstance("lucee.runtime.tag.Execute");
        setField(execute, "body", "convert a.png b.jpg");
        endTagIgnoringFailure(execute);

        assertThat(singleSpan().getNameAsString()).isEqualTo("Execute convert");
    }

    @Test
    void programName() {
        assertThat(LuceeExecuteInstrumentation.programName(null)).isEqualTo("unknown");
        assertThat(LuceeExecuteInstrumentation.programName("  ")).isEqualTo("unknown");
        assertThat(LuceeExecuteInstrumentation.programName("C:\\tools\\conv.exe /x")).isEqualTo("conv.exe");
        assertThat(LuceeExecuteInstrumentation.programName("\"/opt/my tool/run\"")).isEqualTo("run");
        assertThat(LuceeExecuteInstrumentation.programName("\"/opt/my tool/run\" --token=secret")).isEqualTo("run");
        assertThat(LuceeExecuteInstrumentation.programName("\"C:\\Program Files\\conv.exe\" /x /key=secret")).isEqualTo("conv.exe");
    }
}
