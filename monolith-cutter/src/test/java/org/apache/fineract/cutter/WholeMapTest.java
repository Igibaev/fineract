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
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * T3.1 и T3.2 на учебном монолите {@code whole}. Ожидания выписаны руками по исходникам и changelog учебного монолита
 * и по правилам брифа среза 3, а не по выводу построителя.
 */
class WholeMapTest {

    static final String PIECE = "demo.loan";

    static Path whole() {
        return FixtureTest.resource("/whole");
    }

    static CutterConfig config() throws IOException {
        return CutterConfig.read(FixtureTest.resource("/whole-config/cutter.yaml"));
    }

    // --- T3.1: таблицы куска без JPA-сущности ---------------------------------------------------------------

    @Test
    void pieceTablesIncludeTablesWithoutEntity() throws IOException {
        CodeMap map = MapBuilder.build(whole(), PIECE, COMMIT);
        Map<String, String> tables = new TreeMap<>();
        map.nodes().stream().filter(n -> n.kind().equals("table") && n.inPiece()).forEach(n -> tables.put(n.id(), n.attrs().get("owner_rule")));
        // m_demo_loan: @Table на demo.loan.Loan;
        // m_demo_loan_tag: createTable в changelog модуля loan, а в модуле loan только классы куска;
        // m_demo_arrears_aging: создана в общем модуле app, пишет только demo.loan.ArrearsService (Report только читает);
        // m_demo_shared пишут loan и acct, m_demo_journal — сущность acct, m_demo_audit пишет только ops: не куска.
        assertEquals(Map.of("table:m_demo_loan", "entity", "table:m_demo_loan_tag", "changelog_module", "table:m_demo_arrears_aging",
                "sole_writer"), tables);
    }

    @Test
    void foreignStringWriteIntoTableWithoutEntityIsVisible() throws IOException {
        CodeMap map = MapBuilder.build(whole(), PIECE, COMMIT);
        // JournalWriter (кусок acct) пишет "insert into m_demo_loan_tag" строкой SQL
        assertTrue(FixtureTest.edges(map).contains("sql_write class:demo.acct.JournalWriter -> table:m_demo_loan_tag (suspected)"),
                FixtureTest.edges(map).toString());
        assertTrue(FixtureTest.edges(map).contains("sql_write class:demo.loan.ArrearsService -> table:m_demo_arrears_aging (suspected)"));
    }

    @Test
    void seededDefectWithoutChangelogTableIsNotOfPiece(@TempDir Path dir) throws IOException {
        Path copy = FixtureTest.copy(whole(), dir.resolve("whole"));
        Files.delete(copy.resolve("loan/src/main/resources/db/changelog/tenant/parts/loan.xml"));
        CodeMap map = MapBuilder.build(copy, PIECE, COMMIT);
        // без createTable в модуле loan таблица m_demo_loan_tag неизвестна карте: остаётся только правило «пишет только кусок»,
        // но её пишет и acct
        assertFalse(map.nodes().stream().anyMatch(n -> n.id().equals("table:m_demo_loan_tag")));
    }

    // --- T3.2: деление на куски ---------------------------------------------------------------------------

