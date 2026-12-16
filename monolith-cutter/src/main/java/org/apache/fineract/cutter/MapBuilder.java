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

import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.AssignExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import com.github.javaparser.ast.expr.TextBlockLiteralExpr;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.apache.fineract.cutter.CodeMap.Origin;
import org.apache.fineract.cutter.SourceIndex.Source;

/**
 * Строит карту одного куска монолита (куска = пакета с подпакетами во всех модулях). LLM не используется. Что карта
 * не строит, она называет сама в поле {@code not_built}.
 */
public final class MapBuilder {

    private static final String BUILDER = "CommandWrapperBuilder";
    private static final Set<String> HTTP_VERBS = Set.of("GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS");
    private static final Set<String> REPOSITORY_BASES = Set.of("JpaRepository", "CrudRepository", "PagingAndSortingRepository",
            "ListCrudRepository", "Repository");
    private static final Pattern SQL_WRITE = Pattern.compile("\\b(insert\\s+into|update|delete\\s+from)\\s+([a-z_][a-z0-9_]*)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SQL_READ = Pattern.compile("\\b(from|join)\\s+([a-z_][a-z0-9_]*)", Pattern.CASE_INSENSITIVE);
    private static final Pattern CREATE_TABLE = Pattern.compile("<createTable\\b[^>]*\\btableName=\"([^\"]+)\"");
    private static final Pattern PROJECT_DEPENDENCY = Pattern
            .compile("\\bproject\\(\\s*(?:path\\s*:\\s*)?['\"]:([A-Za-z0-9_-]+(?::[A-Za-z0-9_-]+)*)['\"]");

    /** Кусок, в котором лежит весь монолит: карта всего монолита. */
    public static final String WHOLE = "*";

    private static final String IN = "in";
    private static final String OUT = "out";

    private final SourceIndex index;
    private final String piece;
    private final Pieces pieces;
    private final CodeMap map;

    /** Команда старого конвейера: пара сущность и действие. */
    private record Command(String entity, String action) {

        String id() {
            return "command:" + entity + ":" + action;
        }
    }

    private record TableRef(String table, int line) {}

    /** SQL в строках одного файла: таблица -> первая строка, где она встречается. */
    private record SqlUse(Source source, String from, Map<String, Integer> writes, Map<String, Integer> reads) {}

    /** Владелец таблицы: кусок и правило, по которому он выбран ({@code entity}, {@code changelog_module}, {@code sole_writer}). */
    private record Owner(String key, String rule) {}

    private MapBuilder(SourceIndex index, String piece, Pieces pieces, String commit) {
        this.index = index;
        this.piece = piece;
        this.pieces = pieces;
        this.map = new CodeMap(piece, commit);
    }

    /** Карта одного куска: узлы куска и связи, у которых хотя бы один конец в куске. */
    public static CodeMap build(Path repoRoot, String piece, String commit) throws IOException {
        SourceIndex index = SourceIndex.scan(repoRoot);
        MapBuilder builder = new MapBuilder(index, piece, null, commit);
        builder.run();
        return builder.map;
    }

    /** Карта всего монолита: все узлы и связи; у узлов атрибут {@code piece} — кусок по {@link Pieces}. */
    public static CodeMap buildWhole(Path repoRoot, CutterConfig config, String commit) throws IOException {
        return buildWhole(repoRoot, config, commit, false);
    }

    /** То же с историей git (нужен полный клон): у класса {@code commits} и {@code authors}, связи {@code changes_with}. */
    public static CodeMap buildWhole(Path repoRoot, CutterConfig config, String commit, boolean history) throws IOException {
        SourceIndex index = SourceIndex.scan(repoRoot, config.excludeModules());
        Pieces pieces = new Pieces(config, index.sources().stream().map(SourceIndex.Source::pkg).toList());
        MapBuilder builder = new MapBuilder(index, WHOLE, pieces, commit);
        builder.run();
        new MapExtensions(index, builder.map, config).run();
        new SpringWiring(index, builder.map).run();
        for (String done : List.of("background_jobs", "typed_command_pipeline")) {
            builder.map.built(done);
        }
        builder.map.notBuilt("external_clients", "Клиенты внешних сервисов распознаются по импортам; адрес сервиса из конфигурации не читается.");
        builder.map.notBuilt("reflection_targets", "Цель getBean по имени и Class.forName без литерала неизвестна: узел dynamic:...:?, связь suspected.");
        if (history) {
            builder.history(config, commit);
        }
        builder.assignPieces();
        builder.hide(config.hiddenPackages());
        return builder.map;
    }

    private boolean whole() {
        return pieces != null;
    }

    private void run() throws IOException {
        index.problems().forEach(map::problem);

        Map<String, List<String>> createdIn = liquibaseTables();
        Map<String, String> entityTable = new TreeMap<>();
        Map<String, Set<String>> entityKeys = new TreeMap<>();
        for (Source source : index.sources()) {
            entityTables(source, entityTable, entityKeys);
        }
        Set<String> knownTables = new TreeSet<>(createdIn.keySet());
        knownTables.addAll(entityTable.values());
        List<SqlUse> sql = new java.util.ArrayList<>();
        for (Source source : index.sources()) {
            sqlUse(source, knownTables).ifPresent(sql::add);
        }
        Map<String, Owner> owners = owners(knownTables, createdIn, entityKeys, sql);
        Set<String> pieceTables = new TreeSet<>();
        for (String table : knownTables) {
            Owner owner = owners.get(table);
            if (whole() || (owner != null && owner.key().equals(IN))) {
                pieceTables.add(table);
            }
        }

        for (Source source : index.sources()) {
            if (inPiece(source)) {
                classNode(source);
                restEndpoints(source);
            }
            classDependencies(source);
            repositoryAccess(source, entityTable, pieceTables);
        }
        for (SqlUse use : sql) {
            sqlEdges(use.source(), use.from(), use.writes(), "sql_write", pieceTables);
            sqlEdges(use.source(), use.from(), use.reads(), "sql_read", pieceTables);
        }
        for (String table : pieceTables) {
            Map<String, String> attrs = new TreeMap<>();
            if (createdIn.containsKey(table)) {
                attrs.put("created_in", String.join(";", createdIn.get(table)));
            } else {
                map.problem("table without createTable in Liquibase changelogs: " + table);
            }
            Owner owner = owners.get(table);
            if (owner != null) {
                attrs.put("owner_rule", owner.rule());
                if (whole()) {
                    attrs.put("piece", owner.key());
                }
            }
            map.node("table:" + table, "table", true, attrs);
        }
        commands();
        moduleDependencies();

        map.notBuilt("method_calls", "Связи строятся на уровне классов; граф вызовов методов не строится.");
        map.notBuilt("runtime_links", "Источников runtime (метрики, трассы) у проекта нет.");
        map.notBuilt("background_jobs", "Фоновые задачи и планировщик отдельно не выделяются.");
        map.notBuilt("external_clients", "Клиенты внешних сервисов не выделяются.");
        map.notBuilt("typed_command_pipeline", "Новый конвейер CommandDispatcher не разбирается; строится только старый (CommandWrapperBuilder и @CommandType).");
        map.notBuilt("sql_from_parts", "SQL, собранный из нескольких строк или переменных с именем таблицы, не распознаётся.");
        map.notBuilt("spring_mvc", "REST-входы Spring MVC не распознаются, только JAX-RS.");
        map.notBuilt("git_history", "Частота изменений и совместные изменения файлов не считаются.");
        map.notBuilt("generated_code", "Сгенерированный код (QueryDSL, Lombok, Avro) не разбирается.");
    }

    private boolean inPiece(Source source) {
        return whole() || source.pkg().equals(piece) || source.pkg().startsWith(piece + ".");
    }

    private boolean inPiece(String fqn) {
        return whole() || fqn.startsWith(piece + ".");
    }

    /**
     * Ключ куска для правил владения таблицей: в карте всего монолита — кусок по {@link Pieces}; в карте куска — {@code in}
     * для куска, а снаружи — пакет класса (деления остального монолита на куски карта куска не знает, поэтому модуль
     * снаружи считается принадлежащим одному куску, только если все его классы в одном пакете).
     */
    private String key(Source source) {
        return whole() ? pieces.ofPackage(source.pkg()) : inPiece(source) ? IN : OUT + ":" + source.pkg();
    }

    private static String classId(String fqn) {
        return "class:" + fqn;
    }

    private void classNode(Source source) {
        source.primaryType().ifPresent(fqn -> map.node(classId(fqn), "class", true, Map.of("module", source.module(), "path", source.path())));
    }

    private void outsideClassNode(String fqn) {
        index.sourceOfType(fqn).ifPresent(
                s -> map.node(classId(fqn), "class", inPiece(fqn), Map.of("module", s.module(), "path", s.path())));
    }

    // --- связи класс -> класс ---------------------------------------------------------------------------------

    private void classDependencies(Source source) {
        Optional<String> from = source.primaryType();
        if (from.isEmpty()) {
            return;
        }
        Map<String, Integer> firstLine = new TreeMap<>();
        for (ClassOrInterfaceType type : source.cu().findAll(ClassOrInterfaceType.class)) {
            ClassOrInterfaceType outer = type;
            while (outer.getScope().isPresent()) {
                outer = outer.getScope().get();
            }
            reference(source, outer.getNameAsString(), type, firstLine);
        }
        for (NameExpr name : source.cu().findAll(NameExpr.class)) {
            String text = name.getNameAsString();
            if (!text.isEmpty() && Character.isUpperCase(text.charAt(0))) {
                reference(source, text, name, firstLine);
            }
        }
        for (AnnotationExpr annotation : source.cu().findAll(AnnotationExpr.class)) {
            reference(source, annotation.getName().getIdentifier(), annotation, firstLine);
        }
        boolean fromInPiece = inPiece(from.get());
        for (Map.Entry<String, Integer> target : firstLine.entrySet()) {
            String to = target.getKey();
            if (to.equals(from.get()) || !(fromInPiece || inPiece(to))) {
                continue;
            }
            outsideClassNode(from.get());
            outsideClassNode(to);
            map.edge(classId(from.get()), classId(to), "depends_on", Origin.CODE, source.path(), target.getValue(), Map.of());
        }
    }

    private void reference(Source source, String simpleName, Node at, Map<String, Integer> firstLine) {
        index.resolveType(source, simpleName).ifPresent(fqn -> firstLine.merge(fqn, line(at), Math::min));
    }

    // --- таблицы -----------------------------------------------------------------------------------------------

    private void entityTables(Source source, Map<String, String> entityTable, Map<String, Set<String>> entityKeys) {
        for (TypeDeclaration<?> type : source.cu().getTypes()) {
            Optional<AnnotationExpr> table = type.getAnnotationByName("Table");
            if (table.isEmpty()) {
                continue;
            }
            Optional<String> name = annotationValue(source, table.get(), "name");
            String fqn = SourceIndex.qualify(source.pkg(), type.getNameAsString());
            if (name.isEmpty()) {
                if (inPiece(source)) {
                    map.problem("@Table without resolvable name: " + fqn);
                }
                continue;
            }
            entityTable.put(fqn, name.get());
            entityKeys.computeIfAbsent(name.get(), k -> new TreeSet<>()).add(key(source));
            if (inPiece(source)) {
                map.edge(classId(fqn), "table:" + name.get(), "maps_table", Origin.CODE, source.path(), line(table.get()), Map.of());
            }
        }
    }

    private void repositoryAccess(Source source, Map<String, String> entityTable, Set<String> pieceTables) {
        for (TypeDeclaration<?> type : source.cu().getTypes()) {
            if (!type.isClassOrInterfaceDeclaration()) {
                continue;
            }
            for (ClassOrInterfaceType base : type.asClassOrInterfaceDeclaration().getExtendedTypes()) {
                if (!REPOSITORY_BASES.contains(base.getNameAsString()) || base.getTypeArguments().isEmpty()) {
                    continue;
                }
                var arguments = base.getTypeArguments().get();
                if (arguments.isEmpty() || !arguments.get(0).isClassOrInterfaceType()) {
                    continue;
                }
                String entitySimple = arguments.get(0).asClassOrInterfaceType().getNameAsString();
                Optional<String> table = index.resolveType(source, entitySimple).map(entityTable::get);
                if (table.isPresent() && pieceTables.contains(table.get())) {
                    String fqn = SourceIndex.qualify(source.pkg(), type.getNameAsString());
                    outsideClassNode(fqn);
                    map.edge(classId(fqn), "table:" + table.get(), "accesses_table", Origin.CODE, source.path(), line(base),
                            Map.of("via", "spring-data-repository"));
                }
            }
        }
    }

    private static Optional<SqlUse> sqlUse(Source source, Set<String> knownTables) {
        Optional<String> from = source.primaryType();
        if (from.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Integer> writes = new TreeMap<>();
        Map<String, Integer> reads = new TreeMap<>();
        for (StringLiteralExpr literal : source.cu().findAll(StringLiteralExpr.class)) {
            scanSql(literal.asString(), line(literal), knownTables, writes, reads);
        }
        for (TextBlockLiteralExpr block : source.cu().findAll(TextBlockLiteralExpr.class)) {
            scanSql(block.asString(), line(block), knownTables, writes, reads);
        }
        return writes.isEmpty() && reads.isEmpty() ? Optional.empty() : Optional.of(new SqlUse(source, from.get(), writes, reads));
    }

    /**
     * Владельцы таблиц по правилам по порядку: 1) кусок JPA-сущности с {@code @Table}; 2) кусок, которому целиком
     * принадлежит модуль, где лежит {@code createTable}; 3) единственный кусок, код которого пишет в таблицу SQL-строкой.
     * Ни одно правило не дало одного куска — владельца нет.
     */
    private Map<String, Owner> owners(Set<String> tables, Map<String, List<String>> createdIn, Map<String, Set<String>> entityKeys,
            List<SqlUse> sql) {
        Map<String, Set<String>> moduleKeys = new TreeMap<>();
        for (Source source : index.sources()) {
            moduleKeys.computeIfAbsent(source.module(), k -> new TreeSet<>()).add(key(source));
        }
        Map<String, Set<String>> writerKeys = new TreeMap<>();
        for (SqlUse use : sql) {
            use.writes().keySet().forEach(t -> writerKeys.computeIfAbsent(t, k -> new TreeSet<>()).add(key(use.source())));
        }
        Map<String, Owner> owners = new TreeMap<>();
        for (String table : tables) {
            Set<String> entity = entityKeys.getOrDefault(table, Set.of());
            if (!entity.isEmpty()) {
                if (entity.size() > 1) {
                    map.problem("table mapped by entities of several pieces, first taken: " + table + " " + entity);
                }
                owners.put(table, new Owner(entity.iterator().next(), "entity"));
                continue;
            }
            Set<String> fromModules = new TreeSet<>();
            for (String at : createdIn.getOrDefault(table, List.of())) {
                Set<String> keys = moduleKeys.getOrDefault(changelogModule(at), Set.of());
                if (keys.size() == 1) {
                    fromModules.addAll(keys);
                }
            }
            if (fromModules.size() == 1) {
                owners.put(table, new Owner(fromModules.iterator().next(), "changelog_module"));
                continue;
            }
            Set<String> writers = writerKeys.getOrDefault(table, Set.of());
            if (writers.size() == 1) {
                owners.put(table, new Owner(writers.iterator().next(), "sole_writer"));
            }
        }
        return owners;
    }

    /** Модуль changelog по месту {@code путь:строка}: путь до {@code /src/main/resources/}. */
    private static String changelogModule(String at) {
        int cut = at.indexOf("/src/main/resources/");
        return cut < 0 ? "" : at.substring(0, cut);
    }

    private static void scanSql(String text, int line, Set<String> knownTables, Map<String, Integer> writes, Map<String, Integer> reads) {
        for (TableRef ref : tables(SQL_WRITE, text, line)) {
            if (knownTables.contains(ref.table())) {
                writes.merge(ref.table(), ref.line(), Math::min);
            }
        }
        for (TableRef ref : tables(SQL_READ, text, line)) {
            if (knownTables.contains(ref.table())) {
                reads.merge(ref.table(), ref.line(), Math::min);
            }
        }
    }

    private static List<TableRef> tables(Pattern pattern, String text, int line) {
        List<TableRef> found = new java.util.ArrayList<>();
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            found.add(new TableRef(matcher.group(2).toLowerCase(Locale.ROOT), line));
        }
        return found;
    }

    private void sqlEdges(Source source, String from, Map<String, Integer> tables, String kind, Set<String> pieceTables) {
        for (Map.Entry<String, Integer> entry : tables.entrySet()) {
            if (pieceTables.contains(entry.getKey())) {
                outsideClassNode(from);
                map.edge(classId(from), "table:" + entry.getKey(), kind, Origin.SUSPECTED, source.path(), entry.getValue(),
                        Map.of("via", "string-sql"));
            }
        }
    }

    private Map<String, List<String>> liquibaseTables() throws IOException {
        Map<String, List<String>> createdIn = new TreeMap<>();
        List<Path> changelogs;
        try (Stream<Path> walk = Files.walk(index.root())) {
            changelogs = walk.filter(p -> p.toString().endsWith(".xml")).filter(p -> !insideSkipped(p))
                    .filter(p -> ("/" + index.relative(p)).contains("/src/main/resources/db/changelog/")).sorted().toList();
        }
        for (Path changelog : changelogs) {
            List<String> lines = Files.readAllLines(changelog, StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size(); i++) {
                Matcher matcher = CREATE_TABLE.matcher(lines.get(i));
                while (matcher.find()) {
                    createdIn.computeIfAbsent(matcher.group(1), k -> new java.util.ArrayList<>()).add(index.relative(changelog) + ":" + (i + 1));
                }
            }
        }
        return createdIn;
    }

    private boolean insideSkipped(Path file) {
        Path dir = file.getParent();
        while (dir != null && !dir.equals(index.root())) {
            if (SourceIndex.skipped(index.root(), dir)) {
                return true;
            }
            dir = dir.getParent();
        }
        return false;
    }

    // --- REST-входы --------------------------------------------------------------------------------------------

    private void restEndpoints(Source source) {
        for (TypeDeclaration<?> type : source.cu().getTypes()) {
            Optional<AnnotationExpr> classPath = type.getAnnotationByName("Path");
            if (classPath.isEmpty()) {
                continue;
            }
            String fqn = SourceIndex.qualify(source.pkg(), type.getNameAsString());
            Optional<String> base = annotationValue(source, classPath.get(), "value");
            if (base.isEmpty()) {
                map.problem("@Path without resolvable value: " + fqn);
                continue;
            }
            map.node(classId(fqn), "class", true, Map.of("rest_path", base.get()));
            for (MethodDeclaration method : type.getMethods()) {
                Optional<String> verb = method.getAnnotations().stream().map(a -> a.getName().getIdentifier()).filter(HTTP_VERBS::contains)
                        .findFirst();
                if (verb.isEmpty()) {
                    continue;
                }
                Optional<AnnotationExpr> methodPath = method.getAnnotationByName("Path");
                String sub = methodPath.flatMap(a -> annotationValue(source, a, "value")).orElse("");
                if (methodPath.isPresent() && sub.isEmpty()) {
                    map.problem("@Path on method without resolvable value: " + fqn + "#" + method.getNameAsString());
                }
                String path = joinPath(base.get(), sub);
                String id = "rest:" + verb.get() + " " + path;
                map.node(id, "rest_endpoint", true, Map.of("verb", verb.get(), "path", path));
                map.edge(id, classId(fqn), "handled_by", Origin.CODE, source.path(), line(method), Map.of("method", method.getNameAsString()));
            }
        }
    }

    static String joinPath(String base, String sub) {
        String left = base.startsWith("/") ? base : "/" + base;
        if (sub.isEmpty()) {
            return left;
        }
        String right = sub.startsWith("/") ? sub.substring(1) : sub;
        return (left.endsWith("/") ? left : left + "/") + right;
    }

    // --- команды старого конвейера -----------------------------------------------------------------------------

    private void commands() {
        Map<String, Command> builderMethods = builderMethods();
        record Handler(Command command, String fqn, Source source, int line) {}
        record Dispatch(Command command, String fqn, Source source, int line, String method) {}
        List<Handler> handlers = new java.util.ArrayList<>();
        List<Dispatch> dispatches = new java.util.ArrayList<>();

        for (Source source : index.sources()) {
            for (TypeDeclaration<?> type : source.cu().getTypes()) {
                Optional<AnnotationExpr> annotation = type.getAnnotationByName("CommandType");
                if (annotation.isEmpty()) {
                    continue;
                }
                String fqn = SourceIndex.qualify(source.pkg(), type.getNameAsString());
                Optional<String> entity = annotationValue(source, annotation.get(), "entity");
                Optional<String> action = annotationValue(source, annotation.get(), "action");
                if (entity.isEmpty() || action.isEmpty()) {
                    map.problem("@CommandType without resolvable entity or action: " + fqn);
                    continue;
                }
                handlers.add(new Handler(new Command(entity.get(), action.get()), fqn, source, line(annotation.get())));
            }
            Optional<String> from = source.primaryType();
            if (from.isEmpty() || builderMethods.isEmpty()) {
                continue;
            }
            Set<String> builderVariables = new HashSet<>();
            for (VariableDeclarator variable : source.cu().findAll(VariableDeclarator.class)) {
                if (variable.getType().asString().equals(BUILDER)) {
                    builderVariables.add(variable.getNameAsString());
                }
            }
            for (MethodCallExpr call : source.cu().findAll(MethodCallExpr.class)) {
                Command command = builderMethods.get(call.getNameAsString());
                if (command != null && onBuilder(call, builderVariables)) {
                    dispatches.add(new Dispatch(command, from.get(), source, line(call), call.getNameAsString()));
                }
            }
        }

        Set<String> pieceEntities = new TreeSet<>();
        handlers.stream().filter(h -> inPiece(h.fqn())).forEach(h -> pieceEntities.add(h.command().entity()));
        dispatches.stream().filter(d -> inPiece(d.fqn())).forEach(d -> pieceEntities.add(d.command().entity()));

        for (Handler handler : handlers) {
            if (!pieceEntities.contains(handler.command().entity())) {
                continue;
            }
            commandNode(handler.command());
            outsideClassNode(handler.fqn());
            map.edge(handler.command().id(), classId(handler.fqn()), "handled_by", Origin.CODE, handler.source().path(), handler.line(),
                    Map.of());
        }
        for (Dispatch dispatch : dispatches) {
            if (!pieceEntities.contains(dispatch.command().entity())) {
                continue;
            }
            commandNode(dispatch.command());
            outsideClassNode(dispatch.fqn());
            map.edge(classId(dispatch.fqn()), dispatch.command().id(), "dispatches_command", Origin.CODE, dispatch.source().path(),
                    dispatch.line(), Map.of("via", BUILDER + "." + dispatch.method()));
        }
        Set<Command> handled = new HashSet<>();
        handlers.forEach(h -> handled.add(h.command()));
        for (Dispatch dispatch : dispatches) {
            if (pieceEntities.contains(dispatch.command().entity()) && !handled.contains(dispatch.command())) {
                map.problem("command dispatched but no @CommandType handler found: " + dispatch.command().id());
            }
        }
    }

    private void commandNode(Command command) {
        map.node(command.id(), "command", true, Map.of("entity", command.entity(), "action", command.action()));
    }

    private static boolean onBuilder(MethodCallExpr call, Set<String> builderVariables) {
        Optional<Expression> scope = call.getScope();
        while (scope.isPresent()) {
            Expression expression = scope.get();
            if (expression instanceof ObjectCreationExpr creation) {
                return creation.getType().getNameAsString().equals(BUILDER);
            }
            if (expression instanceof NameExpr name) {
                return builderVariables.contains(name.getNameAsString());
            }
            if (expression instanceof MethodCallExpr inner) {
                scope = inner.getScope();
            } else {
                return false;
            }
        }
        return false;
    }

    /** Методы CommandWrapperBuilder, которые задают и сущность, и действие: имя метода -> команда. */
    private Map<String, Command> builderMethods() {
        Map<String, Command> result = new HashMap<>();
        Set<String> ambiguous = new HashSet<>();
        for (Source source : index.sources()) {
            for (TypeDeclaration<?> type : source.cu().getTypes()) {
                if (!type.getNameAsString().equals(BUILDER)) {
                    continue;
                }
                for (MethodDeclaration method : type.getMethods()) {
                    String entity = null;
                    String action = null;
                    for (AssignExpr assign : method.findAll(AssignExpr.class)) {
                        String target = assign.getTarget() instanceof FieldAccessExpr field ? field.getNameAsString()
                                : assign.getTarget() instanceof NameExpr name ? name.getNameAsString() : "";
                        Optional<String> value = index.evaluate(source, assign.getValue());
                        if (target.equals("entityName") && value.isPresent()) {
                            entity = value.get();
                        } else if (target.equals("actionName") && value.isPresent()) {
                            action = value.get();
                        }
                    }
                    if (entity == null || action == null) {
                        continue;
                    }
                    Command command = new Command(entity, action);
                    Command previous = result.putIfAbsent(method.getNameAsString(), command);
                    if (previous != null && !previous.equals(command)) {
                        ambiguous.add(method.getNameAsString());
                    }
                }
            }
        }
        for (String name : new TreeSet<>(ambiguous)) {
            result.remove(name);
            map.problem("overloaded " + BUILDER + " method sets different commands, skipped: " + name);
        }
        return result;
    }

    // --- модули ------------------------------------------------------------------------------------------------

    private void moduleDependencies() throws IOException {
        Set<String> pieceModules = new TreeSet<>();
        for (Source source : index.sources()) {
            if (inPiece(source)) {
                pieceModules.add(source.module());
            }
        }
        for (String module : pieceModules) {
            map.node("module:" + module, "module", true, Map.of());
            for (String file : List.of("dependencies.gradle", "build.gradle")) {
                Path gradle = index.root().resolve(module).resolve(file);
                if (!Files.isRegularFile(gradle)) {
                    continue;
                }
                for (GradleDependency dependency : gradleDependencies(Files.readString(gradle, StandardCharsets.UTF_8))) {
                    map.node("module:" + dependency.module(), "module", pieceModules.contains(dependency.module()), Map.of());
                    map.edge("module:" + module, "module:" + dependency.module(), "module_depends_on", Origin.CODE, index.relative(gradle),
                            dependency.line(), Map.of("configuration", dependency.configuration()));
                }
            }
        }
    }

    /** Зависимость от проекта в файле Gradle: модуль как путь от корня, строка {@code project(} и конфигурация. */
    record GradleDependency(String module, int line, String configuration) {}

    /**
     * Находит {@code project(':x')} и {@code project(path: ':x')} в тексте файла Gradle, в том числе разнесённые по
     * строкам. Путь проекта {@code :custom:acme:loan:job} превращается в путь модуля {@code custom/acme/loan/job}.
     * Конфигурация — ближайшее имя слева от {@code project(}, через пробелы и открывающие скобки.
     */
    static List<GradleDependency> gradleDependencies(String text) {
        List<GradleDependency> result = new java.util.ArrayList<>();
        Matcher matcher = PROJECT_DEPENDENCY.matcher(text);
        while (matcher.find()) {
            String module = matcher.group(1).replace(':', '/');
            int line = 1;
            for (int i = 0; i < matcher.start(); i++) {
                if (text.charAt(i) == '\n') {
                    line++;
                }
            }
            result.add(new GradleDependency(module, line, configurationBefore(text, matcher.start())));
        }
        return result;
    }

    private static String configurationBefore(String text, int position) {
        int i = position - 1;
        while (i >= 0 && (Character.isWhitespace(text.charAt(i)) || text.charAt(i) == '(')) {
            i--;
        }
        int end = i + 1;
        while (i >= 0 && Character.isJavaIdentifierPart(text.charAt(i))) {
            i--;
        }
        return end > i + 1 ? text.substring(i + 1, end) : "unknown";
    }

    // --- куски в карте всего монолита -------------------------------------------------------------------------

    /**
     * Атрибут {@code piece}: у класса — кусок его пакета; у REST-входа и команды — кусок обработчика (у команды без
     * обработчика — первого по порядку класса, который её диспетчеризует); у клиента внешнего сервиса — кусок класса-владельца;
     * у имени задачи — кусок перечисления. У таблицы кусок задан правилами владения. У цели reflection куска нет.
     */
    private void assignPieces() {
        Map<String, String> classPiece = new TreeMap<>();
        for (CodeMap.Node node : map.nodes()) {
            if (node.kind().equals("class")) {
                String fqn = node.id().substring("class:".length());
                index.sourceOfType(fqn).ifPresent(s -> classPiece.put(node.id(), pieces.ofPackage(s.pkg())));
            }
        }
        classPiece.forEach((id, key) -> map.node(id, "class", true, Map.of("piece", key)));
        Map<String, String> handler = new TreeMap<>();
        Map<String, String> dispatcher = new TreeMap<>();
        for (CodeMap.Edge edge : map.edges()) {
            if (edge.kind().equals("handled_by") && classPiece.containsKey(edge.to())) {
                handler.putIfAbsent(edge.from(), classPiece.get(edge.to()));
            } else if (edge.kind().equals("dispatches_command") && classPiece.containsKey(edge.from())) {
                dispatcher.putIfAbsent(edge.to(), classPiece.get(edge.from()));
            }
        }
        for (CodeMap.Node node : map.nodes()) {
            String key = switch (node.kind()) {
                case "rest_endpoint", "command", "typed_command" -> handler.getOrDefault(node.id(), dispatcher.get(node.id()));
                case "external_client" -> classPiece.get(classId(node.attrs().get("owner")));
                case "job_name" -> classPiece.get(classId(node.attrs().get("enum")));
                default -> null;
            };
            if (key != null) {
                map.node(node.id(), node.kind(), true, Map.of("piece", key));
            }
        }
    }

    /**
     * История git: у каждого класса число коммитов окна и разных авторов; связь {@code changes_with} между классами,
     * файлы которых менялись вместе не меньше {@code changes_with_min} раз. Коммиты больше {@code max_files_per_commit}
     * файлов (массовые правки: лицензии, форматирование) в пары не идут, но в счёт коммитов файла входят.
     */
    private void history(CutterConfig config, String commit) throws IOException {
        int days = (int) config.number("history", "window_days");
        int minTogether = (int) config.number("history", "changes_with_min");
        int maxFiles = (int) config.number("history", "max_files_per_commit");
        GitHistory.Window window = GitHistory.window(index.root(), commit, days);
        Map<String, String> fileClass = new TreeMap<>();
        for (Source source : index.sources()) {
            source.primaryType().ifPresent(fqn -> fileClass.put(source.path(), fqn));
        }
        Map<String, Integer> commits = new TreeMap<>();
        Map<String, Set<String>> authors = new TreeMap<>();
        Map<String, Integer> together = new TreeMap<>();
        for (GitHistory.Commit c : window.commits()) {
            List<String> classes = c.files().stream().filter(fileClass::containsKey).map(fileClass::get).distinct().sorted().toList();
            for (String fqn : classes) {
                commits.merge(fqn, 1, Integer::sum);
                authors.computeIfAbsent(fqn, k -> new TreeSet<>()).add(c.author());
            }
            if (c.files().size() > maxFiles) {
                continue;
            }
            for (int i = 0; i < classes.size(); i++) {
                for (int j = i + 1; j < classes.size(); j++) {
                    together.merge(classes.get(i) + "\u0001" + classes.get(j), 1, Integer::sum);
                }
            }
        }
        for (Map.Entry<String, String> file : fileClass.entrySet()) {
            String fqn = file.getValue();
            map.node(classId(fqn), "class", true, Map.of("commits", String.valueOf(commits.getOrDefault(fqn, 0)), "authors",
                    String.valueOf(authors.getOrDefault(fqn, Set.of()).size())));
        }
        Map<String, String> classFile = new TreeMap<>();
        fileClass.forEach((file, fqn) -> classFile.putIfAbsent(fqn, file));
        together.forEach((pair, count) -> {
            if (count >= minTogether) {
                String[] ends = pair.split("\u0001");
                map.edge(classId(ends[0]), classId(ends[1]), "changes_with", Origin.HISTORY, classFile.get(ends[0]), 0,
                        Map.of("count", String.valueOf(count)));
            }
        });
        map.built("git_history");
        map.notBuilt("history_window", "История за " + days + " дней до коммита карты (с " + java.time.Instant.ofEpochSecond(window.since())
                + "); переименованные файлы до переименования не учтены; история форка — это история сообщества Apache.");
    }

    /** Узлы классов из скрытых пакетов: {@code model_visible: false}. */
    private void hide(List<String> hiddenPackages) {
        for (Source source : index.sources()) {
            boolean hidden = hiddenPackages.stream().anyMatch(p -> source.pkg().equals(p) || source.pkg().startsWith(p + "."));
            if (hidden) {
                source.primaryType().ifPresent(fqn -> map.hide(classId(fqn)));
            }
        }
    }

    // --- общее -------------------------------------------------------------------------------------------------

    private Optional<String> annotationValue(Source source, AnnotationExpr annotation, String member) {
        if (annotation.isSingleMemberAnnotationExpr()) {
            return member.equals("value") ? index.evaluate(source, annotation.asSingleMemberAnnotationExpr().getMemberValue())
                    : Optional.empty();
        }
        if (annotation.isNormalAnnotationExpr()) {
            return annotation.asNormalAnnotationExpr().getPairs().stream().filter(p -> p.getNameAsString().equals(member)).findFirst()
                    .flatMap(p -> index.evaluate(source, p.getValue()));
        }
        return Optional.empty();
    }

    private static int line(Node node) {
        return node.getBegin().map(p -> p.line).orElse(0);
    }
}
