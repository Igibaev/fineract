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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * T3.3: расширения карты всего монолита на учебном монолите {@code whole}. На каждое расширение — ожидание, выписанное
 * руками по исходникам, и засеянный дефект: убрали признак из исходника — факт исчез из карты.
 */
class MapExtensionsTest {

    private static CodeMap build(Path repo) throws IOException {
        return MapBuilder.buildWhole(repo, WholeMapTest.config(), COMMIT);
    }

    private static Map<String, String> attr(CodeMap map, String name) {
        Map<String, String> result = new TreeMap<>();
        map.nodes().stream().filter(n -> n.attrs().containsKey(name)).forEach(n -> result.put(n.id(), n.attrs().get(name)));
        return result;
    }

    private static Set<String> edgesOfKind(CodeMap map, String kind) {
        Set<String> result = new TreeSet<>();
        map.edges().stream().filter(e -> e.kind().equals(kind)).forEach(e -> result.add(FixtureTest.brief(e)));
        return result;
    }

    /** Копия учебного монолита, в одном файле которого текст заменён: засеянный дефект. */
    private static Path seeded(Path dir, String file, String from, String to) throws IOException {
        Path copy = FixtureTest.copy(WholeMapTest.whole(), dir.resolve("whole"));
        Path target = copy.resolve(file);
        String text = Files.readString(target, StandardCharsets.UTF_8);
        assertTrue(text.contains(from), "seed text not found in " + file);
        Files.writeString(target, text.replace(from, to), StandardCharsets.UTF_8);
        return copy;
    }

    // --- фоновые задачи -----------------------------------------------------------------------------------

    @Test
    void backgroundJobs() throws IOException {
        CodeMap map = build(WholeMapTest.whole());
        // implements Tasklet, implements ItemReader<Loan>, метод с @Scheduled
        assertEquals(Map.of("class:demo.ops.CleanupTasklet", "tasklet", "class:demo.ops.LoanReader", "item_reader", "class:demo.ops.Ticker",
                "scheduled"), attr(map, "background_job"));
        // значения перечисления имён задач и ссылка JobName.CLEANUP в JobConfig
        assertTrue(map.nodes().stream().anyMatch(n -> n.id().equals("job_name:TICK") && n.kind().equals("job_name")));
        assertEquals(Set.of("uses_job_name class:demo.ops.JobConfig -> job_name:CLEANUP (code)"), edgesOfKind(map, "uses_job_name"));
    }

    @Test
    void backgroundJobSeededDefect(@TempDir Path dir) throws IOException {
        CodeMap map = build(seeded(dir, "ops/src/main/java/demo/ops/CleanupTasklet.java", "implements Tasklet", ""));
        assertFalse(attr(map, "background_job").containsKey("class:demo.ops.CleanupTasklet"));
    }

    // --- внешние клиенты ----------------------------------------------------------------------------------

    @Test
    void externalClients() throws IOException {
        CodeMap map = build(WholeMapTest.whole());
        assertEquals(Set.of("uses_external class:demo.acct.LedgerClient -> external_client:rest_template:demo.acct.LedgerClient (code)",
                "uses_external class:demo.ops.EventPublisher -> external_client:kafka:demo.ops.EventPublisher (code)"),
                edgesOfKind(map, "uses_external"));
        assertEquals("rest_template", attr(map, "tech").get("external_client:rest_template:demo.acct.LedgerClient"));
    }

    @Test
    void externalClientSeededDefect(@TempDir Path dir) throws IOException {
        CodeMap map = build(seeded(dir, "acct/src/main/java/demo/acct/LedgerClient.java", "import org.springframework.web.client.RestTemplate;",
                "import demo.infra.RestTemplate;"));
        assertEquals(Set.of("uses_external class:demo.ops.EventPublisher -> external_client:kafka:demo.ops.EventPublisher (code)"),
                edgesOfKind(map, "uses_external"));
    }

    // --- новый конвейер команд ----------------------------------------------------------------------------

