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

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

public class ThreadUtil {

    /**
     * Handle for Thread.isVirtual(), or {@code null} if the JVM does not support virtual threads.
     * <p>
     * Thread.isVirtual() has been added in Java 19 as preview and Java 21 as non preview, while this code targets Java 7,
     * therefore it can't be called directly.
     * Because this check can be used very frequently, we use a method handle stored in a static final field instead of reflection:
     * the JIT can constant-fold and inline the invocation.
     */
    private static final MethodHandle IS_VIRTUAL = lookupIsVirtual();

    public static boolean isVirtual(Thread thread) {
        if (IS_VIRTUAL == null) {
            return false; //virtual threads are not supported, therefore no thread is virtual
        }
        try {
            return (boolean) IS_VIRTUAL.invokeExact(thread);
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    private static MethodHandle lookupIsVirtual() {
        try {
            MethodHandle isVirtual = MethodHandles.publicLookup()
                .findVirtual(Thread.class, "isVirtual", MethodType.methodType(boolean.class));
            //invoke to ensure it does not throw exceptions for preview versions
            boolean ignored = (boolean) isVirtual.invokeExact(Thread.currentThread());
            return isVirtual;
        } catch (Throwable e) {
            return null;
        }
    }
}
