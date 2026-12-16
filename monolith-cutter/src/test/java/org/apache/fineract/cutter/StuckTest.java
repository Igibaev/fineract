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

import static org.apache.fineract.cutter.BoardPlanTest.RULES;
import static org.apache.fineract.cutter.BoardPlanTest.T0;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.apache.fineract.cutter.BoardPlan.Action;
import org.apache.fineract.cutter.BoardPlan.Card;
import org.apache.fineract.cutter.BoardPlan.Event;
import org.apache.fineract.cutter.BoardPlan.Pr;
import org.junit.jupiter.api.Test;

/** Срез 4, T4.5 и T4.6: шесть видов застревания с ручными временами и запрет снимать «Застрял» по таймеру. */
class StuckTest {

    private static Instant at(int minutes) {
        return T0.plus(Duration.ofMinutes(minutes));
    }

    private static Event commit(int minutes) {
        return new Event(at(minutes), "commit", "agent", false, "");
    }

    private static Event check(int minutes, String conclusion) {
        return new Event(at(minutes), "check", "github-actions[bot]", false, conclusion);
    }

    private static Event comment(int minutes, String author, String text) {
        return new Event(at(minutes), "comment", author, false, text);
    }

    private static Card card(String status, String executor, Map<String, String> extra, Optional<Pr> pr, Event... events) {
        Map<String, String> fields = new LinkedHashMap<>(Map.of(BoardPlan.STATUS, status, BoardPlan.EXECUTOR, executor));
        fields.putAll(extra);
        return new Card("svc#2", 101, "svc · шаг 2: Тесты на границу", "", fields, List.of(), Set.of(), Set.of(), List.of(events), pr);
    }

    /** Причина, которую ставит проверка, или пусто. */
    private static String reason(Card card, Instant now, Stuck.Rules rules) {
        return Stuck.check(card, now, rules).stream().filter(a -> a.field().equals(BoardPlan.REASON)).map(Action::value).findFirst().orElse("");
    }

    private static String reason(Card card, Instant now) {
        return reason(card, now, RULES);
    }

    @Test
    void agentToldItself() {
        Card c = card("В работе", "Агент", Map.of(), Optional.empty(), commit(0),
                comment(10, "agent", Stuck.AGENT_LABEL + " -->\nНужен доступ к стенду"));
        assertEquals("Не может идти дальше", reason(c, at(11)));
        assertEquals("", reason(card("В работе", "Агент", Map.of(), Optional.empty(), commit(0), comment(10, "agent", "обычный комментарий")),
                at(11)));
    }

    @Test
    void goesInCircles() {
        Card three = card("В работе", "Агент", Map.of(BoardPlan.ATTEMPTS, "3"), Optional.empty(), commit(0), check(5, "failure"));
        assertEquals("Ходит по кругу", reason(three, at(6)));
        Card two = card("В работе", "Агент", Map.of(BoardPlan.ATTEMPTS, "2"), Optional.empty(), commit(0), check(5, "failure"));
        assertEquals("", reason(two, at(6)));
        Card green = card("В работе", "Агент", Map.of(BoardPlan.ATTEMPTS, "3"), Optional.empty(), commit(0), check(5, "success"));
        assertEquals("", reason(green, at(6)));
    }

    @Test
    void silentAfterThirtyMinutes() {
        Card c = card("В работе", "Агент", Map.of(), Optional.empty(), commit(0));
        assertEquals("", reason(c, at(29)));
        assertEquals("", reason(c, at(30)));
        assertEquals("Молчит", reason(c, at(31)));
        assertEquals("", reason(card("В работе", "Человек", Map.of(), Optional.empty(), commit(0)), at(31)));
    }

    @Test
    void outOfTokensOrTime() {
        Stuck.Rules withTokens = new Stuck.Rules(3, Duration.ofMinutes(30), 1, BoardPlanTest.CALENDAR, Duration.ofHours(24), Optional.of(1000.0),
                600, BoardPlanTest.SCOPE_CHECK, "owner", "");
        Card spent = card("В работе", "Агент", Map.of(BoardPlan.SPEND, "1500"), Optional.empty(), commit(0));
        assertEquals("Вышел за лимит", reason(spent, at(5), withTokens));
        assertEquals("", reason(spent, at(5)));
        // в работе с первого коммита; свежий коммит за 10 минут до проверки, чтобы не сработало «Молчит»
        Card old = card("В работе", "Агент", Map.of(), Optional.empty(), commit(0), commit(24 * 60 - 10));
        assertEquals("", reason(old, at(24 * 60)));
        assertEquals("Вышел за лимит", reason(old, at(24 * 60 + 1)));
    }

