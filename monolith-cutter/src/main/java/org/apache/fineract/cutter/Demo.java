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
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * Срез 5: страница «Конвейер». Читает готовые файлы замера ({@code rating.json}, {@code golden-*.md}, по возможности
 * {@code map.json} или {@code map.json.gz}) и необязательные файлы срезов 6–8 из {@code --extra-dir}
 * ({@code coupling.json}/{@code coupling.md}, {@code diff.json}, {@code result.json} проверки PR). Ничего не считает
 * заново: числа берутся из файлов, тексты шаблонные. Нет необязательного файла — шаг NOT RUN, не ошибка.
 */
public final class Demo {

    static final String PR_EXAMPLE = "https://github.com/Igibaev/fineract/pull/24";
    static final String BOARD = "https://github.com/users/Igibaev/projects/6";
    static final int TOP = 10;
    static final int SCHEME = 8;
    private static final Pattern GOLDEN_ROW = Pattern.compile("^\\| (FOUND|Всего) \\| (\\d+) \\|$", Pattern.MULTILINE);

    enum Status {
        PASS, FAIL, NOT_RUN;

        String label() {
            return this == NOT_RUN ? "NOT RUN" : name();
        }
    }

    record Step(int number, String title, Status status, String sentence, String body) {}

    record Golden(String name, int found, int total) {}

    record Result(String html, String summary, List<Step> steps) {}

    private Demo() {}

    /** Пишет {@code index.html} и {@code summary.md} в {@code outDir}. */
    public static Result run(Path measureDir, Path outDir, Path extraDir) throws IOException {
        Result result = build(measureDir, extraDir);
        Files.createDirectories(outDir);
        Files.writeString(outDir.resolve("index.html"), result.html(), StandardCharsets.UTF_8);
        Files.writeString(outDir.resolve("summary.md"), result.summary(), StandardCharsets.UTF_8);
        return result;
    }

    static Result build(Path measureDir, Path extraDir) throws IOException {
        ObjectMapper json = new ObjectMapper();
        JsonNode rating = json.readTree(measureDir.resolve("rating.json").toFile());
        String commit = rating.path("commit").asText();
        List<Step> steps = new ArrayList<>();
        steps.add(mapStep(json, measureDir, rating));
        steps.add(goldenStep(measureDir));
        steps.add(ratingStep(rating));
        steps.add(schemeStep(rating));
        steps.add(boundaryStep(json, extraDir));
        steps.add(new Step(6, "Доска", Status.NOT_RUN, "Демо доску не меняет; карточки кандидатов и их состояние — на доске проекта.",
                "<p><a href=\"" + BOARD + "\">Открыть доску проекта</a></p>"));
        steps.add(couplingStep(json, extraDir));
        steps.add(standStep(json, extraDir));
        return new Result(html(commit, steps), summary(commit, steps), steps);
    }

    private static Step mapStep(ObjectMapper json, Path dir, JsonNode rating) throws IOException {
        int classes = 0;
        for (JsonNode c : rating.path("candidates")) {
            classes += c.path("classes").asInt();
        }
        for (JsonNode c : rating.path("not_ranked")) {
            classes += c.path("classes").asInt();
        }
        JsonNode counts = mapCounts(json, dir);
        if (counts == null) {
            return new Step(1, "Карта кода", Status.PASS, "Монолит разобран: " + classes + " классов (по rating.json); файла карты рядом нет, число связей не показано.",
                    "<p>Классов: <b data-n=\"classes\">" + classes + "</b></p>");
        }
        long links = 0;
        StringBuilder rows = new StringBuilder();
        for (Map.Entry<String, JsonNode> e : (Iterable<Map.Entry<String, JsonNode>>) counts::fields) {
            if (e.getKey().startsWith("edge.")) {
                links += e.getValue().asLong();
            }
            rows.append("<tr><td><code>").append(esc(e.getKey())).append("</code></td><td>").append(e.getValue().asLong()).append("</td></tr>");
        }
        int mapClasses = counts.path("node.class").asInt(classes);
        return new Step(1, "Карта кода", Status.PASS,
                "Инструмент прочитал исходники монолита и нашёл " + mapClasses + " классов и " + links + " связей между ними.",
                "<p>Классов: <b data-n=\"classes\">" + mapClasses + "</b>, связей: <b data-n=\"links\">" + links + "</b>.</p>"
                        + "<table><tr><th>Что в карте</th><th>Сколько</th></tr>" + rows + "</table>");
    }

