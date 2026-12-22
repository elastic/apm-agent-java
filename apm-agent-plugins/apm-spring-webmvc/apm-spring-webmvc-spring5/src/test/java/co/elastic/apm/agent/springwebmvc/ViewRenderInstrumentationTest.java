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
package co.elastic.apm.agent.springwebmvc;

import co.elastic.apm.agent.AbstractInstrumentationTest;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.View;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.util.Collections;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ViewRenderInstrumentationTest extends AbstractInstrumentationTest {

    @Test
    void testViewWithStaticRenderOverload() throws Exception {
        startTestRootTransaction();
        try {
            new StaticRenderOverloadView().render(Collections.emptyMap(), new MockHttpServletRequest(), new MockHttpServletResponse());
            StaticRenderOverloadView.render(Collections.emptyMap(), new MockHttpServletRequest(), new MockHttpServletResponse(), "name");
        } finally {
            tracer.currentTransaction().deactivate().end();
        }

        // only the instance method is instrumented
        assertThat(reporter.getSpans()).hasSize(1);
        assertThat(reporter.getFirstSpan().getNameAsString()).isEqualTo("View#render");
    }

    /**
     * Has the same method shape as EasyPOI's {@code PoiBaseView}
     */
    public static class StaticRenderOverloadView implements View {

        @Override
        public void render(Map<String, ?> model, HttpServletRequest request, HttpServletResponse response) {
        }

        public static void render(Map<String, ?> model, HttpServletRequest request, HttpServletResponse response, String viewName) {
        }
    }
}
