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

import co.elastic.apm.agent.tracer.AbstractSpan;
import co.elastic.apm.agent.tracer.Span;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.matcher.ElementMatcher;

import javax.annotation.Nullable;

import static net.bytebuddy.matcher.ElementMatchers.named;
import static net.bytebuddy.matcher.ElementMatchers.hasSuperType;
import static net.bytebuddy.matcher.ElementMatchers.takesArgument;
import static net.bytebuddy.matcher.ElementMatchers.takesArguments;

import java.util.Collection;
import java.util.Arrays;
import java.sql.Connection;

public class LuceeDBManagerBeginIntegerInstrumentation extends LuceeBaseInstrumentation {

    @Override
    public ElementMatcher<? super TypeDescription> getTypeMatcher() {
        return hasSuperType(named("lucee.runtime.db.DataSourceManager"));
    }

    @Override
    public ElementMatcher<? super MethodDescription> getMethodMatcher() {
        return named("begin")
            .and(takesArguments(1).and(takesArgument(0, int.class)));
    }

    @Override
    public Collection<String> getInstrumentationGroupNames() {
        return Arrays.asList("lucee", "transaction");
    }

    @Override
    public String getAdviceClassName() {
        return "co.elastic.apm.agent.lucee.LuceeDBManagerBeginIntegerInstrumentation$CfDBMBeginIntegerAdvice";
    }

    public static class CfDBMBeginIntegerAdvice {

        @Advice.OnMethodEnter(suppress = Throwable.class, inline = false)
        public static Object onBeforeExecute(@Advice.Argument(value=0) int isolationMode) {

            if (tracer == null || tracer.getActive() == null) {
                return null;
            }

            String transactionIsolationLvl = String.valueOf(isolationMode);
            switch(isolationMode) {
                case Connection.TRANSACTION_READ_UNCOMMITTED:
                    transactionIsolationLvl = "read_uncommitted";
                    break;
                case Connection.TRANSACTION_READ_COMMITTED:
                    transactionIsolationLvl = "read_committed";
                    break;
                case Connection.TRANSACTION_REPEATABLE_READ:
                    transactionIsolationLvl = "repeatable_read";
                    break;
                case Connection.TRANSACTION_SERIALIZABLE:
                    transactionIsolationLvl = "serializable";
                    break;
                case Connection.TRANSACTION_NONE:
                    transactionIsolationLvl = "none";
                    break;
            }
            
            Span<?> span = tracer.currentContext().createSpan();
            if (span == null) {
                return null;
            }
            span
                .withName("BEGIN " + transactionIsolationLvl)
                .withType("app")
                .withSubtype("internal")
                .withAction("begin");

            span.activate();
            return span;
        }

        @Advice.OnMethodExit(suppress = Throwable.class, onThrowable = Throwable.class, inline = false)
        public static void onAfterExecute(@Advice.Enter @Nullable Object span,
                                          @Advice.Thrown @Nullable Throwable t) {
            if (span != null) {
                LuceeErrors.end((Span<?>) span, t);
            }
        }
    }
}
