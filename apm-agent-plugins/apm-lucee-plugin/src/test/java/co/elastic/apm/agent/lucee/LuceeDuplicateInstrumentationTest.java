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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class LuceeDuplicateInstrumentationTest extends LuceeInstrumentationTestBase {

    private static Object duplicate(Object value) throws Exception {
        return LuceeRuntime.invokeStatic("lucee.runtime.op.Duplicator", "duplicate", value, true);
    }

    @Test
    void duplicateOfNestedStructureCreatesASingleSpan() throws Exception {
        Map<String, Object> inner = new HashMap<>();
        inner.put("key", "value");
        List<Object> list = new ArrayList<>();
        list.add(inner);
        list.add(new ArrayList<>(list));
        Map<String, Object> outer = new HashMap<>();
        outer.put("list", list);

        Object copy = duplicate(outer);

        assertThat(copy).isNotSameAs(outer);
        assertThat(reporter.getSpans())
            .describedAs("nested duplications are covered by the outer span")
            .hasSize(1);
        assertThat(reporter.getFirstSpan().getNameAsString()).isEqualTo("Duplication");
        assertThat(reporter.getFirstSpan().getAction()).isEqualTo("duplicate");
    }

    @Test
    void sequentialDuplicationsEachGetASpan() throws Exception {
        duplicate(new HashMap<>());
        duplicate(new HashMap<>());

        assertThat(reporter.getSpans()).hasSize(2);
    }
}
