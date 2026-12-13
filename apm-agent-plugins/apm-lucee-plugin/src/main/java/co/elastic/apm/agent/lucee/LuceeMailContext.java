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
import co.elastic.apm.agent.tracer.dispatch.AbstractHeaderGetter;
import co.elastic.apm.agent.tracer.dispatch.TextHeaderGetter;
import co.elastic.apm.agent.tracer.dispatch.TextHeaderSetter;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Links the two halves of a mail: the {@code <cfmail>} that queues it (in the request) and the spooler attempts that
 * send it (on another thread, later). The spooler writes the task to disk and reads it back, so the objects of the two
 * sides are not the same: they are matched by the id of the task, which the spooler gives it when it is added. The trace
 * context of the submission is kept under that id, and the spooler transaction continues it.
 * The map is bounded, and a mail restored from the spool after a restart simply has no link.
 */
final class LuceeMailContext {

    private static final Logger logger = LoggerFactory.getLogger(LuceeMailContext.class);

    private static final int MAX_PENDING = 1000;

    static final Map<String, Map<String, String>> SUBMISSIONS = Collections.synchronizedMap(
        new LinkedHashMap<String, Map<String, String>>(64, 0.75f, false) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Map<String, String>> eldest) {
                return size() > MAX_PENDING;
            }
        });

    /**
     * {@code SpoolerTask#getId()}, assigned by the spooler when the task is added.
     */
    @Nullable
    static String taskId(@Nullable Object task) {
        try {
            Object id = task != null ? task.getClass().getMethod("getId").invoke(task) : null;
            return id instanceof String ? (String) id : null;
        } catch (Throwable e) {
            // without the id the delivery can not continue the trace of the submission, a Lucee change is the likely cause
            logger.debug("Failed to read the id of the spooler task {}", task != null ? task.getClass().getName() : null, e);
            return null;
        }
    }

    static boolean isMailTask(@Nullable Object task) {
        return task != null && task.getClass().getName().endsWith(".MailSpoolerTask");
    }

    static final TextHeaderSetter<Map<String, String>> SETTER = new TextHeaderSetter<Map<String, String>>() {
        @Override
        public void setHeader(String headerName, String headerValue, Map<String, String> headers) {
            headers.put(headerName, headerValue);
        }
    };

    static final TextHeaderGetter<Map<String, String>> GETTER = new MapGetter();

    private static final class MapGetter extends AbstractHeaderGetter<String, Map<String, String>>
        implements TextHeaderGetter<Map<String, String>> {
        @Nullable
        @Override
        public String getFirstHeader(String headerName, Map<String, String> headers) {
            return headers.get(headerName);
        }
    }

    /**
     * Host and port the mail is sent to. The {@code server} and {@code port} of the tag are fields of the client and replace
     * the servers of the configuration ({@code Server[]}: {@code getHostName()} and {@code getPort()}) when the mail is sent.
     * The credentials are never read. {@code null} when it can't be told.
     */
    @Nullable
    static Object[] destination(@Nullable Object client, @Nullable Object servers) {
        try {
            Object hosts = client != null ? field(client, "host") : null;
            if (hosts instanceof String[] && ((String[]) hosts).length > 0) {
                Object port = field(client, "port");
                int number = port instanceof Number && ((Number) port).intValue() > 0 ? ((Number) port).intValue() : 25;
                return new Object[]{((String[]) hosts)[0], number};
            }
            if (servers instanceof Object[] && ((Object[]) servers).length > 0) {
                Object server = ((Object[]) servers)[0];
                Object host = server.getClass().getMethod("getHostName").invoke(server);
                Object port = server.getClass().getMethod("getPort").invoke(server);
                if (host instanceof String && port instanceof Number) {
                    return new Object[]{host, ((Number) port).intValue()};
                }
            }
        } catch (Throwable e) {
            // the destination is optional, without it the span only has no address, a Lucee change is the likely cause
            logger.debug("Failed to read the SMTP destination of {}", client != null ? client.getClass().getName() : null, e);
        }
        return null;
    }

    private static Object field(Object target, String name) throws Exception {
        java.lang.reflect.Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private LuceeMailContext() {
    }
}
