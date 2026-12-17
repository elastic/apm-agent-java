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

import co.elastic.apm.agent.sdk.logging.Logger;
import co.elastic.apm.agent.sdk.logging.LoggerFactory;
import co.elastic.apm.agent.httpclient.HttpClientHelper;
import co.elastic.apm.agent.tracer.Span;
import co.elastic.apm.agent.tracer.AbstractSpan;
import co.elastic.apm.agent.tracer.dispatch.TextHeaderSetter;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.matcher.ElementMatcher;

import javax.annotation.Nullable;

import static net.bytebuddy.matcher.ElementMatchers.hasSuperType;
import static net.bytebuddy.matcher.ElementMatchers.named;

import java.net.MalformedURLException;
import java.net.URL;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.Collection;

import lucee.runtime.PageContext;
import lucee.runtime.type.Struct;

/**
 * Instruments the {@code <cfhttp>} tag ({@code lucee.runtime.tag.Http#doEndTag}), where the request is built from the
 * tag attributes and executed.
 * <p>
 * The tag runs the request with its own client code: it does not go through the helpers of
 * {@link LuceeHttpEngineInstrumentation}, so both are needed and they do not overlap. The span is created from the
 * {@code url} and {@code method} attributes (read from the tag fields, as the tag has no getter for them).
 * The trace context is added as {@code <cfhttpparam type="header">} entries on the tag itself, which Lucee then sends
 * with the request. The tag is a Lucee core class, hence the reflective {@link LuceeHttpHeaderSetter}.
 * The status code is read from the result struct ({@code result} attribute, {@code cfhttp} by default) once done.
 * </p>
 */
public class LuceeHttpInstrumentation extends LuceeBaseInstrumentation {

    private static final Logger logger = LoggerFactory.getLogger(LuceeHttpInstrumentation.class);
    // lucee.runtime.tag.Http#doEndTag
    @Override
    public ElementMatcher<? super TypeDescription> getTypeMatcher() {
        return named("lucee.runtime.tag.Http").
            and(hasSuperType(named("lucee.runtime.ext.tag.BodyTagImpl")));
    }

    @Override
    public ElementMatcher<? super MethodDescription> getMethodMatcher() {
        return named("doEndTag");
    }

    @Override
    public Collection<String> getInstrumentationGroupNames() {
        return Arrays.asList("lucee", "http-client", "lucee-cfhttp");
    }

    @Override
    public String getAdviceClassName() {
        return "co.elastic.apm.agent.lucee.LuceeHttpInstrumentation$CfHTTPAdvice";
    }
    public static class CfHTTPAdvice {

        @Advice.OnMethodEnter(suppress = Throwable.class, inline = false)
        public static Object onBeforeExecute(
                @Advice.FieldValue(value="method") short methodId,
                @Advice.FieldValue(value="url") @Nullable String objurl,
                @Advice.FieldValue(value="params") @Nullable ArrayList<?> params,
                @Advice.This Object httpTag) {

            if (tracer == null || tracer.getActive() == null) {
                return null;
            }

            
            // Use Lucee converter as url without protocol are accepted
            if (objurl == null || objurl.trim().isEmpty()) {
                // nothing to report: a span for "http://null" would be misleading
                return null;
            }
            URL url = null;
            Object span = null;
            try {
                url = new URL(objurl);
            } catch (MalformedURLException e) {
                try {
                    url = new URL("http://" + objurl);
                } catch (MalformedURLException second) {
                    // reported below without destination
                }
            }
            if (url != null) {
                span = HttpClientHelper.startHttpClientSpan(
                    tracer.currentContext(), getMethodName(methodId), url.toString(), url.getProtocol(), url.getHost(), url.getPort());
            } else {
                // unparseable url: no destination to report
                span = HttpClientHelper.startHttpClientSpan(tracer.currentContext(), getMethodName(methodId), objurl, null, null, -1);
            }
            if (span != null) {
                ((Span<?>)span).activate();
                if (params != null) {
                    try {
                        TextHeaderSetter<Object> headerSetter = new LuceeHttpHeaderSetter();
                        tracer.currentContext().propagateContext(httpTag, headerSetter, null);
                    } catch (Throwable e) {
                        // the span is active: failing here would skip the exit advice and leave it active forever
                        logger.debug("Failed to add the trace headers to the cfhttp tag, the trace stops at this request", e);
                    }
                }
            }
            return span;
        }

        @Advice.OnMethodExit(suppress = Throwable.class, onThrowable = Throwable.class, inline = false)
        public static void onAfterExecute(@Advice.Enter @Nullable Object span,
                                          @Advice.Thrown @Nullable Throwable t,
                                          @Advice.FieldValue(value="result") @Nullable String result,
                                          @Advice.FieldValue(value="pageContext") @Nullable PageContext pageContext) {
            if (span != null) {
                Struct resultStruct = null;
                try {
                    resultStruct = (Struct)pageContext.getVariable(result);
                } catch (Throwable e) {}
                try {
                    if (resultStruct != null) {
                        try {
                        double statusCode = ((Number) ((java.util.Map<?, ?>) resultStruct).get("status_code")).doubleValue();
                            if (span instanceof Span) {
                                ((Span<?>) span).getContext().getHttp().withStatusCode((int)statusCode);
                            }
                        } catch (Throwable e) {
                            logger.debug("Failed to read the status code of the cfhttp result", e);
                        }
                    }
                    LuceeErrors.markFailed((Span<?>) span, t);
                } finally {
                    ((Span<?>)span).deactivate().end();
                }
            }
        }

        public static String getMethodName(short methodId) {
	        switch (methodId) {
                case 0: /* METHOD_GET */
                    return "GET";

                case 1: /* METHOD_POST */
                    return "POST";

                case 2: /* METHOD_HEAD */
                    return "HEAD";

                case 3: /* METHOD_PUT */
                    return "PUT";

                case 4: /* METHOD_DELETE */
                    return "DELETE";

                case 5: /* METHOD_OPTIONS */
                    return "OPTIONS";

                case 6: /* METHOD_TRACE */
                    return "TRACE";

                case 7: /* METHOD_PATCH */
                    return "PATCH";
            }
            return "UNKNOWN";
        }
    }
}
