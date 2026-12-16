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

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/** Общие помощники тестов: учебный монолит из ресурсов и краткая запись связей. */
final class FixtureTest {

    static final String PIECE = "demo.loan";
    static final String COMMIT = "0000000000000000000000000000000000000000";

    private FixtureTest() {}

    static Path fixture() {
        try {
            return Path.of(FixtureTest.class.getResource("/fixture").toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    static Path resource(String name) {
        try {
            return Path.of(FixtureTest.class.getResource(name).toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Копия учебного монолита во временный каталог, чтобы засевать дефекты. */
    static Path copyFixture(Path target) throws IOException {
        return copy(fixture(), target);
    }

    /** Копия каталога учебного монолита во временный каталог. */
    static Path copy(Path source, Path target) throws IOException {
        try (Stream<Path> walk = Files.walk(source)) {
            walk.forEach(from -> {
                Path to = target.resolve(source.relativize(from).toString());
                try {
                    if (Files.isDirectory(from)) {
                        Files.createDirectories(to);
                    } else {
                        Files.copy(from, to);
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        }
        return target;
    }

    /** Связь одной строкой: {@code вид from -> to (происхождение)}. */
    static String brief(CodeMap.Edge edge) {
        return edge.kind() + " " + edge.from() + " -> " + edge.to() + " (" + edge.origin().name().toLowerCase(java.util.Locale.ROOT) + ")";
    }

    static Set<String> edges(CodeMap map) {
        Set<String> result = new TreeSet<>();
        map.edges().forEach(e -> result.add(brief(e)));
        return result;
    }
}
