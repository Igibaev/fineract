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

import static org.apache.fineract.cutter.RatingTest.commit;
import static org.apache.fineract.cutter.RatingTest.git;
import static org.apache.fineract.cutter.RatingTest.touch;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * T3.3, история git в карте всего монолита: число коммитов и авторов у файла и связь {@code changes_with}. История
 * создаётся тестом, ожидания посчитаны руками по ней.
 */
class HistoryTest {

    private static final String LOAN = "loan/src/main/java/demo/loan/Loan.java";
    private static final String RESOURCE = "loan/src/main/java/demo/loan/LoanResource.java";
    private static final String ARREARS = "loan/src/main/java/demo/loan/ArrearsService.java";
    private static final String[] BIG = { LOAN, ARREARS, "ops/src/main/java/demo/ops/Report.java", "acct/src/main/java/demo/acct/Journal.java",
            "acct/src/main/java/demo/acct/JournalWriter.java", "ops/src/main/java/demo/ops/night/NightJob.java" };

    private static String history(Path dir) throws IOException {
        Path repo = FixtureTest.copy(WholeMapTest.whole(), dir.resolve("repo"));
        git(repo, null, "init", "-q");
        commit(repo, "2024-12-01T00:00:00+0000", "a@example.org", "all files, before the window", ".");
        touch(repo, LOAN, RESOURCE);
        commit(repo, "2025-06-01T00:00:00+0000", "a@example.org", "loan and resource", LOAN, RESOURCE);
        touch(repo, LOAN, RESOURCE);
        commit(repo, "2025-08-01T00:00:00+0000", "b@example.org", "loan and resource again", LOAN, RESOURCE);
        touch(repo, BIG);
        commit(repo, "2025-09-01T00:00:00+0000", "c@example.org", "six files, over max_files_per_commit 5", BIG);
        touch(repo, BIG);
        commit(repo, "2025-10-01T00:00:00+0000", "c@example.org", "six files again", BIG);
        Files.writeString(repo.resolve("README"), "x");
        commit(repo, "2026-01-01T00:00:00+0000", "d@example.org", "map commit", "README");
        return git(repo, null, "rev-parse", "HEAD").trim();
    }

    private static CutterConfig withMaxFiles(int max) throws IOException {
        CutterConfig base = WholeMapTest.config();
        ObjectNode raw = base.raw().deepCopy();
        ((ObjectNode) raw.path("history")).put("max_files_per_commit", max);
        return new CutterConfig(base.rootPackage(), base.pieceDepth(), base.excludeModules(), base.hiddenPackages(), base.approvedBoundaries(),
                raw);
    }

    @Test
    void commitsAuthorsAndChangesWith(@TempDir Path dir) throws IOException {
        String head = history(dir);
        CodeMap map = MapBuilder.buildWhole(dir.resolve("repo"), WholeMapTest.config(), head, true);
        Map<String, String> commits = new TreeMap<>();
        Map<String, String> authors = new TreeMap<>();
        map.nodes().stream().filter(n -> n.attrs().containsKey("commits") && !n.attrs().get("commits").equals("0")).forEach(n -> {
            commits.put(n.id(), n.attrs().get("commits"));
            authors.put(n.id(), n.attrs().get("authors"));
        });
        // Loan: 06, 08, 09, 10 — четыре коммита, авторы a, b, c; LoanResource: 06, 08 — a, b; файлы BIG: 09 и 10 — c
        assertEquals("4", commits.get("class:demo.loan.Loan"));
        assertEquals("3", authors.get("class:demo.loan.Loan"));
        assertEquals("2", commits.get("class:demo.loan.LoanResource"));
        assertEquals("2", authors.get("class:demo.loan.LoanResource"));
        assertEquals("2", commits.get("class:demo.loan.ArrearsService"));
        assertEquals("1", authors.get("class:demo.loan.ArrearsService"));
        assertEquals(7, commits.size()); // Loan, LoanResource и ещё пять файлов BIG без Loan: 2 + 5
        // вместе дважды меняются только Loan и LoanResource; коммиты по 6 файлов пропущены (порог 5)
        assertEquals(Set.of("changes_with class:demo.loan.Loan -> class:demo.loan.LoanResource (history)"), changesWith(map));
    }

    @Test
    void seededDefectWithoutBigCommitFilterAddsPairs(@TempDir Path dir) throws IOException {
        String head = history(dir);
        CodeMap map = MapBuilder.buildWhole(dir.resolve("repo"), withMaxFiles(10), head, true);
        // без фильтра пары из двух коммитов по 6 файлов дают 15 связей; плюс Loan—LoanResource
        assertEquals(16, changesWith(map).size());
    }

    @Test
    void shallowCloneStops(@TempDir Path dir) throws IOException {
        history(dir);
        Path clone = dir.resolve("clone");
        git(dir, null, "clone", "-q", "--depth", "1", dir.resolve("repo").toUri().toString(), clone.toString());
        String head = git(clone, null, "rev-parse", "HEAD").trim();
        IOException error = assertThrows(IOException.class, () -> MapBuilder.buildWhole(clone, WholeMapTest.config(), head, true));
        assertTrue(error.getMessage().contains("shallow"), error.getMessage());
    }

    private static Set<String> changesWith(CodeMap map) {
        Set<String> result = new TreeSet<>();
        map.edges().stream().filter(e -> e.kind().equals("changes_with")).forEach(e -> result.add(FixtureTest.brief(e)));
        return result;
    }
}