    @Test
    void everyClassIsInExactlyOnePiece() throws IOException {
        CodeMap map = MapBuilder.buildWhole(whole(), config(), COMMIT);
        Map<String, String> pieces = new TreeMap<>();
        map.nodes().stream().filter(n -> n.kind().equals("class")).forEach(n -> {
            assertTrue(n.attrs().containsKey("piece"), n.id());
            pieces.put(n.id().substring("class:".length()), n.attrs().get("piece"));
        });
        Map<String, String> expected = new TreeMap<>();
        expected.put("demo.App", "(root)"); // класс прямо в корневом пакете
        expected.put("demo.infra.CommandType", "infra");
        expected.put("demo.infra.CommandWrapperBuilder", "infra");
        expected.put("demo.loan.ArrearsService", "loan");
        expected.put("demo.loan.CreateLoanHandler", "loan");
        expected.put("demo.loan.Loan", "loan");
        expected.put("demo.loan.LoanResource", "loan");
        expected.put("demo.loan.internal.Calc", "loan"); // граница demo.loan.internal — черновик, не учитывается
        expected.put("demo.acct.Journal", "acct");
        expected.put("demo.acct.JournalWriter", "acct");
        expected.put("demo.acct.PostJournalHandler", "acct");
        expected.put("demo.ops.Report", "ops");
        expected.put("demo.ops.night.NightJob", "ops.night"); // утверждённая граница важнее деления по глубине 1
        expected.put("other.tools.Helper", "~other.tools"); // вне корневого пакета
        // классы, добавленные для расширений карты (T3.3)
        for (String infra : new String[] { "JobName", "Command", "CommandHandler", "CommandDispatcher" }) {
            expected.put("demo.infra." + infra, "infra");
        }
        for (String ops : new String[] { "CleanupTasklet", "LoanReader", "Ticker", "JobConfig", "EventPublisher", "Plugins" }) {
            expected.put("demo.ops." + ops, "ops");
        }
        for (String acct : new String[] { "LedgerClient", "CloseRequest", "CloseCommand", "ReopenCommand", "WriteOffCommand", "CloseHandler", "AccrualMath" }) {
            expected.put("demo.acct." + acct, "acct");
        }
        expected.put("demo.loan.LoanCloser", "loan");
        expected.put("demo.loan.ScheduleMath", "loan");
        assertEquals(expected, pieces);
    }

    @Test
    void otherNodesGetPieceOfTheirOwner() throws IOException {
        CodeMap map = MapBuilder.buildWhole(whole(), config(), COMMIT);
        Map<String, String> pieces = new TreeMap<>();
        map.nodes().stream().filter(n -> !n.kind().equals("class") && !n.kind().equals("module"))
                .forEach(n -> pieces.put(n.id(), n.attrs().getOrDefault("piece", "-")));
        Map<String, String> expected = new TreeMap<>();
        expected.put("table:m_demo_loan", "loan"); // сущность demo.loan.Loan
        expected.put("table:m_demo_journal", "acct"); // сущность demo.acct.Journal
        expected.put("table:m_demo_loan_tag", "loan"); // changelog модуля loan
        expected.put("table:m_demo_arrears_aging", "loan"); // пишет только ArrearsService
        expected.put("table:m_demo_audit", "ops.night"); // пишет только NightJob
        expected.put("table:m_demo_shared", "-"); // пишут loan и acct, создана в общем модуле: владельца нет
        expected.put("rest:POST /loans", "loan"); // обработчик LoanResource
        expected.put("command:LOAN:CREATE", "loan"); // обработчик CreateLoanHandler
        expected.put("command:JOURNAL:POST", "acct"); // обработчик PostJournalHandler
        // T3.3
        expected.put("job_name:CLEANUP", "infra"); // значение перечисления demo.infra.JobName
        expected.put("job_name:TICK", "infra");
        expected.put("external_client:kafka:demo.ops.EventPublisher", "ops"); // кусок класса-владельца
        expected.put("external_client:rest_template:demo.acct.LedgerClient", "acct");
        expected.put("typed_command:demo.acct.CloseCommand", "acct"); // обработчик CloseHandler
        expected.put("typed_command:demo.acct.ReopenCommand", "acct");
        expected.put("typed_command:demo.acct.WriteOffCommand", "acct");
        expected.put("dynamic:bean:journalWriter", "-"); // цель getBean по имени неизвестна
        assertEquals(expected, pieces);
    }

