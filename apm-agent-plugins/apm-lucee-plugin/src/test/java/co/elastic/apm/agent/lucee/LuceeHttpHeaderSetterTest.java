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

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The cfhttp tag is a Lucee core class: it is accessed reflectively and must keep working on all versions.
 */
class LuceeHttpHeaderSetterTest extends LuceeInstrumentationTestBase {

    @Test
    void headerIsAddedAsHeaderParam() throws Exception {
        Object tag = LuceeRuntime.newInstance("lucee.runtime.tag.Http");

        new LuceeHttpHeaderSetter().setHeader("traceparent", "00-abc-def-01", tag);

        List<?> params = (List<?>) getField(tag, "params");
        assertThat(params).hasSize(1);
        Object param = params.get(0);
        assertThat(LuceeRuntime.invoke(param, "getName")).isEqualTo("traceparent");
        assertThat(LuceeRuntime.invoke(param, "getValue")).isEqualTo("00-abc-def-01");
        assertThat(LuceeRuntime.invoke(param, "getType")).isEqualTo(4);
    }
}
