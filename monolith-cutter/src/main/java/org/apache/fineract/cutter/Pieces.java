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

import java.util.Comparator;
import java.util.List;

/**
 * Деление монолита на куски. Кусок по умолчанию — «ключ фичи»: первые {@code piece_depth} сегментов пакета после
 * корневого пакета, как в {@code AllModulesCrossFeatureBoundaryTest}. Утверждённая граница важнее: класс из её пакета
 * относится к ней. Класс прямо в корневом пакете — кусок {@code (root)}, вне корневого пакета — {@code ~} и первые три
 * сегмента пакета. Каждый пакет попадает ровно в один кусок.
 */
public final class Pieces {

    public static final String ROOT = "(root)";

    private final String root;
    private final int depth;
    private final List<String> approved;

    public Pieces(CutterConfig config) {
        this.root = config.rootPackage();
        this.depth = config.pieceDepth();
        this.approved = config.approvedBoundaries().stream().map(Boundary::piece).sorted(Comparator.comparingInt(String::length).reversed()
                .thenComparing(Comparator.naturalOrder())).toList();
    }

    /** Кусок пакета. */
    public String ofPackage(String pkg) {
        for (String boundary : approved) {
            if (pkg.equals(boundary) || pkg.startsWith(boundary + ".")) {
                return relative(boundary);
            }
        }
        if (pkg.equals(root)) {
            return ROOT;
        }
        if (!pkg.startsWith(root + ".")) {
            return "~" + String.join(".", first(pkg.split("\\."), 3));
        }
        return String.join(".", first(relative(pkg).split("\\."), depth));
    }

    /** Пакет куска относительно корня; для куска вне корня — как есть. */
    private String relative(String pkg) {
        return pkg.startsWith(root + ".") ? pkg.substring(root.length() + 1) : pkg;
    }

    private static List<String> first(String[] parts, int n) {
        return List.of(parts).subList(0, Math.min(n, parts.length));
    }
}