    private static JsonNode mapCounts(ObjectMapper json, Path dir) throws IOException {
        Path plain = dir.resolve("map.json");
        Path gz = dir.resolve("map.json.gz");
        if (Files.exists(plain)) {
            return json.readTree(plain.toFile()).path("counts");
        }
        if (Files.exists(gz)) {
            try (InputStream in = new GZIPInputStream(Files.newInputStream(gz))) {
                return json.readTree(in).path("counts");
            }
        }
        return null;
    }

    private static Step goldenStep(Path dir) throws IOException {
        List<Golden> goldens = new ArrayList<>();
        try (var list = Files.list(dir)) {
            for (Path p : list.filter(f -> f.getFileName().toString().matches("golden-.*\\.md")).sorted().toList()) {
                Matcher m = GOLDEN_ROW.matcher(Files.readString(p, StandardCharsets.UTF_8));
                int found = -1;
                int total = -1;
                while (m.find()) {
                    if (m.group(1).equals("FOUND")) {
                        found = Integer.parseInt(m.group(2));
                    } else {
                        total = Integer.parseInt(m.group(2));
                    }
                }
                String name = p.getFileName().toString().replaceAll("^golden-|\\.md$", "");
                goldens.add(new Golden(name, found, total));
            }
        }
        if (goldens.isEmpty()) {
            return new Step(2, "Проверка карты эталонами", Status.NOT_RUN, "Файлов сверки с эталоном (golden-*.md) в замере нет.", "");
        }
        boolean all = goldens.stream().allMatch(g -> g.found() >= 0 && g.found() == g.total());
        StringBuilder body = new StringBuilder("<table><tr><th>Эталон</th><th>Найдено</th><th>Всего</th><th></th></tr>");
        List<String> parts = new ArrayList<>();
        for (Golden g : goldens) {
            body.append("<tr><td>").append(esc(g.name())).append("</td><td data-n=\"golden-found-").append(esc(g.name())).append("\">").append(g.found())
                    .append("</td><td>").append(g.total()).append("</td><td>").append(bar(g.found(), g.total(), 160)).append("</td></tr>");
            parts.add(g.name() + " " + g.found() + " из " + g.total());
        }
        body.append("</table><p>Эталон — список фактов о коде, собранный человеком заранее. Ненайденные факты перечислены в файле golden-*.md.</p>");
        return new Step(2, "Проверка карты эталонами", all ? Status.PASS : Status.FAIL,
                "Карту сверили с эталонами, найдено фактов: " + String.join("; ", parts) + ".", body.toString());
    }

    private static Step ratingStep(JsonNode rating) {
        JsonNode candidates = rating.path("candidates");
        if (candidates.isEmpty()) {
            return new Step(3, "Рейтинг кандидатов", Status.FAIL, "В rating.json нет ни одного кандидата.", "");
        }
        double max = candidates.get(0).path("score").asDouble();
        StringBuilder body = new StringBuilder("<table><tr><th>#</th><th>Кусок</th><th>Балл</th><th>Классов</th><th>Почему</th></tr>");
        for (int i = 0; i < Math.min(TOP, candidates.size()); i++) {
            JsonNode c = candidates.get(i);
            double score = c.path("score").asDouble();
            body.append("<tr><td>").append(c.path("rank").asInt()).append("</td><td><code data-candidate=\"").append(esc(c.path("candidate").asText()))
                    .append("\">").append(esc(c.path("candidate").asText())).append("</code></td><td>").append(bar(score, max, 160)).append(" <span data-score=\"")
                    .append(esc(c.path("candidate").asText())).append("\">").append(c.path("score").asText()).append("</span></td><td>").append(c.path("classes").asInt())
                    .append("</td><td class=\"why\">").append(esc(c.path("why").asText())).append("</td></tr>");
        }
        body.append("</table><p class=\"note\">Формула: <code>").append(esc(rating.path("score_formula").asText())).append("</code></p>");
        boolean flat = rating.path("spread").path("flat").asBoolean();
        JsonNode first = candidates.get(0);
        return new Step(3, "Рейтинг кандидатов", flat ? Status.FAIL : Status.PASS,
                "Из " + candidates.size() + " кусков первым на выделение идёт «" + first.path("candidate").asText() + "» с баллом " + num(first.path("score").asDouble())
                        + (flat ? "; баллы первых десяти почти равны, выбор не очевиден." : "."),
                body.toString());
    }

