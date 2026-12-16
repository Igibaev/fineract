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

import com.fasterxml.jackson.databind.JsonNode;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.apache.fineract.cutter.BoardPlan.Action;
import org.apache.fineract.cutter.BoardPlan.Card;
import org.apache.fineract.cutter.BoardPlan.Event;

/**
 * Застревание (срез 4, 4в): шесть видов из таблицы ТЗ, вычисляются кодом снаружи, без агента. Время — только из событий
 * GitHub (комментарии, коммиты, запуски проверок) и времени ответа GitHub ({@code now}), а не из часов системы.
 *
 * <p>
 * Срабатывание: «Застрял», причина из списка, назначение на человека и комментарий из пяти пунктов ТЗ, над ними — что
 * нужно от человека. Система реагирует на каждое срабатывание один раз: если её комментарий о застревании с той же
 * причиной написан не раньше момента срабатывания, повторно карточка не трогается (человек мог уже вернуть её в работу).
 * Снять «Застрял» может человек (сам меняет статус) или прошедшая проверка после комментария о застревании; по таймеру
 * система «Застрял» не снимает.
 */
public final class Stuck {

    public static final String STUCK = "Застрял";
    static final String MARKER = "<!-- cutter:stuck reason=";
    /** Метка, которой агент сам сообщает о застревании в комментарии карточки. */
    public static final String AGENT_LABEL = "<!-- cutter:agent-stuck";
    static final Set<String> ACTIVE = Set.of("В работе", "На ревью", "На утверждении");
    static final Set<String> WAITING = Set.of("На ревью", "На утверждении");

    /**
     * Рабочий календарь владельца: часовой пояс, рабочие дни и часы. «N рабочих дней» от момента — то же местное время через
     * N рабочих дней; момент вне рабочего времени сначала сдвигается на начало ближайшего рабочего периода.
     */
    public record WorkCalendar(ZoneId zone, Set<DayOfWeek> days, int startHour, int endHour) {

        public static WorkCalendar read(JsonNode calendar) {
            Set<DayOfWeek> days = java.util.EnumSet.noneOf(DayOfWeek.class);
            calendar.path("days").forEach(d -> days.add(DayOfWeek.valueOf(d.asText())));
            if (days.isEmpty() || !calendar.path("zone").isTextual()) {
                throw new IllegalArgumentException("cutter.yaml: calendar needs zone and days");
            }
            return new WorkCalendar(ZoneId.of(calendar.path("zone").asText()), Set.copyOf(days), Rules.required(calendar, "start_hour"),
                    Rules.required(calendar, "end_hour"));
        }

        Instant plusWorkingDays(Instant from, int n) {
            ZonedDateTime t = from.atZone(zone);
            if (!days.contains(t.getDayOfWeek()) || t.getHour() >= endHour) {
                t = t.plusDays(1).with(LocalTime.of(startHour, 0));
                while (!days.contains(t.getDayOfWeek())) {
                    t = t.plusDays(1);
                }
            } else if (t.getHour() < startHour) {
                t = t.with(LocalTime.of(startHour, 0));
            }
            for (int i = 0; i < n; i++) {
                t = t.plusDays(1);
                while (!days.contains(t.getDayOfWeek())) {
                    t = t.plusDays(1);
                }
            }
            return t.toInstant();
        }
    }

    /**
     * Пороги из {@code cutter.yaml}, раздел {@code stuck}, и рабочий календарь ({@code calendar}). {@code cardTokens} пусто —
     * лимит токенов не задан. {@code scopeCheck} — имя check run проверки периметра (по job, а не по workflow).
     */
    public record Rules(int attempts, Duration silent, int waitingHumanDays, WorkCalendar calendar, Duration cardTime,
            Optional<Double> cardTokens, int prMaxLines, String scopeCheck, String human, String journalUrl) {

        public static Rules read(JsonNode stuck, JsonNode calendar, String journalUrl) {
            JsonNode tokens = stuck.path("card_tokens");
            if (!stuck.path("scope_check").isTextual()) {
                throw new IllegalArgumentException("cutter.yaml: stuck.scope_check must name the scope check run");
            }
            return new Rules(required(stuck, "attempts"), Duration.ofMinutes(required(stuck, "silent_minutes")),
                    required(stuck, "waiting_human_working_days"), WorkCalendar.read(calendar), Duration.ofHours(required(stuck, "card_hours")),
                    tokens.isNumber() ? Optional.of(tokens.asDouble()) : Optional.empty(), required(stuck, "pr_max_lines"),
                    stuck.path("scope_check").asText(), stuck.path("human").asText(), journalUrl);
        }

        private static int required(JsonNode node, String name) {
            if (!node.path(name).isNumber()) {
                throw new IllegalArgumentException("cutter.yaml: no number stuck." + name);
            }
            return node.path(name).asInt();
        }
    }

