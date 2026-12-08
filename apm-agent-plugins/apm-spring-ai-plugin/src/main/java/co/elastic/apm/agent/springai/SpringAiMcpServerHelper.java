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

import co.elastic.apm.agent.tracer.GlobalTracer;
import co.elastic.apm.agent.tracer.Outcome;
import co.elastic.apm.agent.tracer.TraceState;
import co.elastic.apm.agent.tracer.Tracer;
import co.elastic.apm.agent.tracer.Transaction;
import co.elastic.apm.agent.tracer.configuration.CoreConfiguration;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.server.McpStatelessServerFeatures;
import io.modelcontextprotocol.spec.McpSchema;
import org.springframework.ai.util.JsonHelper;
import reactor.core.publisher.Mono;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

final class SpringAiMcpServerHelper {

    private static final Tracer tracer = GlobalTracer.get();
    private static final SpringAiConfiguration config = tracer.getConfig(SpringAiConfiguration.class);
    private static final CoreConfiguration coreConfig = tracer.getConfig(CoreConfiguration.class);
    private static final JsonHelper jsonHelper = new JsonHelper();

    private SpringAiMcpServerHelper() {
    }

    @Nullable
    static Transaction<?> startTransaction(McpSchema.CallToolRequest request,
                                           @Nullable ClassLoader initiatingClassLoader) {
        Map<String, Object> metadata = request.meta();
        Transaction<?> transaction = tracer.startChildTransaction(
            metadata == null ? Collections.emptyMap() : metadata,
            McpMetaHeaderAccessor.INSTANCE,
            initiatingClassLoader);
        if (transaction == null) {
            return null;
        }

        String toolName = request.name();
        transaction.withName("tools/call " + toolName)
            .withType(Transaction.TYPE_REQUEST)
            .withOtelAttribute("mcp.method.name", "tools/call")
            .withOtelAttribute("gen_ai.operation.name", "execute_tool")
            .withOtelAttribute("gen_ai.tool.name", toolName);
        captureContent(transaction, "gen_ai.tool.call.arguments", request.arguments());
        return transaction;
    }

    static McpServerFeatures.SyncToolSpecification wrapSyncToolSpecification(
        McpServerFeatures.SyncToolSpecification specification,
        @Nullable ClassLoader initiatingClassLoader) {
        return new McpServerFeatures.SyncToolSpecification(specification.tool(), (exchange, request) -> {
            Transaction<?> transaction = startAndActivateTransaction(request, initiatingClassLoader);
            if (transaction == null) {
                return specification.callHandler().apply(exchange, request);
            }
            try {
                McpSchema.CallToolResult result = specification.callHandler().apply(exchange, request);
                endTransactionSafely(transaction, result, null);
                return result;
            } catch (RuntimeException | Error failure) {
                endTransactionSafely(transaction, null, failure);
                throw failure;
            }
        });
    }

    static McpStatelessServerFeatures.SyncToolSpecification wrapStatelessSyncToolSpecification(
        McpStatelessServerFeatures.SyncToolSpecification specification,
        @Nullable ClassLoader initiatingClassLoader) {
        return new McpStatelessServerFeatures.SyncToolSpecification(specification.tool(), (transportContext, request) -> {
            Transaction<?> transaction = startAndActivateTransaction(request, initiatingClassLoader);
            if (transaction == null) {
                return specification.callHandler().apply(transportContext, request);
            }
            try {
                McpSchema.CallToolResult result = specification.callHandler().apply(transportContext, request);
                endTransactionSafely(transaction, result, null);
                return result;
            } catch (RuntimeException | Error failure) {
                endTransactionSafely(transaction, null, failure);
                throw failure;
            }
        });
    }

    @Nullable
    private static Transaction<?> startAndActivateTransaction(
        McpSchema.CallToolRequest request, @Nullable ClassLoader initiatingClassLoader) {
        Transaction<?> transaction = null;
        try {
            transaction = startTransaction(request, initiatingClassLoader);
            return transaction == null ? null : transaction.activate();
        } catch (Throwable ignored) {
            if (transaction != null) {
                try {
                    transaction.end();
                } catch (Throwable suppressed) {
                    // Instrumentation must not affect application behavior.
                }
            }
            return null;
        }
    }

    private static void endTransactionSafely(Transaction<?> transaction,
                                             @Nullable McpSchema.CallToolResult result,
                                             @Nullable Throwable thrown) {
        try {
            endTransaction(transaction, result, thrown);
        } catch (Throwable ignored) {
            // Instrumentation must not affect application behavior.
        }
    }

    @SuppressWarnings("unchecked")
    static Mono<?> wrapAsyncResult(final McpSchema.CallToolRequest request, final Mono<?> source,
                                   @Nullable final ClassLoader initiatingClassLoader) {
        final Mono<McpSchema.CallToolResult> typedSource = (Mono<McpSchema.CallToolResult>) source;
        return Mono.defer(() -> {
            final Transaction<?> transaction = startTransaction(request, initiatingClassLoader);
            if (transaction == null) {
                return typedSource;
            }
            final AtomicBoolean ended = new AtomicBoolean();
            transaction.withSync(false);
            return typedSource
                .doOnSuccess(result -> {
                    if (ended.compareAndSet(false, true)) {
                        endAsyncTransaction(transaction, result, null);
                    }
                })
                .doOnError(failure -> {
                    if (ended.compareAndSet(false, true)) {
                        endAsyncTransaction(transaction, null, failure);
                    }
                })
                .doOnCancel(() -> {
                    if (ended.compareAndSet(false, true)) {
                        endAsyncTransaction(transaction, null, null);
                    }
                })
                .contextWrite(context -> context.put(TraceState.class, transaction));
        });
    }

    static void endTransaction(Transaction<?> transaction,
                               @Nullable McpSchema.CallToolResult result,
                               @Nullable Throwable thrown) {
        if (thrown == null) {
            addResult(transaction, result);
        }
        transaction.captureException(thrown)
            .withOutcome(isFailure(result, thrown) ? Outcome.FAILURE : Outcome.SUCCESS)
            .deactivate()
            .end();
    }

    private static void endAsyncTransaction(Transaction<?> transaction,
                                            @Nullable McpSchema.CallToolResult result,
                                            @Nullable Throwable thrown) {
        if (thrown == null) {
            addResult(transaction, result);
        }
        transaction.captureException(thrown)
            .withOutcome(isFailure(result, thrown) ? Outcome.FAILURE : Outcome.SUCCESS)
            .end();
    }

    private static boolean isFailure(@Nullable McpSchema.CallToolResult result,
                                     @Nullable Throwable thrown) {
        return thrown != null || result != null && Boolean.TRUE.equals(result.isError());
    }

    private static void addResult(Transaction<?> transaction,
                                  @Nullable McpSchema.CallToolResult result) {
        if (result == null) {
            return;
        }
        Object content = result.structuredContent() == null ? result.content() : result.structuredContent();
        captureContent(transaction, "gen_ai.tool.call.result", content);
    }

    private static void captureContent(Transaction<?> transaction, String key,
                                       @Nullable Object content) {
        if (!config.isCaptureSpringAiContent() || content == null) {
            return;
        }
        String value = jsonHelper.toJson(content);
        transaction.withOtelAttribute(key, truncate(value, coreConfig.getLongFieldMaxLength()));
    }

    private static String truncate(String value, int maxCodePoints) {
        if (maxCodePoints < 0 || value.codePointCount(0, value.length()) <= maxCodePoints) {
            return value;
        }
        return value.substring(0, value.offsetByCodePoints(0, maxCodePoints));
    }

}
