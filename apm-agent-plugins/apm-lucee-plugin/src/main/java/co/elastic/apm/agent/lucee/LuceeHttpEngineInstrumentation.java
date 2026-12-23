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
// lucee.commons.net.http.httpclient.HTTPEngine4Impl#_invoke
/*-
 * #%L
 * Elastic APM Java agent
 * %%
 * Copyright (C) 2018 - 2020 Elastic and contributors
 * %%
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
 * #L%
 */
package co.elastic.apm.agent.lucee;

import co.elastic.apm.agent.sdk.logging.Logger;
import co.elastic.apm.agent.sdk.logging.LoggerFactory;
import co.elastic.apm.agent.tracer.AbstractSpan;
import co.elastic.apm.agent.tracer.Span;
import co.elastic.apm.agent.tracer.dispatch.TextHeaderSetter;
import co.elastic.apm.agent.httpclient.HttpClientHelper;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.matcher.ElementMatcher;

import javax.annotation.Nullable;

import static net.bytebuddy.matcher.ElementMatchers.hasSuperType;
import static net.bytebuddy.matcher.ElementMatchers.named;
import static net.bytebuddy.matcher.ElementMatchers.takesArgument;

import java.util.Collection;
import java.util.Arrays;
import java.net.URL;
import org.apache.http.client.methods.HttpUriRequest;
import lucee.commons.net.http.HTTPResponse;
/**
 * Instruments the HTTP helper used by Lucee itself, as opposed to {@code <cfhttp>} (see {@link LuceeHttpInstrumentation}):
 * {@code http://} resources ({@code fileRead}, {@code fileExists}... on a URL), extension and Maven downloads...
 * They all end up in a single private static method that receives the {@code URL} and an Apache HttpClient 4
 * {@code HttpUriRequest}, so the span is an exit span for that call and the trace context is set as headers of the request.
 * <p>
 * Lucee moves this method around: {@code HTTPEngine4Impl._invoke} up to 5.x, {@code HTTPEngine4Impl.invoke} from 6.2
 * and {@code HTTPEngineBasic.invoke} (parent of {@code HTTPEngine}) from 8.0. Only one of them exists in a given
 * release, so a call is never reported twice. If it moves again the span silently disappears,
 * {@code LuceeVersionMatrixTest} is there to notice.
 * </p>
 */
public class LuceeHttpEngineInstrumentation extends LuceeBaseInstrumentation {

    private static final Logger logger = LoggerFactory.getLogger(LuceeHttpEngineInstrumentation.class);

    @Override
    public ElementMatcher<? super TypeDescription> getTypeMatcher() {
        // <= 7.x: HTTPEngine4Impl, 8.0+: HTTPEngineBasic (the parent of HTTPEngine)
        return named("lucee.commons.net.http.httpclient.HTTPEngine4Impl")
            .or(named("lucee.commons.net.http.HTTPEngineBasic"));
    }

    @Override
    public ElementMatcher<? super MethodDescription> getMethodMatcher() {
        // _invoke(URL, HttpUriRequest, ...) in 5.x, renamed invoke(...) from 6.2
        return named("_invoke").or(named("invoke"))
            .and(takesArgument(0, URL.class))
            .and(takesArgument(1, hasSuperType(named("org.apache.http.client.methods.HttpUriRequest"))));
    }

    @Override
    public Collection<String> getInstrumentationGroupNames() {
        return Arrays.asList("lucee", "http-client", "lucee-cfhttp");
    }

    @Override
    public String getAdviceClassName() {
        return "co.elastic.apm.agent.lucee.LuceeHttpEngineInstrumentation$CfHTTPEngineAdvice";
    }
    public static class CfHTTPEngineAdvice {

        @Advice.OnMethodEnter(suppress = Throwable.class, inline = false)
        public static @Nullable Object onBeforeExecute(
                @Advice.Argument(value=0) @Nullable URL url,
                @Advice.Argument(value=1) @Nullable HttpUriRequest request) {

            if (tracer == null || tracer.getActive() == null) {
                return null;
            }

            
            String method = (request != null) ? request.getMethod() : "UNKNOWN";
            Object span;
            if (url != null) {
                span = HttpClientHelper.startHttpClientSpan(
                    tracer.currentContext(), method, url.toString(), url.getProtocol(), url.getHost(), url.getPort());
            } else {
                span = HttpClientHelper.startHttpClientSpan(tracer.currentContext(), method, null, null, null, -1);
            }
            if (span != null) {
                ((Span<?>)span).activate();
                if (request != null) {
                    try {
                        TextHeaderSetter<HttpUriRequest> headerSetter = new LuceeHttpEngineHeaderSetter();
                        tracer.currentContext().propagateContext(request, headerSetter, null);
                    } catch (Throwable e) {
                        logger.debug("Failed to add the trace headers to the HTTP request, the trace stops at this request", e);
                    }
                }
            }
            return span;
        }

        @Advice.OnMethodExit(suppress = Throwable.class, onThrowable = Throwable.class, inline = false)
        public static void onAfterExecute(@Advice.Return @Nullable HTTPResponse response,
                                          @Advice.Enter @Nullable Object span,
                                          @Advice.Thrown @Nullable Throwable t) {
            if (span != null) {
                try {
                    ((Span<?>)span).captureException(t);
                    // no response when the call failed
                    if (response != null) {
                        ((Span<?>) span).getContext().getHttp().withStatusCode(response.getStatusCode());
                    }
                } finally {
                    ((Span<?>)span).deactivate().end();
                }
            }
        }
    }
}