    /** Срабатывание: причина (значение поля), с какого момента, что нужно от человека, где остановился. */
    record Trigger(String reason, Instant at, String ask, String where) {}

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    private Stuck() {}

    /** Действия по застреванию для одной карточки шага. */
    static List<Action> check(Card card, Instant now, Rules rules) {
        String status = card.field(BoardPlan.STATUS);
        List<Action> out = new ArrayList<>();
        if (STUCK.equals(status)) {
            Optional<Instant> stuckAt = lastStuckComment(card, null);
            boolean passed = card.events().stream().anyMatch(e -> e.kind().equals("check") && e.text().equals("success")
                    && stuckAt.map(t -> e.at().isAfter(t)).orElse(false));
            if (passed) {
                out.add(BoardPlan.set(card.key(), BoardPlan.STATUS, "В работе"));
                out.add(BoardPlan.set(card.key(), BoardPlan.REASON, ""));
            }
            return out;
        }
        if (status == null || !ACTIVE.contains(status)) {
            return out;
        }
        Optional<Trigger> trigger = trigger(card, status, now, rules);
        if (trigger.isEmpty() || lastStuckComment(card, trigger.get().reason()).map(t -> !t.isBefore(trigger.get().at())).orElse(false)) {
            return out;
        }
        Trigger t = trigger.get();
        out.add(BoardPlan.set(card.key(), BoardPlan.STATUS, STUCK));
        out.add(BoardPlan.set(card.key(), BoardPlan.REASON, t.reason()));
        if (!rules.human().isBlank() && !card.assignees().contains(rules.human())) {
            out.add(BoardPlan.assign(card.key(), rules.human()));
        }
        out.add(BoardPlan.comment(card.key(), comment(card, t, rules)));
        return out;
    }

    /** Первый сработавший вид в порядке таблицы ТЗ. */
    static Optional<Trigger> trigger(Card card, String status, Instant now, Rules rules) {
        List<Event> activity = card.events().stream().filter(e -> !e.system()).sorted(Comparator.comparing(Event::at)).toList();
        Optional<Event> last = activity.isEmpty() ? Optional.empty() : Optional.of(activity.get(activity.size() - 1));
        String where = last.map(e -> "последнее событие — " + kind(e) + " " + TIME.format(e.at())).orElse("событий по карточке нет");
        // 1. Агент сам сообщил
        Optional<Event> told = activity.stream().filter(e -> e.kind().equals("comment") && e.text().contains(AGENT_LABEL))
                .reduce((a, b) -> b);
        if (told.isPresent()) {
            return Optional.of(new Trigger("Не может идти дальше", told.get().at(),
                    "ответить на вопрос агента в его комментарии от " + TIME.format(told.get().at()), "агент сам остановился: " + where));
        }
        // 2. Ходит по кругу: попытки >= порога и последняя проверка красная
        Optional<Event> lastCheck = activity.stream().filter(e -> e.kind().equals("check")).reduce((a, b) -> b);
        if (number(card.field(BoardPlan.ATTEMPTS)) >= rules.attempts() && lastCheck.map(e -> e.text().equals("failure")).orElse(false)) {
            return Optional.of(new Trigger("Ходит по кругу", lastCheck.get().at(),
                    "решить: вернуть агента к последнему зелёному коммиту с подсказкой или забрать шаг человеку", where));
        }
        Instant lastAt = last.map(Event::at).orElse(null);
        // 3. Молчит
        if (status.equals("В работе") && "Агент".equals(card.field(BoardPlan.EXECUTOR)) && lastAt != null
                && Duration.between(lastAt, now).compareTo(rules.silent()) > 0) {
            return Optional.of(new Trigger("Молчит", lastAt.plus(rules.silent()), "проверить, жив ли агент: перезапустить его или забрать шаг", where));
        }
        // 4. Вышел за лимит времени или токенов
        if (rules.cardTokens().isPresent() && number(card.field(BoardPlan.SPEND)) > rules.cardTokens().get()) {
            return Optional.of(new Trigger("Вышел за лимит", lastAt == null ? now : lastAt,
                    "решить: поднять лимит токенов карточки или разбить шаг", "расход " + card.field(BoardPlan.SPEND) + " больше лимита"));
        }
        // начало работы — первое действие по карточке (комментарий, коммит, проверка), а не её создание: карточки создаются заранее
        Optional<Instant> started = activity.stream().filter(e -> !e.kind().equals("created")).map(Event::at).findFirst();
        if (status.equals("В работе") && started.isPresent() && Duration.between(started.get(), now).compareTo(rules.cardTime()) > 0) {
            return Optional.of(new Trigger("Вышел за лимит", started.get().plus(rules.cardTime()),
                    "решить: дать карточке больше времени или разбить шаг", "в работе с " + TIME.format(started.get())));
        }
        // 5. Расползся
        if (card.pr().isPresent()) {
            BoardPlan.Pr pr = card.pr().get();
            boolean big = pr.changedLines() > rules.prMaxLines();
            boolean outside = "failure".equals(pr.checks().get(rules.scopeCheck()));
            if (big || outside) {
                return Optional.of(new Trigger("Расползся", lastAt == null ? now : lastAt, "решить: разбить PR или разрешить выход за периметр",
                        big ? "PR #" + pr.number() + ": " + pr.changedLines() + " строк при норме " + rules.prMaxLines()
                                : "PR #" + pr.number() + " трогает файлы вне периметра (" + rules.scopeCheck() + ")"));
            }
        }
        // 6. Ждёт человека
        Instant waitingDeadline = lastAt == null ? null : rules.calendar().plusWorkingDays(lastAt, rules.waitingHumanDays());
        if (WAITING.contains(status) && lastAt != null && now.isAfter(waitingDeadline)) {
            return Optional.of(new Trigger("Ждёт человека", waitingDeadline,
                    status.equals("На ревью") ? "сделать ревью PR этой карточки" : "утвердить или отклонить то, что ждёт в карточке", where));
        }
        return Optional.empty();
    }

