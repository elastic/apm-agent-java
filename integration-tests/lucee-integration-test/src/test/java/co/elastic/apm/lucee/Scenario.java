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
package co.elastic.apm.lucee;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;

/**
 * What the mock APM server received for one request to the Lucee server: the transaction, and the spans and errors of it.
 */
class Scenario {

    final int status;
    final String body;
    final JsonNode transaction;
    final List<JsonNode> events;
    final List<JsonNode> spans = new ArrayList<>();
    final List<JsonNode> errors = new ArrayList<>();

    Scenario(int status, String body, JsonNode transaction, List<JsonNode> events) {
        this.status = status;
        this.body = body;
        this.transaction = transaction;
        this.events = events;
        if (transaction != null) {
            spans.addAll(spansOf(events, transaction.get("id").asText()));
            errors.addAll(errorsOf(events, transaction.get("id").asText()));
        }
    }

    static List<JsonNode> spansOf(List<JsonNode> events, String transactionId) {
        List<JsonNode> spans = new ArrayList<>();
        for (JsonNode event : events) {
            if (event.has("span") && transactionId.equals(event.get("span").path("transaction_id").asText())) {
                spans.add(normalize(event.get("span")));
            }
        }
        return spans;
    }

    static List<JsonNode> errorsOf(List<JsonNode> events, String transactionId) {
        List<JsonNode> errors = new ArrayList<>();
        for (JsonNode event : events) {
            if (event.has("error") && transactionId.equals(event.get("error").path("transaction_id").asText())) {
                errors.add(event.get("error"));
            }
        }
        return errors;
    }

    /** The agent sends the type as one string, "type.subtype.action", unless the subtype and the action are given apart. */
    private static JsonNode normalize(JsonNode span) {
        if (!span.has("subtype") && !span.has("action") && span.path("type").asText().contains(".")) {
            String[] parts = span.get("type").asText().split("\\.", 3);
            com.fasterxml.jackson.databind.node.ObjectNode copy = span.deepCopy();
            copy.put("type", parts[0]);
            copy.put("subtype", parts[1]);
            if (parts.length > 2) {
                copy.put("action", parts[2]);
            }
            return copy;
        }
        return span;
    }

    List<JsonNode> spans(String type, String subtype, String action) {
        List<JsonNode> found = new ArrayList<>();
        for (JsonNode span : spans) {
            if ((type == null || type.equals(span.path("type").asText()))
                && (subtype == null || subtype.equals(span.path("subtype").asText()))
                && (action == null || action.equals(span.path("action").asText()))) {
                found.add(span);
            }
        }
        return found;
    }

    List<JsonNode> spansWithAction(String action) {
        return spans(null, null, action);
    }

    List<JsonNode> spansNamed(String namePart) {
        List<JsonNode> found = new ArrayList<>();
        for (JsonNode span : spans) {
            if (span.path("name").asText().contains(namePart)) {
                found.add(span);
            }
        }
        return found;
    }

    List<String> errorMessages() {
        List<String> messages = new ArrayList<>();
        for (JsonNode error : errors) {
            messages.add(error.path("exception").path("message").asText());
        }
        return messages;
    }

    String dump() {
        return events.toString();
    }

    @Override
    public String toString() {
        return "status " + status + ", spans " + spans + ", errors " + errorMessages();
    }
}
