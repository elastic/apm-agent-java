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

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import org.junit.jupiter.api.Assumptions;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Gives access to the real Lucee classes of the release under test ({@code -Dlucee.jar}, see the {@code lucee-X.Y}
 * profiles), loaded in an isolated class loader.
 * <p>
 * The Lucee jar bundles Felix, which installs global URL handlers and therefore can't live on the test class path,
 * and the Lucee core classes are only available inside the jar as {@code core/core.lco}, so nothing needs to be
 * checked in the repository.
 * </p>
 */
final class LuceeRuntime {

    private static File jar;
    private static Path coreLco;
    private static ClassLoader classLoader;

    private LuceeRuntime() {
    }

    static synchronized File jar() {
        if (jar == null) {
            String path = System.getProperty("lucee.jar");
            assertThat(path).describedAs("-Dlucee.jar must point to a Lucee jar").isNotNull();
            jar = new File(path);
            assertThat(jar).exists();
            // guards against silently testing another release than the one selected
            assertThat(jar.getName()).contains(System.getProperty("lucee.version"));
        }
        return jar;
    }

    /**
     * @return the Lucee core implementation, shipped as a zip inside the loader jar
     */
    static synchronized Path coreLco() throws IOException {
        if (coreLco == null) {
            Path lco = Files.createTempFile("lucee-core", ".lco");
            lco.toFile().deleteOnExit();
            try (JarFile loader = new JarFile(jar())) {
                JarEntry core = loader.getJarEntry("core/core.lco");
                assertThat(core).describedAs("core/core.lco in " + jar()).isNotNull();
                try (InputStream in = loader.getInputStream(core)) {
                    Files.copy(in, lco, StandardCopyOption.REPLACE_EXISTING);
                }
            }
            coreLco = lco;
        }
        return coreLco;
    }

    static synchronized ClassLoader classLoader() throws IOException {
        if (classLoader == null) {
            classLoader = newClassLoader();
        }
        return classLoader;
    }

    /**
     * @return a new class loader, to inspect Lucee without loading its classes in the shared one, as they must be loaded
     * after the instrumentation has been set up
     */
    static ClassLoader newClassLoader() throws IOException {
        return new URLClassLoader(
            new URL[]{coreLco().toUri().toURL(), jar().toURI().toURL()},
            LuceeRuntime.class.getClassLoader());
    }

    static Class<?> load(String className) throws Exception {
        try {
            return Class.forName(className, true, classLoader());
        } catch (UnsupportedClassVersionError e) {
            // e.g. Lucee 8 requires Java 21, run the tests with -Dtest_java_binary=<java 21 binary>
            Assumptions.assumeTrue(false, "Lucee " + System.getProperty("lucee.version") + " can't run on this JVM: " + e.getMessage());
            throw e;
        }
    }

    static Object newInstance(String className, Object... args) throws Exception {
        for (Constructor<?> constructor : load(className).getConstructors()) {
            if (matches(constructor.getParameterTypes(), args)) {
                return call(() -> constructor.newInstance(args));
            }
        }
        throw new NoSuchMethodException("constructor of " + className);
    }

    static Object invoke(Object target, String method, Object... args) throws Exception {
        return invoke(target.getClass(), target, method, args);
    }

    static Object invokeStatic(String className, String method, Object... args) throws Exception {
        return invoke(load(className), null, method, args);
    }

    /**
     * Calls a method, rethrowing what it throws instead of a reflection wrapper
     */
    private static Object invoke(Class<?> type, Object target, String method, Object[] args) throws Exception {
        for (Method m : type.getMethods()) {
            if (m.getName().equals(method) && matches(m.getParameterTypes(), args)) {
                return call(() -> m.invoke(target, args));
            }
        }
        throw new NoSuchMethodException(type.getName() + "#" + method);
    }

    /**
     * Calls the public static method with the most parameters among the ones with the given name, whose first
     * parameter is of the type of {@code first}. The other parameters get neutral defaults (null, 5s timeouts, true).
     * Lucee changes the exact signature of its internal HTTP helpers between versions, but not their shape.
     */
    static Object invokeStaticWithDefaults(String className, String method, Class<?> returnType, Object first) throws Exception {
        Method best = null;
        for (Method m : load(className).getMethods()) {
            if (m.getName().equals(method) && java.lang.reflect.Modifier.isStatic(m.getModifiers())
                && m.getParameterCount() > 0 && m.getParameterTypes()[0].isInstance(first)
                && returnType.isAssignableFrom(m.getReturnType())
                && (best == null || m.getParameterCount() > best.getParameterCount())) {
                best = m;
            }
        }
        if (best == null) {
            throw new NoSuchMethodException(className + "#" + method);
        }
        Class<?>[] types = best.getParameterTypes();
        Object[] args = new Object[types.length];
        args[0] = first;
        for (int i = 1; i < types.length; i++) {
            if (types[i] == boolean.class) {
                args[i] = Boolean.TRUE;
            } else if (types[i] == long.class) {
                args[i] = 5000L;
            } else if (types[i] == int.class) {
                args[i] = 5000;
            } else if (types[i] == String.class && i == types.length - 1 - (types[types.length - 1] == boolean.class ? 1 : 0) - 2) {
                args[i] = null;
            }
        }
        final Method toCall = best;
        return call(() -> toCall.invoke(null, args));
    }

    private static boolean matches(Class<?>[] types, Object[] args) {
        if (types.length != args.length) {
            return false;
        }
        for (int i = 0; i < types.length; i++) {
            if (args[i] == null) {
                if (types[i].isPrimitive()) {
                    return false;
                }
            } else if (!box(types[i]).isInstance(args[i])) {
                return false;
            }
        }
        return true;
    }

    private static Class<?> box(Class<?> type) {
        if (!type.isPrimitive()) {
            return type;
        }
        if (type == int.class) return Integer.class;
        if (type == long.class) return Long.class;
        if (type == boolean.class) return Boolean.class;
        if (type == short.class) return Short.class;
        if (type == double.class) return Double.class;
        if (type == byte.class) return Byte.class;
        if (type == char.class) return Character.class;
        return Float.class;
    }

    private interface ReflectiveCall {
        Object call() throws Exception;
    }

    private static Object call(ReflectiveCall call) throws Exception {
        try {
            return call.call();
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Exception) {
                throw (Exception) e.getCause();
            }
            throw e;
        }
    }
}