    @Test
    void sprawledPr() {
        Card big = card("На ревью", "Агент", Map.of(), Optional.of(new Pr(7, 601, Map.of(BoardPlanTest.SCOPE_CHECK, "success"))), commit(0));
        assertEquals("Расползся", reason(big, at(1)));
        Card outside = card("На ревью", "Агент", Map.of(), Optional.of(new Pr(7, 20, Map.of(BoardPlanTest.SCOPE_CHECK, "failure"))), commit(0));
        assertEquals("Расползся", reason(outside, at(1)));
        Card fine = card("На ревью", "Агент", Map.of(), Optional.of(new Pr(7, 600, Map.of(BoardPlanTest.SCOPE_CHECK, "success"))), commit(0));
        assertEquals("", reason(fine, at(1)));
    }

    private static Instant local(String dateTime) {
        return java.time.LocalDateTime.parse(dateTime).atZone(java.time.ZoneId.of("Asia/Qyzylorda")).toInstant();
    }

    private static Card review(Instant last) {
        return card("На ревью", "Агент", Map.of(), Optional.empty(), new Event(last, "commit", "agent", false, ""));
    }

    @Test
    void waitsForHumanLongerThanAWorkingDay() {
        // среда 14:00 по Кызылорде → четверг 14:00
        Card wednesday = review(local("2026-12-16T14:00"));
        assertEquals("", reason(wednesday, local("2026-12-17T14:00")));
        assertEquals("Ждёт человека", reason(wednesday, local("2026-12-17T14:01")));
        Card approval = card("На утверждении", "Человек", Map.of(), Optional.empty(),
                new Event(local("2026-12-16T10:00"), "comment", "owner", false, "смотрю"));
        assertEquals("Ждёт человека", reason(approval, local("2026-12-17T10:01")));
    }

    @Test
    void workingDayCalendarSkipsTheWeekendAndTheNight() {
        // пятница 17:00 → понедельник 17:00 (суббота и воскресенье не рабочие)
        Card friday = review(local("2026-12-18T17:00"));
        assertEquals("", reason(friday, local("2026-12-21T17:00")));
        assertEquals("Ждёт человека", reason(friday, local("2026-12-21T17:01")));
        // ревью запросили в 18:30 (после рабочего дня): ночью и утром ещё не застрял, срок — следующий рабочий день 9:00 + 1 день
        Card evening = review(local("2026-12-16T18:30"));
        assertEquals("", reason(evening, local("2026-12-17T02:00")));
        assertEquals("", reason(evening, local("2026-12-18T09:00")));
        assertEquals("Ждёт человека", reason(evening, local("2026-12-18T09:01")));
        // до начала рабочего дня — с 9:00 того же дня
        Card early = review(local("2026-12-16T07:00"));
        assertEquals("", reason(early, local("2026-12-17T09:00")));
        assertEquals("Ждёт человека", reason(early, local("2026-12-17T09:01")));
    }

    @Test
    void scopeCheckIsReadByTheCheckRunNameFromTheRealConfig() throws IOException {
        CutterConfig config = CutterConfig.read(java.nio.file.Path.of("cutter.yaml"));
        Stuck.Rules rules = Stuck.Rules.read(config.raw().path("stuck"), config.raw().path("calendar"), "");
        assertEquals(BoardPlanTest.SCOPE_CHECK, rules.scopeCheck());
        assertEquals(1, rules.waitingHumanDays());
        assertEquals(java.time.ZoneId.of("Asia/Qyzylorda"), rules.calendar().zone());
        Card outside = card("На ревью", "Агент", Map.of(), Optional.of(new Pr(24, 20, Map.of("Write scope of monolith-cutter PRs", "failure"))),
                commit(0));
        assertEquals("Расползся", reason(outside, at(1), rules));
    }

