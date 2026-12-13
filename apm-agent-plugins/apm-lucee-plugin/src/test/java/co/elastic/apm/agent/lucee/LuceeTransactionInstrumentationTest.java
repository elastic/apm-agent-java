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

import java.sql.Connection;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class LuceeTransactionInstrumentationTest extends LuceeInstrumentationTestBase {

    private Object manager() throws Exception {
        // ConfigPro is not needed by the transaction demarcation methods
        return LuceeRuntime.newInstance("lucee.runtime.db.DatasourceManagerImpl", new Object[]{null});
    }

    @Test
    void beginWithIsolationName() throws Exception {
        LuceeRuntime.invoke(manager(), "begin", "read_committed");

        SpanImpl span = singleSpan();
        assertThat(span.getNameAsString()).isEqualTo("BEGIN read_committed");
        assertThat(span.getType()).isEqualTo("app");
        assertThat(span.getSubtype()).isEqualTo("internal");
        assertThat(span.getAction()).isEqualTo("begin");
    }

    @Test
    void beginWithIsolationLevel() throws Exception {
        LuceeRuntime.invoke(manager(), "begin", Connection.TRANSACTION_SERIALIZABLE);

        SpanImpl span = singleSpan();
        assertThat(span.getNameAsString()).isEqualTo("BEGIN serializable");
        assertThat(span.getAction()).isEqualTo("begin");
    }

    @Test
    void beginWithNonStandardIsolationLevelFallsBackToTheNumber() throws Exception {
        LuceeRuntime.invoke(manager(), "begin", 9999);

        assertThat(singleSpan().getNameAsString()).isEqualTo("BEGIN 9999");
    }

    @Test
    void beginWithoutArgumentIsNamedAfterTheMethod() throws Exception {
        LuceeRuntime.invoke(manager(), "begin");

        assertThat(singleSpan().getNameAsString()).isEqualTo("begin");
    }

    @Test
    void transactionLifecycle() throws Exception {
        Object manager = manager();
        LuceeRuntime.invoke(manager, "begin");
        LuceeRuntime.invoke(manager, "commit");

        assertThat(reporter.getSpans().stream().map(s -> s.getNameAsString()).collect(Collectors.toList()))
            .containsExactly("begin", "commit");
    }
}