    /** Время последнего комментария системы о застревании (с этой причиной или любой, если {@code reason} пусто). */
    private static Optional<Instant> lastStuckComment(Card card, String reason) {
        return card.events().stream().filter(e -> e.system() && e.kind().equals("comment") && e.text().startsWith(MARKER)
                && (reason == null || e.text().startsWith(MARKER + reason + " -->"))).map(Event::at).max(Comparator.naturalOrder());
    }

    /** Пять пунктов ТЗ по порядку; над ними — что нужно от человека (требование владельца к демо). */
    static String comment(Card card, Trigger t, Rules rules) {
        String attempts = card.field(BoardPlan.ATTEMPTS) == null ? "не считались" : card.field(BoardPlan.ATTEMPTS);
        String checks = card.events().stream().filter(e -> e.kind().equals("check")).reduce((a, b) -> b)
                .map(e -> ", последняя проверка — " + e.text() + " " + TIME.format(e.at())).orElse("");
        String links = card.pr().map(p -> "PR #" + p.number()).orElse("PR нет") + "; журнал синхронизации: "
                + (rules.journalUrl().isBlank() ? "в job summary запуска" : rules.journalUrl());
        return MARKER + t.reason() + " -->\n**Застрял: " + t.reason() + ".** Нужно от " + (rules.human().isBlank() ? "человека" : "@" + rules.human())
                + ": " + t.ask() + ".\n\n1. Что агент пытался сделать: " + card.title() + ".\n2. Где остановился: " + t.where() + ".\n3. Что уже пробовал: попыток — "
                + attempts + checks + ".\n4. Что нужно от человека: " + t.ask() + ".\n5. Ссылки: " + links + ".\n\nСнять «Застрял» может человек "
                + "(сменить статус) или прошедшая проверка; по таймеру система его не снимает.\n";
    }

    private static String kind(Event e) {
        return switch (e.kind()) {
            case "comment" -> "комментарий " + e.author();
            case "commit" -> "коммит";
            case "check" -> "проверка (" + e.text() + ")";
            case "created" -> "карточка создана";
            default -> e.kind();
        };
    }

    private static double number(String value) {
        if (value == null || value.isBlank()) {
            return 0;
        }
        return Double.parseDouble(value);
    }
}