    @Test
    void stuckCommentHasAskFirstThenFivePointsInOrder() {
        Card c = card("В работе", "Агент", Map.of(BoardPlan.ATTEMPTS, "2"), Optional.of(new Pr(7, 10, Map.of())), commit(0));
        List<Action> actions = Stuck.check(c, at(31), RULES);
        assertEquals(List.of("set_field", "set_field", "assign", "comment"), actions.stream().map(Action::kind).toList());
        assertEquals("Застрял", actions.get(0).value());
        assertEquals("owner", actions.get(2).value());
        List<String> lines = actions.get(3).value().lines().filter(l -> !l.isBlank()).toList();
        assertEquals("<!-- cutter:stuck reason=Молчит -->", lines.get(0));
        assertTrue(lines.get(1).startsWith("**Застрял: Молчит.** Нужно от @owner: проверить, жив ли агент"), lines.get(1));
        assertTrue(lines.get(2).startsWith("1. Что агент пытался сделать: svc · шаг 2"), lines.get(2));
        assertTrue(lines.get(3).startsWith("2. Где остановился: последнее событие — коммит 2026-12-16 09:00 UTC"), lines.get(3));
        assertTrue(lines.get(4).startsWith("3. Что уже пробовал: попыток — 2"), lines.get(4));
        assertTrue(lines.get(5).startsWith("4. Что нужно от человека: проверить"), lines.get(5));
        assertTrue(lines.get(6).startsWith("5. Ссылки: PR #7"), lines.get(6));
    }

    @Test
    void stuckStaysStuckWithoutHumanOrPassingCheckAndUnsticksOnPassingCheck() throws IOException {
        MemoryBoard board = new MemoryBoard();
        BoardPlanTest.converge(board, BoardPlanTest.desired(), T0);
        Card two = board.cards.get("svc#2");
        two = MemoryBoard.withField(MemoryBoard.withField(two, BoardPlan.STATUS, "В работе"), BoardPlan.EXECUTOR, "Агент");
        board.cards.put("svc#2", MemoryBoard.withEvent(two, commit(0)));
        board.apply(BoardPlan.plan(BoardPlanTest.desired(), board.cards, at(31), RULES), at(31));
        assertEquals("Застрял", board.cards.get("svc#2").field(BoardPlan.STATUS));
        assertEquals("Молчит", board.cards.get("svc#2").field(BoardPlan.REASON));
        // T4.6: сколько угодно запусков без событий человека и проверок — ноль действий, «Застрял» остаётся
        for (int minutes : new int[] {32, 60, 5 * 60, 2 * 24 * 60, 30 * 24 * 60}) {
            assertEquals(List.of(), BoardPlan.plan(BoardPlanTest.desired(), board.cards, at(minutes), RULES), "minute " + minutes);
        }
        // комментарий человека сам по себе статус не снимает: человек снимает сменой статуса
        board.cards.put("svc#2", MemoryBoard.withEvent(board.cards.get("svc#2"), comment(40 * 60, "owner", "перезапустил")));
        assertEquals(List.of(), BoardPlan.plan(BoardPlanTest.desired(), board.cards, at(41 * 60), RULES));
        // прошедшая проверка после комментария о застревании снимает «Застрял»
        board.cards.put("svc#2", MemoryBoard.withEvent(board.cards.get("svc#2"), check(41 * 60, "success")));
        List<Action> unstick = BoardPlan.plan(BoardPlanTest.desired(), board.cards, at(41 * 60 + 1), RULES);
        assertEquals(List.of("set_field svc#2 [Статус] = В работе", "set_field svc#2 [Причина застревания]"),
                unstick.stream().map(Action::toString).toList());
    }

    @Test
    void humanReturnedTheCardToWorkTheSameSilenceDoesNotStickItAgain() throws IOException {
        MemoryBoard board = new MemoryBoard();
        BoardPlanTest.converge(board, BoardPlanTest.desired(), T0);
        Card two = MemoryBoard.withField(MemoryBoard.withField(board.cards.get("svc#2"), BoardPlan.STATUS, "В работе"), BoardPlan.EXECUTOR, "Агент");
        board.cards.put("svc#2", MemoryBoard.withEvent(two, commit(0)));
        board.apply(BoardPlan.plan(BoardPlanTest.desired(), board.cards, at(31), RULES), at(31));
        // человек вернул карточку в работу, новых событий нет: система не застревает её повторно по тому же молчанию
        board.cards.put("svc#2", MemoryBoard.withField(board.cards.get("svc#2"), BoardPlan.STATUS, "В работе"));
        assertEquals(List.of(), BoardPlan.plan(BoardPlanTest.desired(), board.cards, at(90), RULES).stream()
                .filter(a -> a.key().equals("svc#2")).toList());
        // новый коммит и снова 31 минута тишины — новое срабатывание
        board.cards.put("svc#2", MemoryBoard.withEvent(board.cards.get("svc#2"), commit(100)));
        List<Action> again = new ArrayList<>(BoardPlan.plan(BoardPlanTest.desired(), board.cards, at(131), RULES));
        assertEquals("Молчит", again.stream().filter(a -> a.field().equals(BoardPlan.REASON)).findFirst().orElseThrow().value());
    }
}
