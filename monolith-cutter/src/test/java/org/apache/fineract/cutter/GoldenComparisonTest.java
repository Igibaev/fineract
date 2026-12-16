/**
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership. The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.fineract.cutter;

import static org.apache.fineract.cutter.FixtureTest.COMMIT;
import static org.apache.fineract.cutter.FixtureTest.PIECE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.fineract.cutter.GoldenComparison.Result;
import org.apache.fineract.cutter.GoldenComparison.Status;
import org.junit.jupiter.api.Test;

class GoldenComparisonTest {

    @Test
    void eachFactGetsStatusByMatchingRules() throws IOException {
        CodeMap map = MapBuilder.build(FixtureTest.fixture(), PIECE, COMMIT);
        List<Result> results = new GoldenComparison(map).compare(FixtureTest.resource("/fixture-golden.json"));
        Map<String, Status> actual = new LinkedHashMap<>();
        results.forEach(r -> actual.put(r.id(), r.status()));

        Map<String, Status> expected = new LinkedHashMap<>();
        expected.put("D-001", Status.FOUND); // @Table(name = "m_demo_loan") на Loan
        expected.put("D-002", Status.MISSING); // Loan отображён не на m_demo_client
        expected.put("D-003", Status.FOUND); // UPDATE в строке LoanSqlJob, ожидается suspected
        expected.put("D-004", Status.UNSUPPORTED); // вид факта сверке неизвестен
        expected.put("D-005", Status.FOUND); // многострочная project(':ext:ops')
        expected.put("D-006", Status.FOUND); // createTable m_demo_loan
        expected.put("D-007", Status.MISSING); // m_demo_client — не таблица куска, узла нет
        expected.put("D-008", Status.FOUND); // @Path("/v1/loans")
        expected.put("D-009", Status.FOUND); // константа и статический импорт вне куска
        expected.put("D-010", Status.FOUND); // вызов на переменной типа построителя
        expected.put("D-011", Status.MISSING); // команда чужой сущности CLIENT в карту не попадает
        expected.put("D-012", Status.FOUND); // зависимость извне куска на класс куска
        expected.put("D-013", Status.FOUND); // полное имя класса совпадает
        expected.put("D-014", Status.MISSING); // простое имя то же, пакет другой: по полному имени не совпадает
        assertEquals(expected, actual);
    }

    @Test
    void reportNamesEveryNonFoundFact() throws IOException {
        CodeMap map = MapBuilder.build(FixtureTest.fixture(), PIECE, COMMIT);
        List<Result> results = new GoldenComparison(map).compare(FixtureTest.resource("/fixture-golden.json"));
        String report = GoldenComparison.report(results, map, COMMIT);
        String discrepancies = report.substring(report.indexOf("## Расхождения"), report.indexOf("## Проблемы разбора"));
        for (String id : List.of("D-002", "D-004", "D-007", "D-011", "D-014")) {
            assertTrue(discrepancies.contains("| " + id + " |"), id);
        }
        assertTrue(!discrepancies.contains("| D-001 |"));
        assertTrue(report.contains(COMMIT));
    }

    @Test
    void goldenForAnotherPieceIsRejected() throws IOException {
        CodeMap map = MapBuilder.build(FixtureTest.fixture(), "demo.other", COMMIT);
        assertThrows(IllegalArgumentException.class, () -> new GoldenComparison(map).compare(FixtureTest.resource("/fixture-golden.json")));
    }
}