    @Test
    void typedCommandPipeline() throws IOException {
        CodeMap map = build(WholeMapTest.whole());
        Set<String> edges = FixtureTest.edges(map);
        // CloseCommand extends Command<CloseRequest>; CloseHandler implements CommandHandler<CloseRequest, String>
        assertTrue(edges.contains("handled_by typed_command:demo.acct.CloseCommand -> class:demo.acct.CloseHandler (code)"), edges.toString());
        // var command = new CloseCommand(); dispatcher.dispatch(command) в LoanCloser.close и такое же имя переменной
        // с другим типом в LoanCloser.reopen: тип берётся из объявления в том же методе
        assertTrue(edges.contains("dispatches_command class:demo.loan.LoanCloser -> typed_command:demo.acct.CloseCommand (code)"));
        assertTrue(edges.contains("dispatches_command class:demo.loan.LoanCloser -> typed_command:demo.acct.ReopenCommand (code)"));
        // помощник dispatch(new WriteOffCommand(), "full") с двумя аргументами
        assertTrue(edges.contains("dispatches_command class:demo.loan.LoanCloser -> typed_command:demo.acct.WriteOffCommand (code)"));
        // ReopenCommand тоже Command<CloseRequest>: его обрабатывает CloseHandler
        assertTrue(edges.contains("handled_by typed_command:demo.acct.ReopenCommand -> class:demo.acct.CloseHandler (code)"));
        assertEquals("demo.acct.CloseRequest", attr(map, "request").get("typed_command:demo.acct.CloseCommand"));
    }

    @Test
    void typedCommandSeededDefect(@TempDir Path dir) throws IOException {
        CodeMap map = build(seeded(dir, "acct/src/main/java/demo/acct/CloseHandler.java", "implements CommandHandler<CloseRequest, String>", ""));
        assertFalse(FixtureTest.edges(map).stream().anyMatch(e -> e.startsWith("handled_by typed_command:")));
    }

    // --- reflection ---------------------------------------------------------------------------------------

    @Test
    void reflection() throws IOException {
        CodeMap map = build(WholeMapTest.whole());
        // Class.forName с литералом, который называет класс монолита, и getBean по имени бина
        assertEquals(Set.of("dynamic_lookup class:demo.ops.Plugins -> class:demo.loan.Loan (suspected)",
                "dynamic_lookup class:demo.ops.Plugins -> dynamic:bean:journalWriter (suspected)"), edgesOfKind(map, "dynamic_lookup"));
    }

    @Test
    void reflectionSeededDefect(@TempDir Path dir) throws IOException {
        CodeMap map = build(seeded(dir, "ops/src/main/java/demo/ops/Plugins.java", "context.getBean(\"journalWriter\")", "context"));
        assertEquals(Set.of("dynamic_lookup class:demo.ops.Plugins -> class:demo.loan.Loan (suspected)"), edgesOfKind(map, "dynamic_lookup"));
    }

    // --- дубли кода ---------------------------------------------------------------------------------------

    @Test
    void duplicates() throws IOException {
        CodeMap map = build(WholeMapTest.whole());
        // параметры и тело ScheduleMath.overdue и AccrualMath.accrued совпадают: около 70 лексем, порог 50
        assertEquals(Set.of("duplicates class:demo.acct.AccrualMath -> class:demo.loan.ScheduleMath (code)"), edgesOfKind(map, "duplicates"));
    }

    @Test
    void duplicatesSeededDefect(@TempDir Path dir) throws IOException {
        CodeMap map = build(seeded(dir, "acct/src/main/java/demo/acct/AccrualMath.java", "for (int i = 0; i < amounts.length; i++) {",
                "for (int k = amounts.length - 1; k >= 0; k--) {\n            int i = k;"));
        assertEquals(Set.of(), edgesOfKind(map, "duplicates"));
    }

    // --- скрытые пакеты -----------------------------------------------------------------------------------

    @Test
    void hiddenPackages() throws IOException {
        CutterConfig base = WholeMapTest.config();
        CutterConfig hidden = new CutterConfig(base.rootPackage(), base.pieceDepth(), base.excludeModules(), List.of("demo.ops.night"),
                base.approvedBoundaries(), base.raw());
        CodeMap map = MapBuilder.buildWhole(WholeMapTest.whole(), hidden, COMMIT);
        Set<String> invisible = new TreeSet<>();
        map.nodes().stream().filter(n -> !n.modelVisible()).forEach(n -> invisible.add(n.id()));
        assertEquals(Set.of("class:demo.ops.night.NightJob"), invisible);
        // по умолчанию список пуст — скрытых узлов нет
        assertTrue(build(WholeMapTest.whole()).nodes().stream().allMatch(CodeMap.Node::modelVisible));
    }
}
