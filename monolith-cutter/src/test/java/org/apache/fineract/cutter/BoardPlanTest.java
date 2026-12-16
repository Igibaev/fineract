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
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.apache.fineract.cutter.BoardPlan.Action;
import org.apache.fineract.cutter.BoardPlan.Desired;
import org.junit.jupiter.api.Test;

/** Срез 4, T4.4 и T4.7: синхронизация доски как чистая функция против доски в памяти. */
class BoardPlanTest {

    static final Instant T0 = Instant.parse("2026-12-16T09:00:00Z");
    static final Stuck.WorkCalendar CALENDAR = new Stuck.WorkCalendar(java.time.ZoneId.of("Asia/Qyzylorda"),
            java.util.EnumSet.range(java.time.DayOfWeek.MONDAY, java.time.DayOfWeek.FRIDAY), 9, 18);
    /** Имя check run проверки периметра — из настоящего ответа API (check-runs PR 24). */
    static final String SCOPE_CHECK = "Write scope of monolith-cutter PRs";
    static final Stuck.Rules RULES = new Stuck.Rules(3, Duration.ofMinutes(30), 1, CALENDAR, Duration.ofHours(24), Optional.empty(), 600,
            SCOPE_CHECK, "owner", "");

    static Desired desired() throws IOException {
        return desired(false);
    }

    static Desired desired(boolean agents) throws IOException {
        Board.Config config = Board.Config.read(Path.of("config/board.yaml"));
        return new Desired(List.of(new BoardPlan.Service("svc", "Сервис-кандидат: svc", "рейтинг")), config.steps(), config.lookahead(), agents);
    }

    private static List<String> text(List<Action> actions) {
        return actions.stream().map(Action::toString).toList();
    }

    /** Запуски до тех пор, пока план не опустеет; больше пяти — ошибка (не сходится). */
    static int converge(MemoryBoard board, Desired desired, Instant now) {
        for (int run = 0; run < 5; run++) {
            List<Action> plan = BoardPlan.plan(desired, board.cards, now, RULES);
            if (plan.isEmpty()) {
                return run;
            }
            board.apply(plan, now);
        }
        throw new AssertionError("plan does not converge");
    }

    @Test
    void configHasTenStepsLookaheadThreeAndNoAgents() throws IOException {
        Board.Config config = Board.Config.read(Path.of("config/board.yaml"));
        assertEquals(10, config.steps().size());
        assertEquals(3, config.lookahead());
        assertEquals(false, config.agentsEnabled());
        assertEquals("Выбор куска и граница", config.steps().get(0).name());
        assertEquals("Человек", config.steps().get(0).executor());
        assertEquals("Агент", config.steps().get(1).executor());
    }

    @Test
    void withAgentsEnabledStepsGetTheirTargetExecutor() throws IOException {
        // ступень 4+: шаги 2 и 3 — «Агент» по config/board.yaml; без агентов (ступени 2–3) все шаги — «Человек»
        List<String> on = text(BoardPlan.plan(desired(true), Map.of(), T0, RULES)).stream().filter(a -> a.contains("[Исполнитель]")).toList();
        assertEquals(List.of("set_field svc#1 [Исполнитель] = Человек", "set_field svc#2 [Исполнитель] = Агент", "set_field svc#3 [Исполнитель] = Агент",
                "set_field svc [Исполнитель] = Человек"), on);
        List<String> off = text(BoardPlan.plan(desired(false), Map.of(), T0, RULES)).stream().filter(a -> a.contains("[Исполнитель]")).toList();
        assertEquals(List.of("set_field svc#1 [Исполнитель] = Человек", "set_field svc#2 [Исполнитель] = Человек", "set_field svc#3 [Исполнитель] = Человек",
                "set_field svc [Исполнитель] = Человек"), off);
    }

    @Test
    void emptyBoardGetsServiceAndThreeStepCardsInOrder() throws IOException {
        // Руками по ТЗ «Доска GitHub»: сервис, три ближайших шага, дочерние сервиса, шаг N заблокирован шагом N-1,
        // поля шагов (текущий — «Готово к работе», следующие — «Предложено»), поля сервиса. Расхода ещё нет.
        List<String> plan = text(BoardPlan.plan(desired(), Map.of(), T0, RULES));
        assertEquals(List.of("create_issue svc [Сервис-кандидат: svc]", "create_issue svc#1 [svc · шаг 1: Выбор куска и граница]",
                "create_issue svc#2 [svc · шаг 2: Тесты на границу]", "create_issue svc#3 [svc · шаг 3: Один интерфейс]",
                "add_sub_issue svc -> svc#1", "add_sub_issue svc -> svc#2", "add_blocked_by svc#2 -> svc#1", "add_sub_issue svc -> svc#3",
                "add_blocked_by svc#3 -> svc#2",
                "set_field svc#1 [Сервис] = svc", "set_field svc#1 [Шаг пути] = 1 · Выбор куска и граница", "set_field svc#1 [Исполнитель] = Человек",
                "set_field svc#1 [Статус] = Готово к работе",
                "set_field svc#2 [Сервис] = svc", "set_field svc#2 [Шаг пути] = 2 · Тесты на границу", "set_field svc#2 [Исполнитель] = Человек",
                "set_field svc#2 [Статус] = Предложено",
                "set_field svc#3 [Сервис] = svc", "set_field svc#3 [Шаг пути] = 3 · Один интерфейс", "set_field svc#3 [Исполнитель] = Человек",
                "set_field svc#3 [Статус] = Предложено",
                "set_field svc [Сервис] = svc", "set_field svc [Шаг пути] = 1 · Выбор куска и граница", "set_field svc [Статус] = Предложено",
                "set_field svc [Исполнитель] = Человек"), plan);
    }