    @Test
    void wholeMapKeepsCrossPieceEdges() throws IOException {
        CodeMap map = MapBuilder.buildWhole(whole(), config(), COMMIT);
        var edges = FixtureTest.edges(map);
        // связи без конца в каком-то одном куске тоже в карте
        assertTrue(edges.contains("depends_on class:demo.acct.JournalWriter -> class:demo.loan.Loan (code)"), edges.toString());
        assertTrue(edges.contains("dispatches_command class:demo.acct.JournalWriter -> command:JOURNAL:POST (code)"));
        assertTrue(edges.contains("sql_write class:demo.ops.night.NightJob -> table:m_demo_audit (suspected)"));
        assertTrue(edges.contains("sql_read class:demo.ops.Report -> table:m_demo_loan (suspected)"));
    }

    @Test
    void realConfigParsesAndSplitsLikeFeatureKey() throws IOException {
        CutterConfig real = CutterConfig.read(Path.of("cutter.yaml"));
        Pieces pieces = new Pieces(real, java.util.List.of("org.apache.fineract.investor.api", "org.apache.fineract.cob.domain",
                "org.apache.fineract.portfolio.loanaccount.domain"));
        // первые два сегмента после org.apache.fineract
        assertEquals("portfolio.loanaccount", pieces.ofPackage("org.apache.fineract.portfolio.loanaccount.domain.transactionprocessor"));
        assertEquals("accounting.journalentry", pieces.ofPackage("org.apache.fineract.accounting.journalentry"));
        assertEquals("cob", pieces.ofPackage("org.apache.fineract.cob"));
        assertEquals(Pieces.ROOT, pieces.ofPackage("org.apache.fineract"));
        assertEquals("~com.acme.fineract", pieces.ofPackage("com.acme.fineract.loan.job"));
        // investor и cob разложены по слоям прямо внутри: кусок — весь пакет первого уровня
        assertEquals("investor", pieces.ofPackage("org.apache.fineract.investor.service.search"));
        assertEquals("cob", pieces.ofPackage("org.apache.fineract.cob.data"));
        assertTrue(real.hiddenPackages().isEmpty());
        assertTrue(real.excludeModules().contains("fineract-client"));
    }

    // --- фича, разложенная по слоям ---------------------------------------------------------------------------

    private static CutterConfig depthTwo(String... layers) throws IOException {
        CutterConfig base = config();
        com.fasterxml.jackson.databind.node.ObjectNode raw = base.raw().deepCopy();
        com.fasterxml.jackson.databind.node.ArrayNode list = raw.putArray("layer_packages");
        for (String layer : layers) {
            list.add(layer);
        }
        return new CutterConfig(base.rootPackage(), 2, base.excludeModules(), base.hiddenPackages(), base.approvedBoundaries(), raw);
    }

    private static Map<String, String> classPieces(CodeMap map) {
        Map<String, String> result = new TreeMap<>();
        map.nodes().stream().filter(n -> n.kind().equals("class") && n.id().startsWith("class:demo.loan."))
                .forEach(n -> result.put(n.id(), n.attrs().get("piece")));
        return result;
    }

    @Test
    void layeredFeatureIsOnePiece() throws IOException {
        // глубина 2; в demo.loan прямо лежит пакет internal, он объявлен слоем — весь demo.loan один кусок
        Map<String, String> pieces = classPieces(MapBuilder.buildWhole(whole(), depthTwo("internal"), COMMIT));
        assertEquals("loan", pieces.get("class:demo.loan.internal.Calc"));
        assertEquals("loan", pieces.get("class:demo.loan.Loan"));
        assertEquals(1, new java.util.TreeSet<>(pieces.values()).size(), pieces.toString());
    }

    @Test
    void seededDefectWithoutLayersSplitsByDepth() throws IOException {
        Map<String, String> pieces = classPieces(MapBuilder.buildWhole(whole(), depthTwo(), COMMIT));
        assertEquals("loan.internal", pieces.get("class:demo.loan.internal.Calc"));
        assertEquals("loan", pieces.get("class:demo.loan.Loan"));
    }
}