    private static Step schemeStep(JsonNode rating) {
        JsonNode candidates = rating.path("candidates");
        int n = Math.min(SCHEME, candidates.size());
        if (n == 0) {
            return new Step(4, "Схема кусков", Status.NOT_RUN, "Кандидатов нет — рисовать нечего.", "");
        }
        List<String> names = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            names.add(candidates.get(i).path("candidate").asText());
        }
        int w = 900;
        int h = 560;
        double cx = w / 2.0;
        double cy = h / 2.0;
        double r = 210;
        Map<String, double[]> pos = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            double a = -Math.PI / 2 + 2 * Math.PI * i / n;
            pos.put(names.get(i), new double[] { cx + r * 1.5 * Math.cos(a), cy + r * Math.sin(a) });
        }
        StringBuilder lines = new StringBuilder();
        int edges = 0;
        for (int i = 0; i < n; i++) {
            JsonNode sep = candidates.get(i).path("numbers").path("separability").path("inputs").path("neighbors");
            for (int j = i + 1; j < n; j++) {
                int links = 0;
                for (JsonNode piece : candidates.get(j).path("pieces")) {
                    links += sep.path(piece.asText()).asInt();
                }
                if (links == 0) {
                    continue;
                }
                double[] a = pos.get(names.get(i));
                double[] b = pos.get(names.get(j));
                lines.append(String.format(Locale.ROOT, "<line x1=\"%.0f\" y1=\"%.0f\" x2=\"%.0f\" y2=\"%.0f\" stroke=\"#9aa5b1\" stroke-width=\"%.1f\"/>", a[0], a[1],
                        b[0], b[1], Math.min(8, 1 + Math.log10(links) * 2)));
                lines.append(String.format(Locale.ROOT, "<text x=\"%.0f\" y=\"%.0f\" class=\"lk\">%d</text>", (a[0] + b[0]) / 2, (a[1] + b[1]) / 2, links));
                edges++;
            }
        }
        StringBuilder boxes = new StringBuilder();
        for (int i = 0; i < n; i++) {
            JsonNode c = candidates.get(i);
            JsonNode v = c.path("numbers").path("separability").path("value");
            double[] p = pos.get(names.get(i));
            boxes.append(String.format(Locale.ROOT, "<g><rect x=\"%.0f\" y=\"%.0f\" width=\"220\" height=\"64\" rx=\"8\" class=\"box%s\"/>", p[0] - 110, p[1] - 32,
                    i == 0 ? " first" : ""));
            boxes.append(String.format(Locale.ROOT, "<text x=\"%.0f\" y=\"%.0f\" class=\"bt\">#%d %s</text>", p[0], p[1] - 12, c.path("rank").asInt(),
                    esc(names.get(i))));
            boxes.append(String.format(Locale.ROOT, "<text x=\"%.0f\" y=\"%.0f\" class=\"bs\">%d классов · балл %s</text>", p[0], p[1] + 5,
                    c.path("classes").asInt(), num(c.path("score").asDouble())));
            boxes.append(String.format(Locale.ROOT, "<text x=\"%.0f\" y=\"%.0f\" class=\"bs\">внутри %d · к нему %d · от него %d</text></g>", p[0], p[1] + 21,
                    v.path("depends_on_internal").asInt(), v.path("depends_on_in").asInt(), v.path("depends_on_out").asInt()));
        }
        String svg = "<svg viewBox=\"0 0 " + w + " " + h + "\" role=\"img\" aria-label=\"Схема кусков\">" + lines + boxes
                + "</svg>";
        return new Step(4, "Схема кусков", Status.PASS,
                "Первые " + n + " кандидатов показаны прямоугольниками; линия — связи по коду между ними, число на линии — сколько таких связей (" + edges + " пар).",
                svg + "<p class=\"note\">«внутри» — связи внутри куска, «к нему» и «от него» — связи через его границу. Чем больше внутри и меньше через границу, тем легче отрезать.</p>");
    }

    private static Step boundaryStep(ObjectMapper json, Path extra) throws IOException {
        String link = "<p>Пример: <a href=\"" + PR_EXAMPLE + "\">PR с нарушением границы и комментарием инструмента</a>.</p>";
        Path file = extra == null ? null : extra.resolve("result.json");
        if (file == null || !Files.exists(file)) {
            return new Step(5, "Граница и проверка PR", Status.NOT_RUN, "В этом прогоне проверка PR не запускалась; как она выглядит — в примере по ссылке.", link);
        }
        JsonNode r = json.readTree(file.toFile());
        String status = r.path("status").asText();
        return new Step(5, "Граница и проверка PR", "PASS".equals(status) ? Status.PASS : Status.FAIL,
                "Проверка границы на PR дала " + status + " (вывод для GitHub: " + r.path("conclusion").asText() + ").",
                "<p>Статус проверки: <b data-n=\"pr-check\">" + esc(status) + "</b></p>" + link);
    }

    private static Step couplingStep(ObjectMapper json, Path extra) throws IOException {
        Path j = extra == null ? null : extra.resolve("coupling.json");
        Path md = extra == null ? null : extra.resolve("coupling.md");
        boolean hasJ = j != null && Files.exists(j);
        boolean hasMd = md != null && Files.exists(md);
        if (!hasJ && !hasMd) {
            return new Step(7, "Связность «до/после»", Status.NOT_RUN, "Схемы связности в этом прогоне нет — шаг ещё не запускался.", "");
        }
        StringBuilder body = new StringBuilder();
        if (hasJ) {
            body.append(scalars(json.readTree(j.toFile())));
        }
        if (hasMd) {
            body.append("<details><summary>coupling.md</summary><pre>").append(esc(Files.readString(md, StandardCharsets.UTF_8))).append("</pre></details>");
        }
        return new Step(7, "Связность «до/после»", Status.PASS, "Посчитано, сколько связей через границу останется, если кусок вынести.", body.toString());
    }

    private static Step standStep(ObjectMapper json, Path extra) throws IOException {
        Path d = extra == null ? null : extra.resolve("diff.json");
        if (d == null || !Files.exists(d)) {
            return new Step(8, "Стенд", Status.NOT_RUN, "Стенд ещё не запускался.", "");
        }
        JsonNode diff = json.readTree(d.toFile());
        String status = diff.path("status").asText("");
        Status s = status.isEmpty() || "PASS".equals(status) ? Status.PASS : Status.FAIL;
        return new Step(8, "Стенд", s, "Стенд сравнил ответы монолита до и после; итог: " + (status.isEmpty() ? "файл сравнения есть" : status) + ".",
                scalars(diff));
    }

    /** Таблица верхнего уровня JSON: только числа, строки и флаги, как есть в файле. */
    private static String scalars(JsonNode node) {
        StringBuilder t = new StringBuilder("<table><tr><th>Поле</th><th>Значение</th></tr>");
        node.fields().forEachRemaining(e -> {
            if (e.getValue().isValueNode()) {
                t.append("<tr><td><code>").append(esc(e.getKey())).append("</code></td><td>").append(esc(e.getValue().asText())).append("</td></tr>");
            }
        });
        return t.append("</table>").toString();
    }

    private static String html(String commit, List<Step> steps) {
        StringBuilder pipe = new StringBuilder("<ol class=\"pipe\">");
        StringBuilder details = new StringBuilder();
        for (Step s : steps) {
            String cls = s.status().name().toLowerCase(Locale.ROOT);
            pipe.append("<li class=\"").append(cls).append("\"><a href=\"#s").append(s.number()).append("\"><span class=\"mark\">").append(mark(s.status()))
                    .append("</span><span class=\"n\">").append(s.number()).append("</span>").append(esc(s.title())).append("</a></li>");
            details.append("<details id=\"s").append(s.number()).append("\" class=\"").append(cls).append("\"").append(s.number() <= 4 ? " open" : "")
                    .append("><summary><span class=\"badge ").append(cls).append("\">").append(s.status().label()).append("</span> <b>").append(s.number())
                    .append(". ").append(esc(s.title())).append("</b> — ").append(esc(s.sentence())).append("</summary><div class=\"body\">").append(s.body())
                    .append("</div></details>\n");
        }
        pipe.append("</ol>");
        return "<!DOCTYPE html>\n<html lang=\"ru\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<title>monolith-cutter: прогон по монолиту</title><style>" + CSS + "</style></head><body>"
                + "<h1>Как инструмент режет монолит: прогон по шагам</h1>"
                + "<p class=\"sub\">Коммит монолита: <code data-n=\"commit\">" + esc(commit) + "</code>. Числа взяты из файлов замера, тексты — шаблоны, без LLM.</p>"
                + pipe + "<p class=\"legend\"><span class=\"badge pass\">PASS</span> шаг прошёл <span class=\"badge fail\">FAIL</span> есть расхождения "
                + "<span class=\"badge not_run\">NOT RUN</span> шаг в этом прогоне не запускался. Нажмите на шаг, чтобы раскрыть.</p>" + details
                + "</body></html>\n";
    }

    private static String summary(String commit, List<Step> steps) {
        StringBuilder md = new StringBuilder("## monolith-cutter: прогон по монолиту\n\nКоммит монолита: `").append(commit).append("`\n\n");
        md.append("| Шаг | Статус | Итог |\n|---|---|---|\n");
        for (Step s : steps) {
            md.append("| ").append(s.number()).append(". ").append(s.title()).append(" | ").append(mark(s.status())).append(" ").append(s.status().label())
                    .append(" | ").append(s.sentence().replace("|", "\\|")).append(" |\n");
        }
        md.append("\nПолная страница — `index.html` в артефакте запуска.\n");
        return md.toString();
    }

    private static String mark(Status s) {
        return switch (s) {
            case PASS -> "✔";
            case FAIL -> "✘";
            case NOT_RUN -> "○";
        };
    }

    private static String bar(double value, double max, int width) {
        int filled = max <= 0 ? 0 : (int) Math.round(Math.min(1.0, Math.max(0, value) / max) * width);
        return "<span class=\"bar\" style=\"width:" + width + "px\"><span style=\"width:" + filled + "px\"></span></span>";
    }

    static String num(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }

    static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static final String CSS = "body{font:15px/1.5 system-ui,sans-serif;margin:24px auto;max-width:1100px;color:#1f2933;padding:0 16px}"
            + "h1{font-size:24px;margin:0 0 4px}.sub{color:#52606d;margin:0 0 16px}"
            + ".pipe{display:flex;flex-wrap:wrap;gap:6px;list-style:none;padding:0;margin:0 0 8px}"
            + ".pipe li{flex:1 1 110px;position:relative}.pipe li a{display:block;padding:10px 8px 10px 12px;border-radius:8px;text-decoration:none;color:inherit;"
            + "font-size:13px;border:2px solid #cbd2d9;background:#f5f7fa;min-height:62px}"
            + ".pipe li.pass a{border-color:#3ebd93;background:#effcf6}.pipe li.fail a{border-color:#e66a6a;background:#fff5f5}"
            + ".pipe li.not_run a{border-style:dashed;color:#7b8794}"
            + ".pipe li:not(:last-child)::after{content:'→';position:absolute;right:-9px;top:20px;color:#9aa5b1}"
            + ".mark{float:right;font-size:18px}.n{display:block;font-weight:700;font-size:18px}"
            + ".legend{font-size:13px;color:#52606d}"
            + "details{border:1px solid #e4e7eb;border-radius:8px;margin:10px 0;padding:8px 12px;background:#fff}"
            + "details.pass{border-left:6px solid #3ebd93}details.fail{border-left:6px solid #e66a6a}details.not_run{border-left:6px dashed #9aa5b1}"
            + "summary{cursor:pointer}.body{margin-top:8px;overflow-x:auto}"
            + ".badge{display:inline-block;font-size:12px;font-weight:700;padding:1px 8px;border-radius:10px;color:#fff}"
            + ".badge.pass{background:#27ab83}.badge.fail{background:#cf1124}.badge.not_run{background:#9aa5b1}"
            + "table{border-collapse:collapse;font-size:13px}td,th{border-bottom:1px solid #e4e7eb;padding:4px 8px;text-align:left;vertical-align:top}"
            + ".why{color:#52606d;max-width:420px}.note{font-size:12px;color:#7b8794}"
            + ".bar{display:inline-block;height:10px;background:#e4e7eb;border-radius:5px;vertical-align:middle}"
            + ".bar span{display:block;height:10px;background:#2186eb;border-radius:5px}"
            + "svg{width:100%;height:auto;max-width:900px}.box{fill:#f0f4f8;stroke:#486581;stroke-width:1.5}.box.first{fill:#e3f8ff;stroke:#0b69a3;stroke-width:3}"
            + ".bt{font:700 12px system-ui,sans-serif;text-anchor:middle}.bs{font:11px system-ui,sans-serif;text-anchor:middle;fill:#52606d}"
            + ".lk{font:11px system-ui,sans-serif;text-anchor:middle;fill:#486581;paint-order:stroke;stroke:#fff;stroke-width:3px}"
            + "pre{white-space:pre-wrap;font-size:12px}";
}
