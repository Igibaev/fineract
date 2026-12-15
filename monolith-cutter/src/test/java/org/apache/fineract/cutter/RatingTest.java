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

import static org.apache.fineract.cutter.FixtureTest.PIECE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Три числа рейтинга на учебном монолите. Ожидаемые значения посчитаны руками по исходникам учебного монолита и по
 * истории, которую тест создаёт сам.
 */
class RatingTest {

    private static final String LOAN = "loan/src/main/java/demo/loan/domain/Loan.java";
    private static final String RESOURCE = "loan/src/main/java/demo/loan/api/LoanResource.java";
    private static final String REPOSITORY = "loan/src/main/java/demo/loan/domain/LoanRepository.java";
    private static final String BATCH = "ext/ops/src/main/java/demo/ops/LoanBatch.java";

    @Test
    void threeNumbersOnFixture(@TempDir Path dir) throws IOException {
        Path repo = FixtureTest.copyFixture(dir.resolve("repo"));
        git(repo, null, "init", "-q");
        // окно: 365 дней до даты коммита карты 2026-01-01
        commit(repo, "2024-12-01T00:00:00+0000", "a@example.org", "all files, before the window", ".");
        touch(repo, LOAN, RESOURCE);
        commit(repo, "2025-09-23T00:00:00+0000", "a@example.org", "two piece files", LOAN, RESOURCE);
        touch(repo, BATCH);
        commit(repo, "2025-11-12T00:00:00+0000", "b@example.org", "file outside the piece", BATCH);
        touch(repo, REPOSITORY);
        commit(repo, "2025-12-22T00:00:00+0000", "B@example.org", "piece file, same author in other case", REPOSITORY);
        Files.writeString(repo.resolve("README"), "x");
        commit(repo, "2026-01-01T00:00:00+0000", "c@example.org", "map commit, no piece file", "README");
        String head = git(repo, null, "rev-parse", "HEAD").trim();

        Path mapFile = dir.resolve("map.json");
        Files.writeString(mapFile, MapBuilder.build(repo, PIECE, head).toJson());
        Rating rating = Rating.of(MapFile.read(mapFile), repo);

        // REST: GET /v1/loans и POST /v1/loans/{id}/repay; таблица m_demo_loan
        assertEquals(2, rating.value("load", "rest_endpoints"));
        assertEquals(1, rating.value("load", "tables"));
        // коммиты окна с файлом куска: "two piece files" и "piece file"; авторы a и b (адрес без учёта регистра)
        assertEquals(2, rating.value("change_frequency", "commits"));
        assertEquals(2, rating.value("change_frequency", "authors"));
        // CreateLoanHandler -> LoanRepository
        assertEquals(1, rating.value("separability", "depends_on_in"));
        // LoanResource -> CommandWrapperBuilder, RepayLoanHandler -> CommandType
        assertEquals(2, rating.value("separability", "depends_on_out"));
        // LoanSqlJob пишет UPDATE m_demo_loan
        assertEquals(1, rating.value("separability", "foreign_table_writes"));
        // LOAN:CREATE обрабатывает demo.ops.CreateLoanHandler
        assertEquals(1, rating.value("separability", "commands_handled_outside"));

        String json = rating.toJson();
        for (String expected : List.of("\"load_source\" : \"static\"", "\"history\" : \"upstream-apache\"", "\"formula\"", "\"inputs\"",
                "demo.ops.LoanSqlJob -> table:m_demo_loan")) {
            assertTrue(json.contains(expected), expected);
        }
        assertTrue(rating.toMarkdown().contains("| Частота изменений | commits = 2, authors = 2 |"), rating.toMarkdown());
    }

    @Test
    void shallowCloneStopsWithClearError(@TempDir Path dir) throws IOException {
        Path origin = FixtureTest.copyFixture(dir.resolve("origin"));
        git(origin, null, "init", "-q");
        commit(origin, "2025-01-01T00:00:00+0000", "a@example.org", "one", ".");
        touch(origin, LOAN);
        commit(origin, "2025-02-01T00:00:00+0000", "a@example.org", "two", LOAN);
        Path clone = dir.resolve("clone");
        git(dir, null, "clone", "-q", "--depth", "1", origin.toUri().toString(), clone.toString());
        String head = git(clone, null, "rev-parse", "HEAD").trim();
        Path mapFile = dir.resolve("map.json");
        Files.writeString(mapFile, MapBuilder.build(clone, PIECE, head).toJson());

        IOException error = assertThrows(IOException.class, () -> Rating.of(MapFile.read(mapFile), clone));
        assertTrue(error.getMessage().contains("shallow"), error.getMessage());
    }

    private static void touch(Path repo, String... files) throws IOException {
        for (String file : files) {
            Files.writeString(repo.resolve(file), "\n// changed\n", StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.APPEND);
        }
    }

    private static void commit(Path repo, String date, String email, String message, String... paths) throws IOException {
        List<String> add = new ArrayList<>(List.of("add"));
        add.addAll(List.of(paths));
        git(repo, null, add.toArray(String[]::new));
        git(repo, Map.of("GIT_AUTHOR_DATE", date, "GIT_COMMITTER_DATE", date, "GIT_AUTHOR_EMAIL", email), "commit", "-q", "-m", message);
    }

    static String git(Path dir, Map<String, String> env, String... args) throws IOException {
        List<String> command = new ArrayList<>(List.of("git", "-C", dir.toString()));
        command.addAll(List.of(args));
        ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().putAll(Map.of("GIT_AUTHOR_NAME", "t", "GIT_COMMITTER_NAME", "t", "GIT_AUTHOR_EMAIL", "t@example.org",
                "GIT_COMMITTER_EMAIL", "t@example.org", "GIT_CONFIG_NOSYSTEM", "1", "HOME", dir.toString()));
        if (env != null) {
            builder.environment().putAll(env);
        }
        Process process = builder.start();
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        try {
            if (process.waitFor() != 0) {
                throw new IOException("git " + String.join(" ", args) + ": " + out);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        }
        return out;
    }
}
