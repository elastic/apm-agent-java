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

import co.elastic.apm.agent.sdk.ElasticApmInstrumentation;
import net.bytebuddy.ByteBuddy;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.dynamic.ClassFileLocator;
import net.bytebuddy.pool.TypePool;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies the instrumentations against the <b>real class files</b> of the Lucee release in
 * {@code -Dlucee.jar} (see the {@code lucee-X.Y} maven profiles, e.g. {@code mvn test -Plucee-6.2}).
 * <p>
 * For every instrumentation it checks that the type and method matchers still hit something and that the advice can
 * actually be woven in the matched methods, which validates {@code @Advice.FieldValue} names/types and
 * {@code @Advice.Argument} indexes. Lucee moves things around between major versions, this is the safety net.
 * </p>
 */
class LuceeVersionMatrixTest {

    /**
     * Instrumentations targeting code that is not shipped in the Lucee core jar (separate extensions).
     */
    private static final Set<String> NOT_IN_CORE = Set.of(
        LuceeExtensionImageTagInstrumentation.class.getName(),
        // Apache POI, not part of Lucee
        LuceeSpreadsheetInstrumentation.class.getName());

    /**
     * The mail classes are in the core up to Lucee 7.0, and in the Mail extension (not on this classpath) from 7.1.
     */
    private static final Set<String> MAIL = Set.of(
        LuceeMailSpoolerInstrumentation.class.getName(),
        LuceeMailSendInstrumentation.class.getName(),
        LuceeMailSubmitInstrumentation.class.getName(),
        LuceeMailQueueInstrumentation.class.getName());

    private static ClassLoader inspectionLoader;
    private static TypePool pool;
    private static ClassFileLocator locator;
    private static List<String> classNames;

    @BeforeAll
    static void loadLucee() throws IOException {
        inspectionLoader = LuceeRuntime.newClassLoader();
        File jar = LuceeRuntime.jar();
        classNames = new ArrayList<>();
        try (JarFile loader = new JarFile(jar)) {
            collect(loader);
        }
        JarFile coreJar = new JarFile(LuceeRuntime.coreLco().toFile());
        collect(coreJar);

        locator = new ClassFileLocator.Compound(
            new ClassFileLocator.ForJarFile(coreJar),
            ClassFileLocator.ForJarFile.of(jar),
            ClassFileLocator.ForClassLoader.of(inspectionLoader));
        pool = new TypePool.Default.WithLazyResolution(
            new TypePool.CacheProvider.Simple(), locator, TypePool.Default.ReaderMode.FAST,
            // JDK only, everything else is read from bytes
            TypePool.ClassLoading.of(ClassLoader.getPlatformClassLoader()));
    }

    private static void collect(JarFile jar) {
        Enumeration<JarEntry> entries = jar.entries();
        while (entries.hasMoreElements()) {
            String name = entries.nextElement().getName();
            if (name.endsWith(".class") && name.startsWith("lucee/")) {
                classNames.add(name.substring(0, name.length() - ".class".length()).replace('/', '.'));
            }
        }
    }

    static Stream<ElasticApmInstrumentation> instrumentations() {
        List<ElasticApmInstrumentation> list = new ArrayList<>();
        for (ElasticApmInstrumentation i : ServiceLoader.load(ElasticApmInstrumentation.class)) {
            if (i.getClass().getName().startsWith("co.elastic.apm.agent.lucee.")) {
                list.add(i);
            }
        }
        return list.stream();
    }

    private static boolean hasCause(Throwable e, Class<? extends Throwable> type) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (type.isInstance(t)) {
                return true;
            }
        }
        return false;
    }

    @Test
    void allInstrumentationsAreRegistered() throws Exception {
        Set<String> registered = instrumentations().map(i -> i.getClass().getSimpleName()).collect(Collectors.toSet());
        try (Stream<Path> files = Files.list(Path.of("src/main/java/co/elastic/apm/agent/lucee"))) {
            Set<String> declared = files.map(p -> p.getFileName().toString())
                .filter(n -> n.endsWith("Instrumentation.java") && !n.equals("LuceeBaseInstrumentation.java"))
                .map(n -> n.substring(0, n.length() - ".java".length()))
                .collect(Collectors.toSet());
            assertThat(registered).isEqualTo(new HashSet<>(declared));
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("instrumentations")
    void matchersHitAndAdviceWeaves(ElasticApmInstrumentation instrumentation) throws Exception {
        String name = instrumentation.getClass().getSimpleName();
        if (NOT_IN_CORE.contains(instrumentation.getClass().getName())) {
            return;
        }
        TypeDescription advice = pool.describe(instrumentation.getAdviceClassName()).resolve();
        List<String> woven = new ArrayList<>();
        List<String> failures = new ArrayList<>();

        for (String className : classNames) {
            TypeDescription type;
            try {
                type = pool.describe(className).resolve();
                if (!instrumentation.getTypeMatcher().matches(type)) {
                    continue;
                }
            } catch (Throwable e) {
                // class with an unresolvable (optional) dependency, can't be a target
                continue;
            }
            List<MethodDescription.InDefinedShape> methods = new ArrayList<>();
            try {
                for (MethodDescription.InDefinedShape m : type.getDeclaredMethods()) {
                    try {
                        if (instrumentation.getMethodMatcher().matches(m)) {
                            methods.add(m);
                        }
                    } catch (LinkageError | IllegalStateException e) {
                        // signature uses a class that Lucee bundles via OSGi and that is not on this classpath
                    }
                }
            } catch (LinkageError | IllegalStateException e) {
                continue;
            }
            if (methods.isEmpty()) {
                continue;
            }
            try {
                new ByteBuddy().redefine(type, locator)
                    .visit(Advice.to(advice, locator).on(instrumentation.getMethodMatcher()))
                    .make();
                woven.add(className + methods.stream().map(m -> m.getName()).distinct().collect(Collectors.toList()));
            } catch (Throwable e) {
                if (hasCause(e, TypePool.Resolution.NoSuchTypeException.class)) {
                    // optional third party library (smb, ftp...) that is bundled by Lucee as a separate OSGi bundle
                    continue;
                }
                failures.add(className + ": " + e + " at " + java.util.Arrays.stream(e.getStackTrace()).limit(8)
                    .map(StackTraceElement::toString).collect(Collectors.joining(" < ")));
            }
        }
        assertThat(failures).describedAs(name + " advice cannot be applied").isEmpty();
        boolean mailMovedToExtension = MAIL.contains(instrumentation.getClass().getName())
            && !classNames.contains("lucee.runtime.net.smtp.SMTPClient");
        if (!mailMovedToExtension) {
            assertThat(woven).describedAs(name + " matched no method in Lucee " + System.getProperty("lucee.version")).isNotEmpty();
        }
    }
}
