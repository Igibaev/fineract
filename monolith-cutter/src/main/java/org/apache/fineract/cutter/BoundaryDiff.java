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

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Новые связи через границу: есть в карте кандидата ({@code head}) и нет в карте базы. Связь сравнивается по концам, виду
 * и происхождению, без строки кода: сдвиг строк новой связью не считается. Решение 0002.
 */
public final class BoundaryDiff {

    static final String LIMITS = "Правило не точнее карты: чего нет в карте (вызовы методов, сгенерированный код, SQL из частей строки, "
            + "новый конвейер команд), того правило не увидит. Решение 0002.";

    private BoundaryDiff() {}

    public static List<CodeMap.Edge> newCrossings(MapFile base, MapFile head, Boundary boundary) {
        Set<String> old = base.edges().stream().filter(boundary::crosses).map(BoundaryDiff::key).collect(Collectors.toSet());
        return head.edges().stream().filter(boundary::crosses).filter(e -> !old.contains(key(e))).toList();
    }

    private static String key(CodeMap.Edge e) {
        return String.join("\u0001", e.from(), e.to(), e.kind(), e.origin().name());
    }

    static String direction(CodeMap.Edge e, Boundary boundary) {
        return boundary.inside(e.to()).orElse(false) ? "внутрь" : "наружу";
    }

    /** Число связей через границу по виду и направлению: {@code вид, направление -> число}. */
    public static Map<String, Integer> crossingsByKind(MapFile map, Boundary boundary) {
        Map<String, Integer> result = new TreeMap<>();
        map.edges().stream().filter(boundary::crosses).forEach(e -> result.merge(e.kind() + ", " + direction(e, boundary), 1, Integer::sum));
        return result;
    }

    public static String report(MapFile base, MapFile head, Boundary boundary) {
        List<CodeMap.Edge> found = newCrossings(base, head, boundary);
        StringBuilder md = new StringBuilder("### Граница куска `" + boundary.piece() + "`\n\n");
        md.append("Статус границы: `").append(boundary.status()).append("`")
                .append(boundary.status().equals("approved") ? ".\n\n" : " — правило работает как отчёт и ничего не блокирует.\n\n");
        md.append("База `").append(base.commit()).append("`, кандидат `").append(head.commit()).append("`. Новых связей через границу: ")
                .append(found.size()).append(".\n\n");
        if (!found.isEmpty()) {
            md.append("| Вид | Направление | Откуда | Куда | Где в коде |\n|---|---|---|---|---|\n");
            for (CodeMap.Edge e : found) {
                md.append("| ").append(e.kind()).append(" (").append(e.origin().name().toLowerCase(java.util.Locale.ROOT)).append(") | ")
                        .append(direction(e, boundary)).append(" | `").append(e.from()).append("` | `").append(e.to()).append("` | `")
                        .append(e.path()).append(':').append(e.line()).append("` |\n");
            }
            md.append('\n');
        }
        List<String> mismatches = boundary.mismatches(head);
        md.append("Расхождения файла границы с картой кандидата: ").append(mismatches.isEmpty() ? "нет" : mismatches.size()).append(".\n");
        mismatches.forEach(m -> md.append("- ").append(m).append('\n'));
        md.append("\nВсе связи через границу в карте кандидата, по видам: ");
        md.append(crossingsByKind(head, boundary).entrySet().stream().map(e -> e.getKey() + ": " + e.getValue())
                .collect(Collectors.joining("; "))).append(".\n\n");
        md.append("> ").append(LIMITS).append('\n');
        return md.toString();
    }
}
