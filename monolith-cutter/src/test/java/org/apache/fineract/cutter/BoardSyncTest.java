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

import static org.apache.fineract.cutter.FakeBoardServer.BOT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Срез 4, T4.4 и T4.5: синхронизация доски через HTTP против поддельного GitHub. */
class BoardSyncTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private Board.Config config;
    private FakeBoardServer fake;
    @TempDir
    Path dir;

    @BeforeEach
    void start() throws IOException {
        config = Board.Config.read(Path.of("config/board.yaml"));
        fake = new FakeBoardServer(config);
    }

    @AfterEach
    void stop() {
        fake.stop();
    }

    private BoardPlan.Desired desired() {
        return new BoardPlan.Desired(List.of(new BoardPlan.Service("loanaccount", "Сервис-кандидат: loanaccount", "## Рейтинг")), config.steps(),
                config.lookahead(), config.agentsEnabled());
    }

    private BoardSync sync(boolean apply, ByteArrayOutputStream out) {
        return new BoardSync(config, new GitHub(fake.url(), FakeBoardServer.PROJECT_TOKEN, FakeBoardServer.REPO_TOKEN), apply,
                dir.resolve("journal.jsonl"), new PrintStream(out, true, StandardCharsets.UTF_8), "run-1", "tester");
    }

    private List<BoardPlan.Action> run(boolean apply) throws IOException {
        return sync(apply, new ByteArrayOutputStream()).run(desired(), BoardPlanTest.RULES);
    }

    /** Состояние доски по маркерам, без номеров issue: поля, дочерние и блокировки. */
    private Map<String, String> state() {
        Map<String, String> result = new TreeMap<>();
        Map<Integer, String> key = new LinkedHashMap<>();
        fake.issues.forEach(i -> key.put(i.path("number").asInt(), i.path("body").asText().lines().findFirst().orElse("")));
        fake.items.forEach((n, v) -> result.put(key.get(n) + " fields", new TreeMap<>(v).toString()));
        fake.subIssues.forEach((n, s) -> result.put(key.get(n) + " sub", s.stream().map(key::get).sorted().toList().toString()));
        fake.blockedBy.forEach((n, s) -> result.put(key.get(n) + " blocked", s.stream().map(key::get).sorted().toList().toString()));
        result.put("issues", String.valueOf(fake.issues.size()));
        return result;
    }

    @Test
    void firstRunBuildsTheServiceWithThreeStepsSecondRunWritesNothing() throws IOException {
        assertEquals(25, run(true).size());
        // 25 действий плана + 4 добавления issue в проект
        assertEquals(29, fake.writes);
        int parent = fake.number(BoardPlan.serviceMarker("loanaccount"));
        int s1 = fake.number(BoardPlan.stepMarker("loanaccount", 1));
        int s2 = fake.number(BoardPlan.stepMarker("loanaccount", 2));
        int s3 = fake.number(BoardPlan.stepMarker("loanaccount", 3));
        assertEquals(Set.of(s1, s2, s3), fake.subIssues.get(parent));
        assertEquals(Set.of(s1), fake.blockedBy.get(s2));
        assertEquals(Set.of(s2), fake.blockedBy.get(s3));
        assertEquals(Map.of("Статус", "Готово к работе", "Шаг пути", "1 · Выбор куска и граница", "Исполнитель", "Человек", "Сервис", "loanaccount"), fake.items.get(s1));
        assertEquals(Map.of("Статус", "Предложено", "Шаг пути", "1 · Выбор куска и граница", "Исполнитель", "Человек", "Сервис", "loanaccount"), fake.items.get(parent));
        assertEquals(List.of(), run(true));
        assertEquals(29, fake.writes);
    }

    @Test
    void killedAfterAnyWriteTheNextRunReachesTheSameState() throws IOException {
        run(true);
        Map<String, String> whole = state();
        int total = fake.writes;
        for (int k = 0; k < total; k++) {
            fake.stop();
            fake = new FakeBoardServer(config);
            fake.failAfterWrites = k;
            assertThrows(GitHub.Failure.class, () -> run(true), "k=" + k);
            fake.failAfterWrites = Integer.MAX_VALUE;
            run(true);
            assertEquals(whole, state(), "k=" + k);
            assertEquals(List.of(), run(true), "k=" + k);
        }
    }

    @Test
    void dryRunWritesNothingButJournalsThePlan() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        BoardSync dry = sync(false, out);
        dry.run(desired(), BoardPlanTest.RULES);
        assertEquals(0, fake.writes);
        assertEquals(25, dry.writes());
        List<String> journal = Files.readAllLines(dir.resolve("journal.jsonl"));
        assertEquals(25, journal.size());
        assertTrue(journal.stream().allMatch(l -> l.contains("\"result\":\"not executed\"") && l.contains("\"rule\":\"board-sync/2\"")));
        assertTrue(out.toString(StandardCharsets.UTF_8).contains("PLAN create_issue loanaccount#1"));
        assertTrue(dry.summary().get(0).contains("dry-run"), dry.summary().toString());
        assertTrue(dry.summary().get(2).startsWith("Карточек создано: 4, сдвинуто: 0, застряло: 0."), dry.summary().get(2));
    }

    @Test
    void foreignIssueWithMarkerIsNotTaken() throws IOException {
        fake.addIssue("mallory", "hello", "spam " + BoardPlan.serviceMarker("loanaccount"));
        run(true);
        assertEquals("spam " + BoardPlan.serviceMarker("loanaccount"), fake.issue(1).path("body").asText());
        assertFalse(fake.items.containsKey(1));
        assertEquals(5, fake.issues.size());
    }

    @Test
    void silentAgentCardGetsStuckOnTheFakeBoardAndStaysStuck() throws IOException {
        // карточки созданы два часа назад
        run(true);
        int s1 = fake.number(BoardPlan.stepMarker("loanaccount", 1));
        fake.items.get(s1).put("Статус", "В работе");
        fake.items.get(s1).put("Исполнитель", "Агент");
        // последнее событие — 31 минута назад по часам GitHub (заголовок Date ответа), а не по часам системы
        fake.comment(s1, "agent-bot", java.time.Instant.now().minus(Duration.ofMinutes(31)), "начал");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        BoardSync sync = sync(true, out);
        sync.run(desired(), BoardPlanTest.RULES);
        assertEquals("Застрял", fake.items.get(s1).get("Статус"));
        assertEquals("Молчит", fake.items.get(s1).get("Причина застревания"));
        assertEquals("owner", fake.issue(s1).path("assignees").get(0).path("login").asText());
        String comment = fake.comments.get(s1).get(1).path("body").asText();
        assertTrue(comment.startsWith("<!-- cutter:stuck reason=Молчит -->"), comment);
        assertEquals(BOT, fake.comments.get(s1).get(1).path("user").path("login").asText());
        assertTrue(sync.summary().get(2).contains("застряло: 1"), sync.summary().toString());
        assertEquals(List.of(), run(true));
    }

    @Test
    void prLinkedInTheCardIsReadAndTooBigPrSprawls() throws IOException {
        run(true);
        int s1 = fake.number(BoardPlan.stepMarker("loanaccount", 1));
        fake.items.get(s1).put("Статус", "На ревью");
        ObjectNode pull = JSON.createObjectNode().put("number", 77).put("additions", 500).put("deletions", 200);
        pull.putObject("head").put("sha", "abc");
        ArrayNode commits = pull.putArray("commits");
        commits.addObject().putObject("commit").putObject("committer").put("date", fake.now.toString());
        fake.pulls.put(77, pull);
        ArrayNode runs = JSON.createArrayNode();
        runs.addObject().put("name", BoardPlanTest.SCOPE_CHECK).put("conclusion", "success").put("completed_at", fake.now.toString());
        fake.checkRuns.put("abc", runs);
        fake.comment(s1, "dev", fake.now, "PR: https://github.com/Igibaev/fineract/pull/77");
        run(true);
        assertEquals("Расползся", fake.items.get(s1).get("Причина застревания"));
        assertTrue(fake.comments.get(s1).get(1).path("body").asText().contains("PR #77: 700 строк при норме 600"));
    }

    @Test
    void tokensNeverReachTheJournalOrOutput() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        sync(true, out).run(desired(), BoardPlanTest.RULES);
        String text = Files.readString(dir.resolve("journal.jsonl")) + out.toString(StandardCharsets.UTF_8);
        assertFalse(text.contains(FakeBoardServer.PROJECT_TOKEN) || text.contains(FakeBoardServer.REPO_TOKEN));
    }
}
