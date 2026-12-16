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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** replay-diff на учебных снимках: ожидания выписаны вручную по брифу среза 7 (T7.3). */
class ReplayDiffTest {

    private static final String LOAN = "id,principal,created_on_utc\n1,100.00,2026-12-16 10:00:00\n2,\"2,50\",2026-12-16 10:00:01\n";

    @TempDir
    Path tmp;

    private Path dir(String name, String loan, String journal) throws IOException {
        Path db = Files.createDirectories(tmp.resolve(name).resolve("db"));
        Files.writeString(db.resolve("m_loan.csv"), loan, StandardCharsets.UTF_8);
        Files.writeString(db.resolve("acc_gl_journal_entry.csv"), journal, StandardCharsets.UTF_8);
        return tmp.resolve(name);
    }

    private Path normalize() throws IOException {
        Path file = tmp.resolve("normalize.yaml");
        Files.writeString(file, """
                ignore_columns:
                  m_loan:
                    - column: created_on_utc
                      reason: время создания строки, разное в каждом прогоне
                """, StandardCharsets.UTF_8);
        return file;
    }

    private static final String JOURNAL = "id,amount\n10,100.00\n11,2.50\n";

    @Test
    void identicalSnapshotsPass() throws IOException {
        Path record = dir("record", LOAN, JOURNAL);
        Path replay = dir("replay", LOAN, "id,amount\n11,2.50\n10,100.00\n");
        Path out = tmp.resolve("out");
        ReplayDiff.Result result = ReplayDiff.run(record, replay, null, out);
        assertEquals("PASS", result.status());
        assertEquals(List.of("2 из 2 таблиц совпали, расхождения: нет"), Files.readAllLines(out.resolve("diff.md")).subList(0, 1));
        assertTrue(Files.readString(out.resolve("diff.json")).contains("\"status\" : \"PASS\""));
    }

    @Test
    void changedCellFailsNamingTableRowAndColumn() throws IOException {
        Path record = dir("record", LOAN, JOURNAL);
        Path replay = dir("replay", LOAN, "id,amount\n10,100.00\n11,2.51\n");
        Path out = tmp.resolve("out");
        ReplayDiff.Result result = ReplayDiff.run(record, replay, normalize(), out);
        assertEquals("FAIL", result.status());
        ReplayDiff.TableResult journal = result.tables().get(0);
        assertEquals("acc_gl_journal_entry", journal.table());
        assertEquals(List.of(new ReplayDiff.Difference("cell", "acc_gl_journal_entry", "11", "amount", "2.50", "2.51")), journal.shown());
        String md = Files.readString(out.resolve("diff.md"));
        assertTrue(md.startsWith("1 из 2 таблиц совпали, расхождения: acc_gl_journal_entry\n"), md);
        assertTrue(md.contains("| cell | acc_gl_journal_entry | 11 | amount | 2.50 | 2.51 |"), md);
    }

    @Test
    void ignoredColumnPassesButOtherwiseFails() throws IOException {
        Path record = dir("record", LOAN, JOURNAL);
        Path replay = dir("replay", LOAN.replace("10:00:01", "11:59:59"), JOURNAL);
        assertEquals("PASS", ReplayDiff.compare(record, replay, normalize()).status());
        ReplayDiff.Result raw = ReplayDiff.compare(record, replay, null);
        assertEquals("FAIL", raw.status());
        assertEquals(List.of(new ReplayDiff.Difference("cell", "m_loan", "2", "created_on_utc", "2026-12-16 10:00:01", "2026-12-16 11:59:59")),
                raw.tables().get(1).shown());
    }

    @Test
    void missingAndExtraRowsFail() throws IOException {
        Path record = dir("record", LOAN, JOURNAL);
        Path replay = dir("replay", "id,principal,created_on_utc\n1,100.00,x\n3,7.00,y\n", JOURNAL);
        ReplayDiff.Result result = ReplayDiff.compare(record, replay, normalize());
        assertEquals("FAIL", result.status());
        assertEquals(List.of(new ReplayDiff.Difference("missing_row", "m_loan", "2", "", "2,2,50", ""),
                new ReplayDiff.Difference("extra_row", "m_loan", "3", "", "", "3,7.00")), result.tables().get(1).shown());
    }

    @Test
    void missingTableInReplayFails() throws IOException {
        Path record = dir("record", LOAN, JOURNAL);
        Path replay = dir("replay", LOAN, JOURNAL);
        Files.delete(replay.resolve("db").resolve("acc_gl_journal_entry.csv"));
        ReplayDiff.Result result = ReplayDiff.compare(record, replay, normalize());
        assertEquals("FAIL", result.status());
        assertEquals("missing_table", result.tables().get(0).shown().get(0).kind());
    }

