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
package co.elastic.apm.agent.sdk.internal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledForJreRange;
import org.junit.jupiter.api.condition.JRE;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.AssertionsForClassTypes.assertThat;

public class ThreadUtilTest {

    @Test
    public void checkPlatformThreadVirtual() {
        Thread t1 = new Thread();
        assertThat(ThreadUtil.isVirtual(t1)).isFalse();
    }

    @Test
    @DisabledForJreRange(max = JRE.JAVA_20)
    public void checkVirtualThreadVirtual() throws Exception {
        Runnable task = () -> {
        };
        Thread thread = (Thread) Thread.class.getMethod("startVirtualThread", Runnable.class).invoke(null, task);
        assertThat(ThreadUtil.isVirtual(thread)).isTrue();
    }

    @Test
    public void checkWithoutByteBuddyUnsafe(@TempDir Path tempDir) throws Exception {
        // a fresh JVM is required because ThreadUtil is statically initialized only once per JVM
        File stdout = tempDir.resolve("stdout.txt").toFile();
        File stderr = tempDir.resolve("stderr.txt").toFile();
        Process process = new ProcessBuilder(
            System.getProperty("java.home") + File.separator + "bin" + File.separator + "java",
            "-Dnet.bytebuddy.safe=true",
            "-cp", System.getProperty("java.class.path"),
            IsVirtualMain.class.getName())
            .redirectOutput(stdout)
            .redirectError(stderr)
            .start();
        try {
            assertThat(process.waitFor(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            process.destroyForcibly();
        }

        assertThat(process.exitValue())
            .describedAs(new String(Files.readAllBytes(stderr.toPath()), StandardCharsets.UTF_8))
            .isZero();
        assertThat(new String(Files.readAllBytes(stdout.toPath()), StandardCharsets.UTF_8).trim()).isEqualTo("false");
    }

    public static class IsVirtualMain {
        public static void main(String[] args) {
            System.out.println(ThreadUtil.isVirtual(Thread.currentThread()));
        }
    }
}
