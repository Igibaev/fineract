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
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.ClassExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import net.sourceforge.pmd.cpd.CPDConfiguration;
import net.sourceforge.pmd.cpd.CpdAnalysis;
import net.sourceforge.pmd.cpd.Mark;
import net.sourceforge.pmd.cpd.Match;
import net.sourceforge.pmd.lang.Language;
import net.sourceforge.pmd.lang.LanguageRegistry;
import org.apache.fineract.cutter.CodeMap.Origin;
import org.apache.fineract.cutter.SourceIndex.Source;

/**
 * Расширения карты всего монолита (срез 3, T3.3): фоновые задачи, клиенты внешних сервисов, новый конвейер команд,
 * reflection, дубли кода (PMD CPD). Всё распознаётся по синтаксису, без LLM.
 */
final class MapExtensions {

    private static final Map<String, String> BATCH_TYPES = Map.of("Tasklet", "tasklet", "ItemProcessor", "item_processor", "ItemReader",
            "item_reader", "ItemStreamReader", "item_reader", "ItemWriter", "item_writer", "ItemStreamWriter", "item_writer");

    /** Префикс импорта -> технология клиента внешнего сервиса. Порядок важен: первое совпадение. */
    private static final Map<String, String> EXTERNAL = new LinkedHashMap<>();

    static {
        EXTERNAL.put("org.springframework.web.client.RestTemplate", "rest_template");
        EXTERNAL.put("org.springframework.web.client.RestClient", "rest_client");
        EXTERNAL.put("org.springframework.web.reactive.function.client.WebClient", "web_client");
        EXTERNAL.put("org.springframework.cloud.openfeign.", "feign");
        EXTERNAL.put("feign.", "feign");
        EXTERNAL.put("retrofit2.", "retrofit");
        EXTERNAL.put("org.springframework.kafka.", "kafka");
        EXTERNAL.put("org.apache.kafka.clients.", "kafka");
        EXTERNAL.put("org.springframework.jms.", "jms");
        EXTERNAL.put("jakarta.jms.", "jms");
        EXTERNAL.put("javax.jms.", "jms");
    }

    private static final Set<String> TYPED_COMMAND_BASES = Set.of("Command", "HookableCommand");

    private final SourceIndex index;
    private final CodeMap map;
    private final CutterConfig config;

    MapExtensions(SourceIndex index, CodeMap map, CutterConfig config) {
        this.index = index;
        this.map = map;
        this.config = config;
    }

    void run() throws IOException {
        jobs();
        externalClients();
        typedCommands();
        reflection();
        duplicates();
    }

    private static String classId(String fqn) {
        return "class:" + fqn;
    }

    private static int line(Node node) {
        return node.getBegin().map(p -> p.line).orElse(0);
    }

    // --- фоновые задачи -----------------------------------------------------------------------------------

    private void jobs() {
        for (Source source : index.sources()) {
            for (TypeDeclaration<?> type : source.cu().getTypes()) {
                Set<String> kinds = new TreeSet<>();
                if (type instanceof ClassOrInterfaceDeclaration declaration) {
                    for (ClassOrInterfaceType base : declaration.getImplementedTypes()) {
                        Optional.ofNullable(BATCH_TYPES.get(base.getNameAsString())).ifPresent(kinds::add);
                    }
                }
                for (MethodDeclaration method : type.getMethods()) {
                    if (method.getAnnotationByName("Scheduled").isPresent()) {
                        kinds.add("scheduled");
                    }
                }
                if (!kinds.isEmpty()) {
                    map.node(classId(SourceIndex.qualify(source.pkg(), type.getNameAsString())), "class", true,
                            Map.of("background_job", String.join(",", kinds)));
                }
            }
        }
        String enumFqn = config.raw().path("jobs").path("name_enum").asText("");
        Optional<Source> enumSource = index.sourceOfType(enumFqn);
        Optional<EnumDeclaration> declaration = enumSource.flatMap(s -> s.cu().getTypes().stream().filter(t -> t instanceof EnumDeclaration)
                .map(t -> (EnumDeclaration) t).filter(t -> SourceIndex.qualify(s.pkg(), t.getNameAsString()).equals(enumFqn)).findFirst());
        if (declaration.isEmpty()) {
            map.problem("jobs.name_enum not found in sources: " + enumFqn);
            return;
        }
        Set<String> names = new TreeSet<>();
        declaration.get().getEntries().forEach(e -> names.add(e.getNameAsString()));
        names.forEach(n -> map.node("job_name:" + n, "job_name", true, Map.of("enum", enumFqn)));
        String simple = enumFqn.substring(enumFqn.lastIndexOf('.') + 1);
        for (Source source : index.sources()) {
            Optional<String> from = source.primaryType();
            if (from.isEmpty() || from.get().equals(enumFqn)) {
                continue;
            }
            Map<String, Integer> used = new TreeMap<>();
            for (FieldAccessExpr access : source.cu().findAll(FieldAccessExpr.class)) {
                if (access.getScope() instanceof NameExpr scope && scope.getNameAsString().equals(simple) && names.contains(access.getNameAsString())
                        && index.resolveType(source, simple).filter(enumFqn::equals).isPresent()) {
                    used.merge(access.getNameAsString(), line(access), Math::min);
                }
            }
            used.forEach((name, at) -> map.edge(classId(from.get()), "job_name:" + name, "uses_job_name", Origin.CODE, source.path(), at, Map.of()));
        }
    }

