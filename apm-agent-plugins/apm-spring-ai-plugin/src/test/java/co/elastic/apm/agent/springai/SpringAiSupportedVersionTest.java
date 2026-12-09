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

import static org.assertj.core.api.Assertions.assertThat;

@TestClassWithDependencyRunner.DisableOutsideOfRunner
class SpringAiSupportedVersionTest {

    private static final String[] MCP_CALLBACK_CLASSES = {
        "io/modelcontextprotocol/client/McpAsyncClient.class",
        "org/springframework/ai/mcp/annotation/method/tool/SyncMcpToolMethodCallback.class",
        "org/springframework/ai/mcp/annotation/method/tool/SyncStatelessMcpToolMethodCallback.class",
        "org/springframework/ai/mcp/annotation/method/tool/AsyncMcpToolMethodCallback.class",
        "org/springframework/ai/mcp/annotation/method/tool/AsyncStatelessMcpToolMethodCallback.class"
    };

    @Test
    void acceptsSpringAiVersion() throws Exception {
        URLClassLoader versionClassLoader = (URLClassLoader) getClass().getClassLoader();
        try (URLClassLoader isolatedClassLoader = new URLClassLoader(versionClassLoader.getURLs(), null)) {
            SpringAiClassLoaderMatcherAssertions.assertClassLoaderMatcher(isolatedClassLoader, true);
            for (String callbackClass : MCP_CALLBACK_CLASSES) {
                assertThat(isolatedClassLoader.getResource(callbackClass)).isNotNull();
            }
        }
    }
}
