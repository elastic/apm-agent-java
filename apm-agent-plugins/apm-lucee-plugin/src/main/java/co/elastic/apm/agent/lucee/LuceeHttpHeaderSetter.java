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

import co.elastic.apm.agent.tracer.dispatch.TextHeaderSetter;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

/**
 * Adds a header to a {@code cfhttp} tag by creating a {@code cfhttpparam} of type header.
 * <p>
 * {@code lucee.runtime.tag.Http} and {@code HttpParamBean} are part of the Lucee core, which is not available at
 * compile time (it is only shipped inside the Lucee jar, as an OSGi bundle) and whose class loader differs from
 * the one of the loader API, so they are accessed reflectively using the class loader of the tag.
 * </p>
 */
public class LuceeHttpHeaderSetter implements TextHeaderSetter<Object> {

    private static final int PARAM_TYPE_HEADER = 4;

    @Override
    public void setHeader(String headerName, String headerValue, Object httpTag) {
        try {
            ClassLoader cl = httpTag.getClass().getClassLoader();
            Class<?> beanClass = Class.forName("lucee.runtime.tag.HttpParamBean", true, cl);
            Constructor<?> constructor = beanClass.getConstructor();
            Object param = constructor.newInstance();
            beanClass.getMethod("setType", int.class).invoke(param, PARAM_TYPE_HEADER);
            beanClass.getMethod("setName", String.class).invoke(param, headerName);
            beanClass.getMethod("setValue", Object.class).invoke(param, headerValue);
            Method setParam = httpTag.getClass().getMethod("setParam", beanClass);
            setParam.invoke(httpTag, param);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to add header " + headerName + " to the cfhttp tag", e);
        }
    }
}