    // --- клиенты внешних сервисов -------------------------------------------------------------------------

    private void externalClients() {
        for (Source source : index.sources()) {
            Optional<String> from = source.primaryType();
            if (from.isEmpty()) {
                continue;
            }
            Map<String, Integer> techs = new TreeMap<>();
            source.cu().getImports().forEach(imp -> {
                String name = imp.getNameAsString() + (imp.isAsterisk() ? "." : "");
                EXTERNAL.entrySet().stream().filter(e -> name.startsWith(e.getKey())).findFirst()
                        .ifPresent(e -> techs.merge(e.getValue(), line(imp), Math::min));
            });
            techs.forEach((tech, at) -> {
                String id = "external_client:" + tech + ":" + from.get();
                map.node(id, "external_client", true, Map.of("tech", tech, "owner", from.get()));
                map.edge(classId(from.get()), id, "uses_external", Origin.CODE, source.path(), at, Map.of());
            });
        }
    }

    // --- новый конвейер команд ----------------------------------------------------------------------------

    private void typedCommands() {
        Map<String, String> commandRequest = new TreeMap<>();
        Map<String, Source> commandSource = new TreeMap<>();
        Map<String, Integer> commandLine = new TreeMap<>();
        List<String[]> handlers = new ArrayList<>();
        for (Source source : index.sources()) {
            for (TypeDeclaration<?> type : source.cu().getTypes()) {
                if (!(type instanceof ClassOrInterfaceDeclaration declaration)) {
                    continue;
                }
                String fqn = SourceIndex.qualify(source.pkg(), type.getNameAsString());
                for (ClassOrInterfaceType base : declaration.getExtendedTypes()) {
                    firstTypeArgument(base).filter(a -> TYPED_COMMAND_BASES.contains(base.getNameAsString())).ifPresent(request -> {
                        commandRequest.put(fqn, resolved(source, request));
                        commandSource.put(fqn, source);
                        commandLine.put(fqn, line(base));
                    });
                }
                for (ClassOrInterfaceType base : declaration.getImplementedTypes()) {
                    if (base.getNameAsString().equals("CommandHandler")) {
                        firstTypeArgument(base).ifPresent(request -> handlers.add(new String[] { fqn, resolved(source, request), source.path(),
                                String.valueOf(line(base)) }));
                    }
                }
            }
        }
        commandRequest.forEach((fqn, request) -> map.node("typed_command:" + fqn, "typed_command", true, Map.of("request", request)));
        for (String[] handler : handlers) {
            commandRequest.forEach((command, request) -> {
                if (request.equals(handler[1])) {
                    map.edge("typed_command:" + command, classId(handler[0]), "handled_by", Origin.CODE, handler[2], Integer.parseInt(handler[3]),
                            Map.of());
                }
            });
        }
        for (Source source : index.sources()) {
            Optional<String> from = source.primaryType();
            if (from.isEmpty()) {
                continue;
            }
            for (MethodCallExpr call : source.cu().findAll(MethodCallExpr.class)) {
                if (!call.getNameAsString().equals("dispatch")) {
                    continue;
                }
                for (Expression argument : call.getArguments()) {
                    String typeName = argument instanceof ObjectCreationExpr creation ? creation.getType().getNameAsString()
                            : argument instanceof NameExpr name ? createdType(call, name.getNameAsString()) : null;
                    if (typeName == null) {
                        continue;
                    }
                    index.resolveType(source, typeName).filter(commandRequest::containsKey)
                            .ifPresent(command -> map.edge(classId(from.get()), "typed_command:" + command, "dispatches_command", Origin.CODE,
                                    source.path(), line(call), Map.of("via", "CommandDispatcher.dispatch")));
                }
            }
        }
    }

