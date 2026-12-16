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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Проверка границ в PR (срез 4, 4а): новые связи через границы из файлов решений между картой базы и картой кандидата
 * слияния, и текст комментария для человека. Чистая функция: GitHub здесь не вызывается.
 *
 * <p>
 * Статусы: PASS — новых связей нет; FAIL — есть; BLOCKED — нет кандидата слияния (конфликт с базой); INVALID — сбой самого
 * инструмента (карта не построилась, нет файлов границ) или результат не от того коммита. Итог проверки на GitHub в режиме
 * ступени 2 ({@code blocking: false}) для FAIL и BLOCKED — {@code neutral}, а не {@code failure}: комментарий слияние не
 * блокирует (принцип 12 ТЗ). INVALID — всегда {@code failure}: сломанная проверка не должна выглядеть как работающая.
 * PASS — всегда {@code success}.
 *
 * <p>
 * Имена классов, таблиц, путей и кусков приходят из кода PR: в тексте комментария они экранируются ({@link #code},
 * {@link #text}), а пути в ссылках кодируются, чтобы чужой PR не вставил ссылку, картинку или упоминание.
 */
public final class PrCheck {

    public static final String MARKER = "<!-- cutter:boundary-check -->";
    static final int MAX_ROWS = 30;
    static final String LIMITS = "Ограничения: правило не точнее карты — вызовы методов, сгенерированный код и SQL из частей строки "
            + "не видны (решение 0002).";

    public enum Status {
        PASS, FAIL, BLOCKED, INVALID
    }

    /** Итог: статус, итог проверки GitHub, текст комментария (пусто — комментарий не нужен) и сводка для job summary. */
    public record Result(Status status, String conclusion, String comment, String summary) {}

    /** Куда вести ссылки «где в коде»: репозиторий и коммит кандидата. */
    public record Links(String repo, String sha) {

        String at(CodeMap.Edge e) {
            String path = java.util.Arrays.stream(e.path().split("/"))
                    .map(seg -> java.net.URLEncoder.encode(seg, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20"))
                    .collect(Collectors.joining("/"));
            return "[" + text(e.path() + ":" + e.line()) + "](https://github.com/" + repo + "/blob/" + sha + "/" + path + "#L" + e.line() + ")";
        }
    }

    private PrCheck() {}

    private static String conclusion(Status status, boolean blocking) {
        return switch (status) {
            case PASS -> "success";
            case INVALID -> "failure";
            case FAIL, BLOCKED -> blocking ? "failure" : "neutral";
        };
    }

    public static Result evaluate(MapFile base, MapFile head, List<Boundary> boundaries, boolean blocking, Links links) {
        Map<String, CodeMap.Edge> found = new LinkedHashMap<>();
        Map<String, Boundary> boundaryOf = new LinkedHashMap<>();
        for (Boundary boundary : boundaries) {
            for (CodeMap.Edge e : BoundaryDiff.newCrossings(base, head, boundary)) {
                String key = e.from() + "\u0001" + e.to() + "\u0001" + e.kind();
                found.putIfAbsent(key, e);
                boundaryOf.putIfAbsent(key, boundary);
            }
        }
        if (found.isEmpty()) {
            String summary = "### Проверка границ: PASS\n\nНовых связей через границы нет. База `" + base.commit() + "`, кандидат `"
                    + head.commit() + "`.\n";
            return new Result(Status.PASS, conclusion(Status.PASS, blocking), "", summary);
        }
        List<CodeMap.Edge> edges = new ArrayList<>(found.values());
        edges.sort(Comparator.comparing(CodeMap.Edge::path).thenComparingInt(CodeMap.Edge::line).thenComparing(CodeMap.Edge::from)
                .thenComparing(CodeMap.Edge::to));
        // пары кусков без учёта направления — для первой фразы; стрелки схемы — с направлением
        Map<String, Integer> pairs = new TreeMap<>();
        Map<String, Integer> arrows = new TreeMap<>();
        for (CodeMap.Edge e : edges) {
            String from = pieceOf(e.from(), head, base);
            String to = pieceOf(e.to(), head, base);
            pairs.merge(from.compareTo(to) <= 0 ? from + "\u0001" + to : to + "\u0001" + from, 1, Integer::sum);
            arrows.merge(from + "\u0001" + to, 1, Integer::sum);
        }
        StringBuilder md = new StringBuilder(MARKER).append('\n');
        md.append(sentence(edges.size(), pairs)).append("\n\n");
        md.append("```mermaid\nflowchart LR\n");
        arrows.forEach((arrow, n) -> {
            String[] ends = arrow.split("\u0001");
            md.append("  ").append(mermaidId(ends[0])).append("[\"").append(mermaidLabel(ends[0])).append("\"] -->|\"").append(linksNominative(n))
                    .append("\"| ").append(mermaidId(ends[1])).append("[\"").append(mermaidLabel(ends[1])).append("\"]\n");
        });
        md.append("```\n\n");
        boundaries.stream().filter(b -> boundaryOf.containsValue(b)).forEach(b -> md.append(mode(b, blocking)).append('\n'));
        md.append('\n');
        String header = "| Что | Откуда | Куда | Где в коде |\n|---|---|---|---|\n";
        StringBuilder all = new StringBuilder(header);
        md.append(header);
        for (int i = 0; i < edges.size(); i++) {
            CodeMap.Edge e = edges.get(i);
            String row = "| " + what(e) + " | " + node(e.from()) + " | " + node(e.to()) + " | " + links.at(e) + " |\n";
            all.append(row);
            if (i < MAX_ROWS) {
                md.append(row);
            }
        }
        if (edges.size() > MAX_ROWS) {
            int rest = edges.size() - MAX_ROWS;
            md.append("\nИ ещё ").append(rest).append(' ').append(plural(rest, "связь", "связи", "связей"))
                    .append(" — полный список в job summary проверки.\n");
        }
        md.append('\n').append(LIMITS).append('\n');
        String summary = "### Проверка границ: FAIL\n\n" + sentence(edges.size(), pairs) + "\n\nБаза `" + base.commit() + "`, кандидат `"
                + head.commit() + "`.\n\n" + all + "\n" + LIMITS + "\n";
        return new Result(Status.FAIL, conclusion(Status.FAIL, blocking), md.toString(), summary);
    }

    /** Нет кандидата слияния: это не «нарушений нет». Комментарий говорит об этом прямо. */
    public static Result blocked(String reason, boolean blocking) {
        String text = "Проверку границ на этом коммите выполнить не удалось: " + reason + ". Это не значит, что новых связей нет: "
                + "нужен повторный запуск или разбор причины в логе проверки.";
        return new Result(Status.BLOCKED, conclusion(Status.BLOCKED, blocking), MARKER + "\n" + text + "\n\n" + LIMITS + "\n",
                "### Проверка границ: BLOCKED\n\n" + text + "\n");
    }

    /** Сбой инструмента или результат не от того коммита: комментарий не трогается, итог проверки — INVALID, {@code failure}. */
    public static Result invalid(String reason, boolean blocking) {
        return new Result(Status.INVALID, conclusion(Status.INVALID, blocking), "", "### Проверка границ: INVALID\n\n" + reason + "\n");
    }

    /** Текст для снятого комментария: прежний текст зачёркнут, сверху — что новых связей больше нет. */
    static String resolved(String old, String commit) {
        String body = old.startsWith(MARKER) ? old.substring(MARKER.length()).strip() : old.strip();
        StringBuilder md = new StringBuilder(MARKER).append("\n**Снято.** На коммите `").append(commit)
                .append("` новых связей через границы нет.\n\n<details><summary>Прежний текст</summary>\n\n");
        body.lines().forEach(l -> md.append(l.isBlank() || l.startsWith("|") || l.startsWith("```") || l.startsWith("  ") ? l : "~~" + l + "~~")
                .append('\n'));
        return md.append("\n</details>\n").toString();
    }

    private static String sentence(int total, Map<String, Integer> pairs) {
        if (pairs.size() == 1) {
            String[] p = pairs.keySet().iterator().next().split("\u0001");
            return "Этот PR добавляет " + links(total) + " между кусками " + code(p[0]) + " и " + code(p[1]) + ".";
        }
        return "Этот PR добавляет " + links(total) + " между кусками: " + pairs.entrySet().stream().map(e -> {
            String[] p = e.getKey().split("\u0001");
            return code(p[0]) + " и " + code(p[1]) + " — " + e.getValue();
        }).collect(Collectors.joining(", ")) + ".";
    }

    private static String mode(Boundary b, boolean blocking) {
        String state = b.status().equals("approved") ? "утверждена" : "черновик, ещё не утверждена владельцем";
        return "Граница куска " + code(b.piece()) + " — " + state + ". " + (blocking ? "Проверка блокирует слияние." : "Проверка только сообщает и слияние не блокирует.");
    }

    /** Кусок узла по атрибуту {@code piece} карты кандидата, затем базы. */
    private static String pieceOf(String id, MapFile head, MapFile base) {
        for (MapFile map : List.of(head, base)) {
            CodeMap.Node n = map.nodes().get(id);
            if (n != null && n.attrs().containsKey("piece")) {
                return n.attrs().get("piece");
            }
        }
        return "вне кусков";
    }

    /** Код в обратных кавычках: обратная кавычка и черта таблицы внутри не сломают разметку. */
    static String code(String value) {
        return "`" + value.replace("`", "'").replace("|", "\\|").replaceAll("[\\r\\n]", " ") + "`";
    }

    /** Обычный текст: служебные знаки Markdown и {@code @} экранируются, ссылка, картинка и упоминание не получатся. */
    static String text(String value) {
        return value.replaceAll("[\\r\\n]", " ").replaceAll("([\\\\`*_\\[\\]()<>#|!~@{}])", "\\\\$1");
    }

    /** Подпись узла Mermaid: только буквы, цифры, точка, дефис и подчёркивание. */
    private static String mermaidLabel(String piece) {
        return piece.replaceAll("[^\\p{L}\\p{N}._ -]", "_");
    }

    private static String mermaidId(String piece) {
        return piece.replaceAll("[^A-Za-z0-9_]", "_");
    }

    private static String what(CodeMap.Edge e) {
        boolean suspected = e.origin() == CodeMap.Origin.SUSPECTED;
        return switch (e.kind()) {
            case "depends_on" -> "использует класс";
            case "injects" -> suspected ? "может получить реализацию через Spring (одна из " + e.attrs().getOrDefault("candidates", "?") + ")"
                    : "получает реализацию через Spring";
            case "accesses_table" -> "пишет в таблицу через чужой репозиторий";
            case "maps_table" -> "сущность лежит на таблице";
            case "sql_write" -> "пишет в таблицу SQL-строкой (подозрение)";
            case "sql_read" -> "читает таблицу SQL-строкой (подозрение)";
            case "dispatches_command" -> "отправляет команду";
            case "handled_by" -> "команду обрабатывает класс";
            case "dynamic_lookup" -> "находит класс по имени (подозрение)";
            default -> e.kind() + (suspected ? " (подозрение)" : "");
        };
    }

    /** Узел для таблицы: класс — простым именем (путь виден в ссылке «где в коде»), таблица и команда — с видом. */
    private static String node(String id) {
        int colon = id.indexOf(':');
        String kind = id.substring(0, colon);
        String rest = id.substring(colon + 1);
        return switch (kind) {
            case "table" -> "таблица " + code(rest);
            case "command", "typed_command" -> "команда " + code(rest);
            case "class" -> code(rest.substring(rest.lastIndexOf('.') + 1));
            default -> code(rest);
        };
    }

    /** «1 новую связь», «2 новые связи», «5 новых связей» — после глагола «добавляет». */
    static String links(int n) {
        return n + " " + plural(n, "новую связь", "новые связи", "новых связей");
    }

    /** «1 новая связь», «2 новые связи», «5 новых связей» — подпись стрелки. */
    static String linksNominative(int n) {
        return n + " " + plural(n, "новая связь", "новые связи", "новых связей");
    }

    private static String plural(int n, String one, String few, String many) {
        int mod100 = n % 100;
        int mod10 = n % 10;
        if (mod100 >= 11 && mod100 <= 14) {
            return many;
        }
        return mod10 == 1 ? one : mod10 >= 2 && mod10 <= 4 ? few : many;
    }
}