    @Test
    void responsesAreComparedInOrderAsJson() throws IOException {
        Path record = dir("record", LOAN, JOURNAL);
        Path replay = dir("replay", LOAN, JOURNAL);
        Files.writeString(record.resolve("responses.jsonl"), "{\"status\":200,\"body\":{\"a\":1}}\n{\"status\":200}\n");
        Files.writeString(replay.resolve("responses.jsonl"), "{\"body\":{\"a\":1},\"status\":200}\n{\"status\":500}\n");
        ReplayDiff.Result result = ReplayDiff.compare(record, replay, normalize());
        assertEquals("FAIL", result.status());
        assertEquals(2, result.responsesTotal());
        assertEquals(1, result.responsesMatched());
        assertEquals("2", result.responseDifferences().get(0).row());
    }

    @Test
    void missingDirectoryIsInvalid() throws IOException {
        Path record = dir("record", LOAN, JOURNAL);
        Path out = tmp.resolve("out");
        ReplayDiff.Result result = ReplayDiff.run(record, tmp.resolve("nope"), normalize(), out);
        assertEquals("INVALID", result.status());
        assertTrue(Files.readString(out.resolve("diff.md")).startsWith("0 из 0 таблиц совпали, расхождения: сравнение невозможно — нет папки "));
    }

    @Test
    void normalizationWithoutReasonIsInvalid() throws IOException {
        Path record = dir("record", LOAN, JOURNAL);
        Path file = tmp.resolve("bad.yaml");
        Files.writeString(file, "ignore_columns:\n  m_loan:\n    - column: created_on_utc\n");
        assertEquals("INVALID", ReplayDiff.compare(record, record, file).status());
    }

    private Path surrogateNormalize() throws IOException {
        Path file = tmp.resolve("normalize-surrogate.yaml");
        Files.writeString(file, """
                ignore_columns:
                  "*":
                    - column: id
                      reason: суррогатный ключ, порядок выдачи между прогонами не гарантирован
                    - column: "*_id"
                      reason: ссылки на суррогатные ключи
                """, StandardCharsets.UTF_8);
        return file;
    }

    private static final String SCHEDULE = "id,loan_id,installment,principal_amount\n1,7,1,10.00\n2,7,2,20.00\n3,8,1,5.00\n";

    @Test
    void sameRowsUnderOtherSurrogateIdsPassWhenIdsAreNormalized() throws IOException {
        Path record = dir("record", SCHEDULE, JOURNAL);
        Path replay = dir("replay", "id,loan_id,installment,principal_amount\n1,9,1,5.00\n2,8,2,20.00\n3,8,1,10.00\n", JOURNAL);
        assertEquals("FAIL", ReplayDiff.compare(record, replay, null).status());
        assertEquals("PASS", ReplayDiff.compare(record, replay, surrogateNormalize()).status());
    }

    @Test
    void changedValueStillFailsWithoutKeyAndIsReportedUnderStar() throws IOException {
        Path record = dir("record", SCHEDULE, JOURNAL);
        Path replay = dir("replay", SCHEDULE.replace("20.00", "21.00"), JOURNAL);
        ReplayDiff.Result result = ReplayDiff.compare(record, replay, surrogateNormalize());
        assertEquals("FAIL", result.status());
        assertEquals(List.of(new ReplayDiff.Difference("missing_row", "m_loan", "*", "", "2,20.00", ""),
                new ReplayDiff.Difference("extra_row", "m_loan", "*", "", "", "2,21.00")), result.tables().get(1).shown());
    }

    @Test
    void jsonColumnIsComparedIgnoringKeyOrder() throws IOException {
        String record = "id,json_model\n1,\"{\"\"b\"\":1,\"\"a\"\":{\"\"y\"\":2,\"\"x\"\":1.10}}\"\n";
        String sameOtherOrder = "id,json_model\n1,\"{\"\"a\"\":{\"\"x\"\":1.10,\"\"y\"\":2},\"\"b\"\":1}\"\n";
        String changed = "id,json_model\n1,\"{\"\"a\"\":{\"\"x\"\":1.11,\"\"y\"\":2},\"\"b\"\":1}\"\n";
        Path file = tmp.resolve("normalize-json.yaml");
        Files.writeString(file, """
                json_columns:
                  m_loan:
                    - column: json_model
                      reason: модель сериализована из HashMap, порядок ключей не гарантирован
                """, StandardCharsets.UTF_8);
        assertEquals("FAIL", ReplayDiff.compare(dir("record", record, JOURNAL), dir("replay", sameOtherOrder, JOURNAL), null).status());
        assertEquals("PASS", ReplayDiff.compare(tmp.resolve("record"), tmp.resolve("replay"), file).status());
        Files.writeString(tmp.resolve("replay").resolve("db").resolve("m_loan.csv"), changed, StandardCharsets.UTF_8);
        assertEquals("FAIL", ReplayDiff.compare(tmp.resolve("record"), tmp.resolve("replay"), file).status());
    }
}
