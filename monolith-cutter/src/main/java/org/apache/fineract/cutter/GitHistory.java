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
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

/** Частота изменений файлов куска по истории git. Неполный клон — ошибка, а не обрезанный счёт. */
public final class GitHistory {

    public static final int WINDOW_DAYS = 365;

    /** Коммиты окна, затронувшие файлы куска, и число разных авторов (по адресу почты). */
    public record Changes(String until, String since, int files, List<String> commits, int authors) {}

    private GitHistory() {}

    /** Коммит окна: SHA, время коммита, адрес автора в нижнем регистре, изменённые файлы. */
    public record Commit(String sha, long time, String author, List<String> files) {}

    /** Окно истории: коммиты без слияний за {@code days} дней до даты коммита карты включительно. */
    public record Window(long since, long until, List<Commit> commits) {}

    public static Changes changes(Path repo, String commit, Set<String> files) throws IOException {
        Window window = window(repo, commit, WINDOW_DAYS);
        List<String> commits = new ArrayList<>();
        Set<String> authors = new TreeSet<>();
        for (Commit c : window.commits()) {
            if (c.files().stream().anyMatch(files::contains)) {
                commits.add(c.sha());
                authors.add(c.author());
            }
        }
        return new Changes(Instant.ofEpochSecond(window.until()).toString(), Instant.ofEpochSecond(window.since()).toString(), files.size(),
                List.copyOf(commits), authors.size());
    }

    /** Коммиты окна, новые первыми. Неполный клон — ошибка. */
    public static Window window(Path repo, String commit, int days) throws IOException {
        if (git(repo, "rev-parse", "--is-shallow-repository").trim().equals("true")) {
            throw new IOException("the clone is shallow, the change history would be cut: run 'git fetch --unshallow' "
                    + "(in CI: actions/checkout with fetch-depth: 0)");
        }
        long until = Long.parseLong(git(repo, "show", "-s", "--format=%ct", commit).trim());
        long since = until - days * 86_400L;
        String log = git(repo, "log", "--no-merges", "--since=" + Instant.ofEpochSecond(since), "--format=%x00%H %ct %ae", "--name-only",
                commit);
        List<Commit> commits = new ArrayList<>();
        for (String entry : log.split("\u0000")) {
            String[] lines = entry.strip().split("\n");
            if (lines.length == 0 || lines[0].isBlank()) {
                continue;
            }
            String[] head = lines[0].split(" ", 3);
            long time = Long.parseLong(head[1]);
            if (time < since || time > until) {
                continue;
            }
            List<String> files = new ArrayList<>();
            for (int i = 1; i < lines.length; i++) {
                if (!lines[i].isBlank()) {
                    files.add(lines[i].strip());
                }
            }
            commits.add(new Commit(head[0], time, head[2].toLowerCase(Locale.ROOT), List.copyOf(files)));
        }
        return new Window(since, until, List.copyOf(commits));
    }

    static String git(Path repo, String... args) throws IOException {
        List<String> command = new ArrayList<>(List.of("git", "-C", repo.toString()));
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        try {
            if (!process.waitFor(10, TimeUnit.MINUTES) || process.exitValue() != 0) {
                throw new IOException("git " + String.join(" ", args) + " failed in " + repo);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        }
        return out;
    }
}