    @Test
    void secondRunInARowPlansNothing() throws IOException {
        MemoryBoard board = new MemoryBoard();
        board.apply(BoardPlan.plan(desired(), board.cards, T0, RULES), T0);
        assertEquals(List.of(), BoardPlan.plan(desired(), board.cards, T0, RULES));
    }

    @Test
    void killedMidRunNextRunReachesTheSameState() throws IOException {
        MemoryBoard whole = new MemoryBoard();
        whole.apply(BoardPlan.plan(desired(), whole.cards, T0, RULES), T0);
        List<Action> first = BoardPlan.plan(desired(), Map.of(), T0, RULES);
        for (int k = 0; k < first.size(); k++) {
            MemoryBoard killed = new MemoryBoard();
            killed.apply(first.subList(0, k), T0); // процесс убит после k записей
            assertTrue(converge(killed, desired(), T0) <= 1, "k=" + k);
            assertEquals(whole.cards, killed.cards, "k=" + k);
        }
    }

    @Test
    void doneStepMovesTheServiceAndOpensTheNextCard() throws IOException {
        MemoryBoard board = new MemoryBoard();
        converge(board, desired(), T0);
        board.cards.put("svc#1", MemoryBoard.withField(board.cards.get("svc#1"), BoardPlan.STATUS, BoardPlan.DONE));
        List<String> plan = text(BoardPlan.plan(desired(), board.cards, T0, RULES));
        // Руками: окно сдвинулось на шаги 2–4; создаётся шаг 4 (заблокирован шагом 3), шаг 2 становится текущим.
        assertEquals(List.of("create_issue svc#4 [svc · шаг 4: Данные]", "add_sub_issue svc -> svc#4", "add_blocked_by svc#4 -> svc#3",
                "set_field svc#2 [Статус] = Готово к работе", "set_field svc#4 [Сервис] = svc", "set_field svc#4 [Шаг пути] = 4 · Данные",
                "set_field svc#4 [Исполнитель] = Человек", "set_field svc#4 [Статус] = Предложено", "set_field svc [Шаг пути] = 2 · Тесты на границу"), plan);
        board.apply(BoardPlan.plan(desired(), board.cards, T0, RULES), T0);
        assertEquals(List.of(), BoardPlan.plan(desired(), board.cards, T0, RULES));
    }

    @Test
    void statusesSetByPeopleAreNotOverwritten() throws IOException {
        MemoryBoard board = new MemoryBoard();
        converge(board, desired(), T0);
        board.cards.put("svc#2", MemoryBoard.withField(board.cards.get("svc#2"), BoardPlan.STATUS, "Отклонено"));
        board.cards.put("svc", MemoryBoard.withField(board.cards.get("svc"), BoardPlan.STATUS, "На утверждении"));
        assertEquals(List.of(), BoardPlan.plan(desired(), board.cards, T0, RULES));
    }

    @Test
    void spendIsSummedPerServiceOnTheServiceCard() throws IOException {
        MemoryBoard board = new MemoryBoard();
        converge(board, desired(), T0);
        board.cards.put("svc#1", MemoryBoard.withField(board.cards.get("svc#1"), BoardPlan.SPEND, "1200"));
        board.cards.put("svc#2", MemoryBoard.withField(board.cards.get("svc#2"), BoardPlan.SPEND, "350.5"));
        // 1200 + 350,5 + (у шага 3 расхода нет) = 1550,5
        assertEquals(List.of("set_field svc [Расход] = 1550.5"), text(BoardPlan.plan(desired(), board.cards, T0, RULES)));
        board.cards.put("svc#3", MemoryBoard.withField(board.cards.get("svc#3"), BoardPlan.SPEND, "49.5"));
        assertEquals(List.of("set_field svc [Расход] = 1600"), text(BoardPlan.plan(desired(), board.cards, T0, RULES)));
        assertEquals(Optional.empty(), BoardPlan.spend("other", board.cards));
    }
}
