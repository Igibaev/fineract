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
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Деление монолита на куски. Кусок по умолчанию — «ключ фичи»: первые {@code piece_depth} сегментов пакета после
 * корневого пакета, как в {@code AllModulesCrossFeatureBoundaryTest}. Утверждённая граница важнее: класс из её пакета
 * относится к ней. Класс прямо в корневом пакете — кусок {@code (root)}, вне корневого пакета — {@code ~} и первые три
 * сегмента пакета. Каждый пакет попадает ровно в один кусок.
 *
 * <p>
 * Фича, разложенная прямо по слоям ({@code investor.api}, {@code investor.service}, {@code investor.domain}), — один
 * кусок: если прямо внутри пакета первого уровня лежит хотя бы один пакет из {@code layer_packages}, ключ — этот пакет
 * первого уровня, а не первые {@code piece_depth} сегментов. Иначе деление по глубине резало бы фичу по слоям.
 */
public final class Pieces {

    public static final String ROOT = "(root)";

    private final String root;
    private final int depth;
    private final List<String> approved;
    private final Set<String> layered = new TreeSet<>();

    /** {@code packages} — все пакеты монолита: по ним видно, какие пакеты первого уровня разложены по слоям. */
    public Pieces(CutterConfig config, Collection<String> packages) {
        this.root = config.rootPackage();
        this.depth = config.pieceDepth();
        JsonNode layers = config.raw().path("layer_packages");
        if (!layers.isArray()) {
            throw new IllegalArgumentException("cutter.yaml: no list layer_packages (may be empty)");
        }
        Set<String> layerNames = new TreeSet<>();
        layers.forEach(l -> layerNames.add(l.asText()));
        for (String pkg : packages) {
            if (pkg.startsWith(root + ".")) {
                String[] parts = relative(pkg).split("\\.");
                if (parts.length == 2 && layerNames.contains(parts[1])) {
                    layered.add(parts[0]);
                }
            }
        }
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
        String[] parts = relative(pkg).split("\\.");
        return layered.contains(parts[0]) ? parts[0] : String.join(".", first(parts, depth));
    }

    /** Пакет куска относительно корня; для куска вне корня — как есть. */
    private String relative(String pkg) {
        return pkg.startsWith(root + ".") ? pkg.substring(root.length() + 1) : pkg;
    }

    private static List<String> first(String[] parts, int n) {
        return List.of(parts).subList(0, Math.min(n, parts.length));
    }
}
