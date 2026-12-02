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
package co.elastic.apm.agent.springai;

import co.elastic.apm.agent.testutils.TestClassWithDependencyRunner;
import org.junit.jupiter.api.Test;

import java.net.URLClassLoader;

// This test must only run through TestClassWithDependencyRunner, which supplies the unsupported
// Spring AI version in an isolated class loader instead of using the module's regular test classpath.
@TestClassWithDependencyRunner.DisableOutsideOfRunner
class SpringAiUnsupportedVersionTest {

    @Test
    void rejectsSpringAiVersion() throws Exception {
        URLClassLoader versionClassLoader = (URLClassLoader) getClass().getClassLoader();
        try (URLClassLoader isolatedClassLoader = new URLClassLoader(versionClassLoader.getURLs(), null)) {
            SpringAiClassLoaderMatcherAssertions.assertClassLoaderMatcher(isolatedClassLoader, false);
        }
    }
}
