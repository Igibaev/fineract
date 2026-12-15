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

    private final SourceIndex index;
    private final String piece;
    private final CodeMap map;

    /** Команда старого конвейера: пара сущность и действие. */
    private record Command(String entity, String action) {

        String id() {
            return "command:" + entity + ":" + action;
        }
    }

    private record TableRef(String table, int line) {}

    private MapBuilder(SourceIndex index, String piece, String commit) {
        this.index = index;
        this.piece = piece;
        this.map = new CodeMap(piece, commit);
    }

    public static CodeMap build(Path repoRoot, String piece, String commit) throws IOException {
        SourceIndex index = SourceIndex.scan(repoRoot);
        MapBuilder builder = new MapBuilder(index, piece, commit);
        builder.run();
        return builder.map;
    }

    private void run() throws IOException {
        index.problems().forEach(map::problem);

        Map<String, List<String>> createdIn = liquibaseTables();
        Map<String, String> entityTable = new TreeMap<>();
        Set<String> pieceTables = new TreeSet<>();
        for (Source source : index.sources()) {
            entityTables(source, entityTable, pieceTables);
        }
        Set<String> knownTables = new HashSet<>(createdIn.keySet());
        knownTables.addAll(entityTable.values());

        for (Source source : index.sources()) {
            if (inPiece(source)) {
                classNode(source);
                restEndpoints(source);
            }
            classDependencies(source);
            repositoryAccess(source, entityTable, pieceTables);
            sqlAccess(source, knownTables, pieceTables);
        }
        for (String table : pieceTables) {
            Map<String, String> attrs = new TreeMap<>();
            if (createdIn.containsKey(table)) {
                attrs.put("created_in", String.join(";", createdIn.get(table)));
            } else {
                map.problem("table without createTable in Liquibase changelogs: " + table);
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
        return source.pkg().equals(piece) || source.pkg().startsWith(piece + ".");
    }

    private boolean inPiece(String fqn) {
        return fqn.startsWith(piece + ".");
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

    private void entityTables(Source source, Map<String, String> entityTable, Set<String> pieceTables) {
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
            if (inPiece(source)) {
                pieceTables.add(name.get());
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

    private void sqlAccess(Source source, Set<String> knownTables, Set<String> pieceTables) {
        Optional<String> from = source.primaryType();
        if (from.isEmpty()) {
            return;
        }
        Map<String, Integer> writes = new TreeMap<>();
        Map<String, Integer> reads = new TreeMap<>();
        for (StringLiteralExpr literal : source.cu().findAll(StringLiteralExpr.class)) {
            scanSql(literal.asString(), line(literal), knownTables, writes, reads);
        }
        for (TextBlockLiteralExpr block : source.cu().findAll(TextBlockLiteralExpr.class)) {
            scanSql(block.asString(), line(block), knownTables, writes, reads);
        }
        sqlEdges(source, from.get(), writes, "sql_write", pieceTables);
        sqlEdges(source, from.get(), reads, "sql_read", pieceTables);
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
