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

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Синхронизация доски как чистая функция (срез 4, 4б): (что должно быть, что есть на доске) → список действий. Памяти
 * между запусками нет: очерёдность, блокировки и статусы вычисляются заново при каждом запуске (принцип 1 ТЗ).
 *
 * <p>
 * Модель по разделу «Доска GitHub» ТЗ: родительский issue — сервис-кандидат, дочерние — шаги пути; порядок шагов —
 * связь blocked by на предыдущий шаг; карточки только на ближайшие {@code lookahead} шагов начиная с текущего. Текущий
 * шаг — первый, чья карточка не «Готово». Статусы, которые ставят люди и агенты, система не трогает, кроме двух
 * переходов: карточка текущего шага из «Предложено» становится «Готово к работе» (блокирующий шаг закрыт), и застревание
 * (класс {@code Stuck}). Расход сервиса — сумма «Расход» его шагов.
 *
 * <p>
 * Действия ссылаются на карточки ключами ({@code loanaccount}, {@code loanaccount#2}), а не номерами issue: номер
 * появляется только после создания. Порядок действий такой, что любой их префикс — допустимое состояние, и следующий
 * запуск доводит доску до того же итога (процесс убит посреди запуска).
 */
public final class BoardPlan {

    public static final String STATUS = "Статус";
    public static final String STEP = "Шаг пути";
    public static final String EXECUTOR = "Исполнитель";
    public static final String REASON = "Причина застревания";
    public static final String ATTEMPTS = "Попытки";
    public static final String SPEND = "Расход";
    public static final String SERVICE = "Сервис";
    public static final String DONE = "Готово";
    public static final String PROPOSED = "Предложено";
    public static final String READY = "Готово к работе";

    /** Шаг пути: имя и кто делает (поле «Исполнитель»). */
    public record Step(String name, String executor) {}

    /** Сервис-кандидат: имя, заголовок и тело карточки сервиса (рейтинг и ссылка на границу). */
    public record Service(String name, String title, String body) {}

    /**
     * Что должно быть: сервисы, шаги пути, сколько шагов вперёд держать карточки и работают ли агенты. Пока агентов нет
     * ({@code agentsEnabled: false}, до ступени 4), исполнитель всех шагов — «Человек».
     */
    public record Desired(List<Service> services, List<Step> steps, int lookahead, boolean agentsEnabled) {

        String executor(Step step) {
            return agentsEnabled ? step.executor() : "Человек";
        }

        /** Значение поля «Шаг пути» для шага {@code s} (с 1): номер и имя, это и есть подпись колонки на доске. */
        public String stepLabel(int s) {
            return BoardPlan.stepLabel(s, steps.get(s - 1).name());
        }
    }

    /** «1 · Выбор куска и граница»: подпись колонки вида «Путь сервиса» и вариант поля «Шаг пути». */
    public static String stepLabel(int s, String name) {
        return s + " · " + name;
    }

    /** Событие карточки или её PR: время по GitHub, вид, автор, системное ли, текст или итог проверки. */
    public record Event(Instant at, String kind, String author, boolean system, String text) {}

    /** PR карточки: размер и итоги проверок по имени. */
    public record Pr(int number, int changedLines, Map<String, String> checks) {}

    /**
     * Карточка на доске: ключ, номер issue, заголовок и тело, значения полей, исполнители, дочерние (для сервиса), чем
     * заблокирована (номера issue), события, PR.
     */
    public record Card(String key, int number, String title, String body, Map<String, String> fields, List<String> assignees,
            Set<Integer> subIssues, Set<Integer> blockedBy, List<Event> events, Optional<Pr> pr) {

        public Card {
            fields = Map.copyOf(fields);
        }

        String field(String name) {
            return fields.get(name);
        }
    }

    /** Действие над доской. {@code key} — карточка, {@code other} — вторая карточка связи, {@code value} — значение. */
    public record Action(String kind, String key, String other, String field, String value) {

        @Override
        public String toString() {
            return kind + " " + key + (other.isEmpty() ? "" : " -> " + other) + (field.isEmpty() ? "" : " [" + field + "]")
                    + (value.isEmpty() || kind.equals("create_issue") || kind.equals("update_body") || kind.equals("comment") ? ""
                            : " = " + value);
        }
    }

    static Action create(String key, String title, String body) {
        return new Action("create_issue", key, "", title, body);
    }

    static Action body(String key, String title, String body) {
        return new Action("update_body", key, "", title, body);
    }

    static Action subIssue(String parent, String child) {
        return new Action("add_sub_issue", parent, child, "", "");
    }

    static Action blockedBy(String key, String blocker) {
        return new Action("add_blocked_by", key, blocker, "", "");
    }

    static Action set(String key, String field, String value) {
        return new Action("set_field", key, "", field, value);
    }

    static Action assign(String key, String login) {
        return new Action("assign", key, "", "", login);
    }

    static Action comment(String key, String body) {
        return new Action("comment", key, "", "", body);
    }

    private BoardPlan() {}

    public static String serviceMarker(String service) {
        return "<!-- cutter:service=" + service + " -->";
    }

    public static String stepMarker(String service, int step) {
        return "<!-- cutter:service=" + service + ";step=" + step + " -->";
    }

    public static String stepKey(String service, int step) {
        return service + "#" + step;
    }

    public static String stepTitle(String service, int step, Step def) {
        return service + " · шаг " + step + ": " + def.name();
    }

    static String stepBody(String service, int step, String name, String executor) {
        return stepMarker(service, step) + "\n\nШаг " + step + " пути сервиса `" + service + "`: " + name + ". Кто делает: "
                + executor.toLowerCase(java.util.Locale.ROOT) + ".\n\nКарточку создала и ведёт синхронизация доски "
                + "(monolith-cutter). Ссылка на PR шага ставится в эту карточку; каждое действие агента — комментарий здесь.\n";
    }

    /**
     * План: действия, которые приводят доску к нужному состоянию на момент {@code now}. Доска уже в нужном состоянии —
     * пустой список.
     */
    public static List<Action> plan(Desired desired, Map<String, Card> board, Instant now, Stuck.Rules stuck) {
        List<Action> actions = new ArrayList<>();
        for (Service service : desired.services()) {
            plan(desired, service, board, now, stuck, actions);
        }
        return actions;
    }

    private static void plan(Desired desired, Service service, Map<String, Card> board, Instant now, Stuck.Rules stuck, List<Action> out) {
        String name = service.name();
        String parentBody = serviceMarker(name) + "\n\n" + service.body();
        Card parent = board.get(name);
        if (parent == null) {
            out.add(create(name, service.title(), parentBody));
        } else if (!parent.title().equals(service.title()) || !normalize(parent.body()).equals(normalize(parentBody))) {
            out.add(body(name, service.title(), parentBody));
        }
        int steps = desired.steps().size();
        int current = 1;
        while (current <= steps && board.containsKey(stepKey(name, current)) && DONE.equals(board.get(stepKey(name, current)).field(STATUS))) {
            current++;
        }
        // Карточки шагов: сначала создать недостающие (по порядку), потом связи, потом поля.
        int last = Math.min(steps, current + desired.lookahead() - 1);
        Set<Integer> window = new LinkedHashSet<>();
        for (int s = current; s <= last; s++) {
            window.add(s);
        }
        for (int s : window) {
            if (!board.containsKey(stepKey(name, s))) {
                Step def = desired.steps().get(s - 1);
                out.add(create(stepKey(name, s), stepTitle(name, s, def), stepBody(name, s, def.name(), desired.executor(def))));
            }
        }
        for (int s : window) {
            Card card = board.get(stepKey(name, s));
            if (parent == null || card == null || !parent.subIssues().contains(card.number())) {
                out.add(subIssue(name, stepKey(name, s)));
            }
            if (s > 1) {
                Card blocker = board.get(stepKey(name, s - 1));
                if (card == null || blocker == null || !card.blockedBy().contains(blocker.number())) {
                    out.add(blockedBy(stepKey(name, s), stepKey(name, s - 1)));
                }
            }
        }
        for (int s : window) {
            Card card = board.get(stepKey(name, s));
            Map<String, String> fields = card == null ? Map.of() : card.fields();
            Step def = desired.steps().get(s - 1);
            want(out, stepKey(name, s), fields, SERVICE, name);
            want(out, stepKey(name, s), fields, STEP, desired.stepLabel(s));
            if (fields.get(EXECUTOR) == null) {
                out.add(set(stepKey(name, s), EXECUTOR, desired.executor(def)));
            }
            String status = fields.get(STATUS);
            if (status == null) {
                out.add(set(stepKey(name, s), STATUS, s == current ? READY : PROPOSED));
            } else if (s == current && status.equals(PROPOSED)) {
                out.add(set(stepKey(name, s), STATUS, READY));
            }
            if (card != null) {
                Stuck.check(card, now, stuck).forEach(out::add);
            }
        }
        // Карточка сервиса: поля и расход по шагам.
        Map<String, String> fields = parent == null ? Map.of() : parent.fields();
        want(out, name, fields, SERVICE, name);
        want(out, name, fields, STEP, desired.stepLabel(Math.min(current, steps)));
        if (fields.get(STATUS) == null) {
            out.add(set(name, STATUS, PROPOSED));
        }
        if (fields.get(EXECUTOR) == null) {
            out.add(set(name, EXECUTOR, "Человек"));
        }
        spend(name, board).ifPresent(total -> want(out, name, fields, SPEND, total));
    }

    /** Сумма поля «Расход» по карточкам шагов сервиса; ни у одной нет значения — пусто. */
    static Optional<String> spend(String service, Map<String, Card> board) {
        double total = 0;
        boolean any = false;
        for (Card card : board.values()) {
            String value = card.field(SPEND);
            if (card.key().startsWith(service + "#") && value != null && !value.isBlank()) {
                total += Double.parseDouble(value);
                any = true;
            }
        }
        return any ? Optional.of(number(total)) : Optional.empty();
    }

    static String number(double value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value);
    }

    private static void want(List<Action> out, String key, Map<String, String> fields, String field, String value) {
        if (!same(fields.get(field), value)) {
            out.add(set(key, field, value));
        }
    }

    static boolean same(String current, String wanted) {
        if (current == null) {
            return false;
        }
        if (current.equals(wanted)) {
            return true;
        }
        try {
            return Double.parseDouble(current) == Double.parseDouble(wanted);
        } catch (NumberFormatException e) {
            return false;
        }
    }

    static String normalize(String text) {
        return text.replace("\r\n", "\n").strip();
    }

    /** Порядок полей в карточке не важен; копия с новым значением поля. */
    static Map<String, String> with(Map<String, String> fields, String field, String value) {
        Map<String, String> copy = new LinkedHashMap<>(fields);
        if (value == null) {
            copy.remove(field);
        } else {
            copy.put(field, value);
        }
        return copy;
    }
}