    /** Тип {@code new X()} в объявлении переменной с этим именем в том же методе (или конструкторе), что и вызов. */
    private static String createdType(Node call, String variable) {
        Node scope = call;
        while (scope.getParentNode().isPresent() && !(scope instanceof com.github.javaparser.ast.body.CallableDeclaration<?>)) {
            scope = scope.getParentNode().get();
        }
        for (VariableDeclarator declarator : scope.findAll(VariableDeclarator.class)) {
            if (declarator.getNameAsString().equals(variable) && declarator.getInitializer().filter(ObjectCreationExpr.class::isInstance).isPresent()) {
                return ((ObjectCreationExpr) declarator.getInitializer().get()).getType().getNameAsString();
            }
        }
        return null;
    }

    private static Optional<String> firstTypeArgument(ClassOrInterfaceType type) {
        return type.getTypeArguments().filter(a -> !a.isEmpty()).map(a -> a.get(0)).filter(t -> t.isClassOrInterfaceType())
                .map(t -> t.asClassOrInterfaceType().getNameAsString());
    }

    private String resolved(Source source, String simpleName) {
        return index.resolveType(source, simpleName).orElse(simpleName);
    }

    // --- reflection ---------------------------------------------------------------------------------------

    private void reflection() {
        for (Source source : index.sources()) {
            Optional<String> from = source.primaryType();
            if (from.isEmpty()) {
                continue;
            }
            for (MethodCallExpr call : source.cu().findAll(MethodCallExpr.class)) {
                if (call.getArguments().isEmpty()) {
                    continue;
                }
                Expression argument = call.getArgument(0);
                String target;
                if (call.getNameAsString().equals("forName") && call.getScope().filter(s -> s.toString().equals("Class")).isPresent()) {
                    Optional<String> name = index.evaluate(source, argument);
                    target = name.filter(n -> index.sourceOfType(n).isPresent()).map(MapExtensions::classId)
                            .orElse("dynamic:class:" + name.orElse("?"));
                } else if (call.getNameAsString().equals("getBean") && !(argument instanceof ClassExpr)) {
                    target = "dynamic:bean:" + index.evaluate(source, argument).orElse("?");
                } else {
                    continue;
                }
                if (target.startsWith("dynamic:")) {
                    map.node(target, "dynamic_target", true, Map.of());
                }
                map.edge(classId(from.get()), target, "dynamic_lookup", Origin.SUSPECTED, source.path(), line(call), Map.of());
            }
        }
    }

    // --- дубли кода ---------------------------------------------------------------------------------------

    private void duplicates() throws IOException {
        int minTokens = (int) config.number("duplicates", "min_tokens");
        Map<Path, Source> byPath = new TreeMap<>();
        index.sources().forEach(s -> byPath.put(index.root().resolve(s.path()).toAbsolutePath().normalize(), s));
        CPDConfiguration cpd = new CPDConfiguration(LanguageRegistry.CPD);
        cpd.setMinimumTileSize(minTokens);
        cpd.setSourceEncoding(StandardCharsets.UTF_8);
        Language java = LanguageRegistry.CPD.getLanguageById("java");
        List<Match> matches = new ArrayList<>();
        try (CpdAnalysis analysis = CpdAnalysis.create(cpd)) {
            byPath.keySet().forEach(p -> analysis.files().addFile(p, java));
            analysis.performAnalysis(report -> matches.addAll(report.getMatches()));
        }
        for (Match match : matches) {
            List<Mark> marks = new ArrayList<>(match.getMarkSet());
            for (int i = 0; i < marks.size(); i++) {
                for (int j = 0; j < marks.size(); j++) {
                    Optional<Source> a = source(byPath, marks.get(i));
                    Optional<Source> b = source(byPath, marks.get(j));
                    if (a.isEmpty() || b.isEmpty() || a.get().primaryType().isEmpty() || b.get().primaryType().isEmpty()) {
                        continue;
                    }
                    String left = a.get().primaryType().get();
                    String right = b.get().primaryType().get();
                    if (left.compareTo(right) < 0) {
                        map.edge(classId(left), classId(right), "duplicates", Origin.CODE, a.get().path(),
                                marks.get(i).getLocation().getStartLine(), Map.of("tokens", String.valueOf(match.getTokenCount()), "with_line",
                                        String.valueOf(marks.get(j).getLocation().getStartLine())));
                    }
                }
            }
        }
    }

    private static Optional<Source> source(Map<Path, Source> byPath, Mark mark) {
        String file = mark.getLocation().getFileId().getAbsolutePath();
        return Optional.ofNullable(byPath.get(Path.of(file).toAbsolutePath().normalize()));
    }
}
