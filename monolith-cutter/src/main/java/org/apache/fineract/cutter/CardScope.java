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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Периметр карточки (срез 8, T8.3). Тело issue-карточки несёт блок
 *
 * <pre>
 * &lt;!-- cutter:allow
 * glob на строку
 * --&gt;
 * </pre>
 *
 * Файлы PR вне всех glob — FAIL. {@code *} — любые символы, кроме {@code /}; {@code **} — любые, включая {@code /};
 * {@code ?} — один символ, кроме {@code /}.
 *
 * <pre>
 * card-scope --body FILE --files FILE
 * </pre>
 *
 * {@code --files} — изменённые файлы, по одному на строку. Код выхода: 0 — PASS, 1 — FAIL, 2 — в теле нет блока.
 */
public final class CardScope {

    public static final String OPEN = "<!-- cutter:allow";
    public static final String CLOSE = "-->";

    private CardScope() {}

    /** Итог: PASS, если вне периметра ничего нет. */
    public record Result(boolean pass, List<String> outside) {

        public String text() {
            StringBuilder out = new StringBuilder(pass ? "PASS" : "FAIL").append('\n');
            outside.forEach(f -> out.append("outside card scope: ").append(f).append('\n'));
            return out.toString();
        }
    }

    public static int run(Map<String, String> options) throws IOException {
        String body = Files.readString(Path.of(required(options, "body")), StandardCharsets.UTF_8);
        List<String> files = Files.readAllLines(Path.of(required(options, "files")), StandardCharsets.UTF_8).stream()
                .map(String::strip).filter(s -> !s.isEmpty()).toList();
        List<String> globs = globs(body);
        if (globs.isEmpty()) {
            System.out.println("INVALID: no cutter:allow block in the card body");
            return 2;
        }
        Result result = check(files, globs);
        System.out.print(result.text());
        return result.pass() ? 0 : 1;
    }

    /** Glob из первого блока {@code cutter:allow}; блока нет — пусто. */
    public static List<String> globs(String body) {
        String text = body.replace("\r\n", "\n");
        int open = text.indexOf(OPEN + "\n");
        if (open < 0) {
            return List.of();
        }
        int start = open + OPEN.length() + 1;
        int close = text.indexOf(CLOSE, start);
        if (close < 0) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (String line : text.substring(start, close).split("\n")) {
            if (!line.isBlank()) {
                result.add(line.strip());
            }
        }
        return List.copyOf(result);
    }

    public static Result check(List<String> changedFiles, List<String> globs) {
        List<Pattern> patterns = globs.stream().map(CardScope::regex).toList();
        List<String> outside = changedFiles.stream().filter(f -> patterns.stream().noneMatch(p -> p.matcher(f).matches())).sorted().toList();
        return new Result(outside.isEmpty(), outside);
    }

    static Pattern regex(String glob) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            if (c == '*' && i + 1 < glob.length() && glob.charAt(i + 1) == '*') {
                boolean slash = i + 2 < glob.length() && glob.charAt(i + 2) == '/';
                out.append(slash ? "(?:.*/)?" : ".*");
                i += slash ? 2 : 1;
            } else if (c == '*') {
                out.append("[^/]*");
            } else if (c == '?') {
                out.append("[^/]");
            } else {
                out.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return Pattern.compile(out.toString());
    }

    private static String required(Map<String, String> options, String name) {
        String value = options.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("missing --" + name);
        }
        return value;
    }
}
