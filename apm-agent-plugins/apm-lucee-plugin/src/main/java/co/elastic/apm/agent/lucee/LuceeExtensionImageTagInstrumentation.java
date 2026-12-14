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

import java.util.Collection;
import java.util.Arrays;
import lucee.commons.io.res.Resource;
import java.io.File;

public class LuceeExtensionImageTagInstrumentation extends LuceeBaseInstrumentation {
    //org.lucee.extension.image.tag.Image#doStartTag
    @Override
    public ElementMatcher<? super TypeDescription> getTypeMatcher() {
        return named("org.lucee.extension.image.tag.Image");
    }

    @Override
    public ElementMatcher<? super MethodDescription> getMethodMatcher() {
        return named("doStartTag");
    }

    @Override
    public Collection<String> getInstrumentationGroupNames() {
        return Arrays.asList("lucee", "image");
    }

    @Override
    public String getAdviceClassName() {
        return "co.elastic.apm.agent.lucee.LuceeExtensionImageTagInstrumentation$CfImageAdvice";
    }
    public static class CfImageAdvice {

        @Advice.OnMethodEnter(suppress = Throwable.class, inline = false)
        public static Object onBeforeExecute(
                @Advice.FieldValue(value="strAction") @Nullable String strAction,
                @Advice.FieldValue(value="oSource") @Nullable Object oSource,
                @Advice.FieldValue(value="base64") boolean base64) {

            if (tracer == null || tracer.getActive() == null) {
                return null;
            }
            String str = "Unknown Image";
            if (oSource instanceof CharSequence) {
                if (base64) {
                    // the source is the image itself: keep its content out of the span name
                    str = "base64 data (" + ((CharSequence) oSource).length() + " characters)";
                } else {
                    str = oSource.toString();
                }
            } else if (oSource instanceof Resource) {
                try {
                    str = ((Resource)oSource).getCanonicalPath();
                } catch (Throwable e) {}
            } else if (oSource instanceof File) {
                try {
                    str = ((File)oSource).getCanonicalPath();
                } catch (Throwable e) {}
            }
            
            Span<?> span = tracer.currentContext().createSpan();
            if (span == null) {
                return null;
            }
            String action = strAction != null ? strAction : "unknown";
            span
                .withName("cfImage " + action + " on " + str)
                .withType("app")
                .withSubtype("internal")
                .withAction("image:" + action);
            span.activate();
            return span;
        }

        @Advice.OnMethodExit(suppress = Throwable.class, onThrowable = Throwable.class, inline = false)
        public static void onAfterExecute(@Advice.Enter @Nullable Object span,
                                          @Advice.Return int retval,
                                          @Advice.Thrown @Nullable Throwable t) {
            if (span != null) {
                LuceeErrors.end((Span<?>) span, t);
            }
        }
    }
}
