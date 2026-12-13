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

import co.elastic.apm.agent.impl.transaction.SpanImpl;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

class LuceeSpreadsheetInstrumentationTest extends LuceeInstrumentationTestBase {

    private SpanImpl write(Workbook workbook) throws Exception {
        workbook.createSheet("data").createRow(0).createCell(0).setCellValue("hello");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        workbook.write(out);
        workbook.close();
        assertThat(out.size()).isPositive();
        return singleSpan();
    }

    @Test
    void xls() throws Exception {
        SpanImpl span = write(new HSSFWorkbook());
        assertThat(span.getNameAsString()).isEqualTo("Write HSSFWorkbook");
        assertThat(span.getType()).isEqualTo("app");
        assertThat(span.getAction()).isEqualTo("spreadsheet-write");
    }

    @Test
    void xlsxWriteIsInheritedFromThePoiXmlDocument() throws Exception {
        assertThat(write(new XSSFWorkbook()).getNameAsString()).isEqualTo("Write XSSFWorkbook");
    }

    @Test
    void streamingXlsxIsASingleSpanAlthoughItWritesThroughTheXlsxOne() throws Exception {
        assertThat(write(new SXSSFWorkbook()).getNameAsString()).isEqualTo("Write SXSSFWorkbook");
    }
}
