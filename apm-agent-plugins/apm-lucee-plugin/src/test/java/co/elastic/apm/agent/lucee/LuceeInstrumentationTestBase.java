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

import co.elastic.apm.agent.AbstractInstrumentationTest;
import co.elastic.apm.agent.impl.transaction.SpanImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

import java.lang.reflect.Field;

/**
 * Runs the real Lucee classes (from the compile dependency) inside a test transaction.
 * Signature compatibility with the other Lucee versions is covered by {@link LuceeVersionMatrixTest}.
 */
abstract class LuceeInstrumentationTestBase extends AbstractInstrumentationTest {

    @BeforeEach
    void startTransaction() {
        startTestRootTransaction("lucee test");
    }

    @AfterEach
    void endTransaction() {
        if (tracer.currentTransaction() != null) {
            tracer.currentTransaction().deactivate().end();
        }
    }

    static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    static Object getField(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    static SpanImpl singleSpan() {
        org.assertj.core.api.Assertions.assertThat(reporter.getSpans()).hasSize(1);
        return reporter.getFirstSpan();
    }
}
