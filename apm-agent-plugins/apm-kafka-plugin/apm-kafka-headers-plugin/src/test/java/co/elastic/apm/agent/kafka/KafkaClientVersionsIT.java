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
package co.elastic.apm.agent.kafka;

import co.elastic.apm.agent.testutils.JUnit4TestClassWithDependencyRunner;
import org.apache.kafka.common.utils.AppInfoParser;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import java.util.Arrays;

@RunWith(Parameterized.class)
public class KafkaClientVersionsIT {
    private final JUnit4TestClassWithDependencyRunner runner;

    public KafkaClientVersionsIT(String version) throws Exception {
        runner = new JUnit4TestClassWithDependencyRunner("org.apache.kafka", "kafka-clients", version,
            KafkaIT.class, KafkaIT.Consumer.class, KafkaIT.RecordIterationMode.class, KafkaIT.TestScenario.class,
            KafkaIT.ConsumerRecordConsumer.class);
    }

    @Parameterized.Parameters(name = "{0}")
    public static Iterable<Object[]> data() {
        return Arrays.asList(new Object[][]{
            // Match the version on Maven's test classpath to avoid loading two different Kafka clients.
            {AppInfoParser.getVersion()}
        });
    }

    @Test
    public void testVersions() {
        runner.run();
    }
}
