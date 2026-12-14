package dasniko.copiedcode.plugin;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.PackageDeclaration;
import com.github.javaparser.ast.body.AnnotationMemberDeclaration;
import com.github.javaparser.ast.body.CompactConstructorDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.EnumConstantDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.ArrayInitializerExpr;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MemberValuePair;
import com.github.javaparser.ast.expr.NormalAnnotationExpr;
import com.github.javaparser.ast.expr.SingleMemberAnnotationExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import com.github.javaparser.ast.expr.TextBlockLiteralExpr;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Finds {@code @CopiedFrom} and {@code @CopiedFromKeycloak} usages in local Java sources.
 * The annotations have source retention, so they are read from the parsed sources, matched by their qualified name.
 * Each of several annotations on one local element, repeated or in their container annotation, becomes an element of its own.
 */
class AnnotationScanner {

	private static final Set<String> RELEVANT_ATTRIBUTES = Set.of("artifact", "source", "version");

	private final JavaParser parser = Parsers.create();

	record Result(List<AnnotatedElement> elements, Map<Path, String> parseProblems) {
	}

	/**
	 * @param encoding encoding of the source files; undecodable bytes are replaced, as the local code itself is never compared
	 */
	Result scan(List<Path> sourceRoots, Charset encoding) throws IOException {
		List<AnnotatedElement> elements = new ArrayList<>();
		Map<Path, String> problems = new LinkedHashMap<>();
		for (Path root : sourceRoots) {
			if (!Files.isDirectory(root)) {
				continue;
			}
			List<Path> files;
			try (Stream<Path> walk = Files.walk(root)) {
				files = walk.filter(p -> p.toString().endsWith(".java") && Files.isRegularFile(p)).sorted().toList();
			}
			for (Path file : files) {
				String content = new String(Files.readAllBytes(file), encoding);
				if (!content.contains(AnnotatedElement.Kind.GENERIC.simpleName())) {
					continue; // cheap pre-filter, also matches CopiedFromKeycloak
				}
				try {
					elements.addAll(scan(file, Parsers.parse(parser, content)));
				} catch (Parsers.UnparseableException e) {
					problems.put(file, e.getMessage());
				}
			}
		}
		return new Result(elements, problems);
	}

	/**
	 * One annotation found on a local element: written directly, repeated, or inside its container annotation.
	 *
	 * @param error why the annotation cannot be read, e.g. a container with something else than the annotation in it
	 */
	private record Usage(AnnotatedElement.Kind kind, AnnotationExpr annotation, Node annotated, String error) {

		int line() {
			return annotation.getBegin().map(p -> p.line).orElse(0);
		}

		int column() {
			return annotation.getBegin().map(p -> p.column).orElse(0);
		}
	}

	/**
	 * Identifies an upstream element, regardless of the version, to find annotations of one local element referencing it twice.
	 * A {@code null} artifactId (to be detected) is only equal to another one to be detected.
	 */
	private record UpstreamKey(String groupId, String artifactId, SourceRef source) {
	}

	List<AnnotatedElement> scan(Path file, CompilationUnit cu) {
		List<Usage> usages = new ArrayList<>();
		for (AnnotationExpr annotation : cu.findAll(AnnotationExpr.class)) {
			Optional<Node> parent = annotation.getParentNode();
			if (parent.isEmpty() || parent.get() instanceof Expression || parent.get() instanceof MemberValuePair) {
				continue; // an annotation inside another one, a container is read as a whole
			}
			Optional<AnnotatedElement.Kind> kind = kindOf(annotation, cu);
			if (kind.isPresent()) {
				usages.add(new Usage(kind.get(), annotation, parent.get(), null));
			} else {
				containerKindOf(annotation, cu).ifPresent(k -> usages.addAll(unwrap(k, annotation, parent.get(), cu)));
			}
		}
		// source order: JavaParser visits a record's body before its components
		usages.sort(Comparator.comparingInt(Usage::line).thenComparingInt(Usage::column));

		Map<Node, List<Integer>> byElement = new IdentityHashMap<>();
		for (int i = 0; i < usages.size(); i++) {
			byElement.computeIfAbsent(usages.get(i).annotated(), n -> new ArrayList<>()).add(i);
		}
		List<AnnotatedElement> elements = new ArrayList<>();
		for (Usage usage : usages) {
			elements.add(toElement(file, usage, byElement.get(usage.annotated()).size() > 1));
		}
		byElement.values().stream().filter(indexes -> indexes.size() > 1).forEach(indexes -> markDuplicates(elements, indexes));
		return elements;
	}

	/**
	 * The annotations in a container such as {@code @CopiedFrom.List({@CopiedFrom(...), @CopiedFrom(...)})}.
	 */
	private static List<Usage> unwrap(AnnotatedElement.Kind kind, AnnotationExpr container, Node annotated, CompilationUnit cu) {
		Optional<Expression> value = switch (container) {
			case SingleMemberAnnotationExpr single -> Optional.of(single.getMemberValue());
			case NormalAnnotationExpr normal -> normal.getPairs().stream()
				.filter(pair -> pair.getNameAsString().equals("value"))
				.map(MemberValuePair::getValue)
				.findFirst();
			default -> Optional.empty();
		};
		List<Expression> values = value.map(v -> v instanceof ArrayInitializerExpr array ? List.copyOf(array.getValues()) : List.of(v))
			.orElse(List.of());
		List<Usage> usages = new ArrayList<>();
		for (Expression v : values) {
			if (v instanceof AnnotationExpr annotation && kindOf(annotation, cu).filter(kind::equals).isPresent()) {
				usages.add(new Usage(kind, annotation, annotated, null));
			} else {
				usages.add(new Usage(kind, container, annotated, "@" + kind.simpleName() + ".List must contain @" + kind.simpleName()
					+ " annotations only, but contains '" + v + "'"));
			}
		}
		return usages;
	}

	/**
	 * Annotations of one local element referencing the same upstream element are invalid, as they would be checked twice.
	 * References that are invalid anyway are left out.
	 */
	private static void markDuplicates(List<AnnotatedElement> elements, List<Integer> indexes) {
		Map<UpstreamKey, List<Integer>> byUpstream = new LinkedHashMap<>();
		for (int i : indexes) {
			try {
				CopiedCodeReference ref = CopiedCodeReference.from(elements.get(i));
				byUpstream.computeIfAbsent(new UpstreamKey(ref.groupId(), ref.artifactId(), ref.source()), k -> new ArrayList<>()).add(i);
			} catch (InvalidReferenceException e) {
				// reported as INVALID with its own message
			}
		}
		for (var entry : byUpstream.entrySet()) {
			List<Integer> same = entry.getValue();
			if (same.size() < 2) {
				continue;
			}
			UpstreamKey key = entry.getKey();
			String upstream = key.groupId() + ":" + (key.artifactId() == null ? "?" : key.artifactId()) + " " + key.source();
			for (int i : same) {
				List<String> otherLines = same.stream().filter(j -> j != i).map(j -> String.valueOf(elements.get(j).line())).toList();
				elements.set(i, elements.get(i).withError("references the same upstream element " + upstream
					+ " as the annotation in line " + String.join(", ", otherLines)));
			}
		}
	}

	private static Optional<AnnotatedElement.Kind> kindOf(AnnotationExpr annotation, CompilationUnit cu) {
		String name = annotation.getNameAsString();
		for (AnnotatedElement.Kind kind : AnnotatedElement.Kind.values()) {
			if (name.equals(kind.qualifiedName)) {
				return Optional.of(kind);
			}
			if (name.equals(kind.simpleName()) && isVisible(kind.qualifiedName, cu)) {
				return Optional.of(kind);
			}
		}
		return Optional.empty();
	}

	/**
	 * Matches the container annotation written as {@code a.b.CopiedFrom.List}, as {@code CopiedFrom.List} or as an imported
	 * {@code List}.
	 */
	private static Optional<AnnotatedElement.Kind> containerKindOf(AnnotationExpr annotation, CompilationUnit cu) {
		String name = annotation.getNameAsString();
		for (AnnotatedElement.Kind kind : AnnotatedElement.Kind.values()) {
			if (name.equals(kind.containerName())
				|| name.equals(kind.simpleName() + ".List") && isVisible(kind.qualifiedName, cu)
				|| name.equals("List") && isVisible(kind.containerName(), cu)) {
				return Optional.of(kind);
			}
		}
		return Optional.empty();
	}

	/**
	 * Whether the type is visible by its simple name: in the same package, or imported. A nested type can also be imported
	 * statically; a static import of a top-level type does not compile, so static imports need no special treatment.
	 */
	private static boolean isVisible(String qualifiedName, CompilationUnit cu) {
		String packageName = qualifiedName.substring(0, qualifiedName.lastIndexOf('.'));
		if (cu.getPackageDeclaration().map(PackageDeclaration::getNameAsString).filter(packageName::equals).isPresent()) {
			return true;
		}
		for (ImportDeclaration imp : cu.getImports()) {
			String imported = imp.getNameAsString();
			if (imp.isAsterisk() ? imported.equals(packageName) : imported.equals(qualifiedName)) {
				return true;
			}
		}
		return false;
	}

	private static AnnotatedElement toElement(Path file, Usage usage, boolean repeated) {
		List<String> errors = new ArrayList<>();
		Map<String, String> attributes = new HashMap<>();
		if (usage.error() != null) {
			errors.add(usage.error());
		} else if (usage.annotation() instanceof NormalAnnotationExpr normal) {
			normal.getPairs().stream()
				.filter(pair -> RELEVANT_ATTRIBUTES.contains(pair.getNameAsString()))
				.forEach(pair -> stringValue(pair.getValue()).ifPresentOrElse(
					value -> attributes.put(pair.getNameAsString(), value),
					() -> errors.add(pair.getNameAsString() + " must be a string literal, but is '" + pair.getValue() + "'")));
		} else {
			errors.add("source and version are missing");
		}

		Node annotated = usage.annotated();
		String localElement = null;
		MemberRef defaultMember = null;
		switch (annotated) {
			case MethodDeclaration m -> defaultMember = new MemberRef(m.getNameAsString(), TypeNames.of(m.getParameters()));
			case ConstructorDeclaration c -> defaultMember = new MemberRef(MemberRef.CONSTRUCTOR, TypeNames.of(c.getParameters()));
			case CompactConstructorDeclaration c -> {
				// the compact form of the canonical constructor, whose parameters are the record components
				List<Parameter> components = c.findAncestor(RecordDeclaration.class).map(RecordDeclaration::getParameters).orElseThrow();
				defaultMember = new MemberRef(MemberRef.CONSTRUCTOR, TypeNames.of(components));
			}
			case AnnotationMemberDeclaration a -> defaultMember = new MemberRef(a.getNameAsString(), List.of());
			case EnumConstantDeclaration e -> defaultMember = new MemberRef(e.getNameAsString(), null);
			case Parameter p when p.getParentNode().filter(RecordDeclaration.class::isInstance).isPresent() ->
				defaultMember = new MemberRef(p.getNameAsString(), null);
			case FieldDeclaration f -> {
				List<String> names = f.getVariables().stream().map(VariableDeclarator::getNameAsString).toList();
				if (names.size() == 1) {
					defaultMember = new MemberRef(names.getFirst(), null);
				} else if (usage.error() == null && !attributes.getOrDefault("source", "").contains("#")) {
					errors.add("source must name the member, the field declaration declares several variables " + names);
				}
				localElement = enclosingType(f).map(t -> qualifiedName(t) + "#").orElse("?#") + String.join(",", names);
			}
			case TypeDeclaration<?> t -> localElement = qualifiedName(t);
			default -> {
				localElement = annotated.getClass().getSimpleName();
				errors.add("unsupported annotation target");
			}
		}
		if (localElement == null) {
			Optional<TypeDeclaration<?>> type = enclosingType(annotated);
			localElement = type.map(AnnotationScanner::qualifiedName).orElse("?") + "#"
				+ defaultMember.describe(type.map(TypeDeclaration::getNameAsString).orElse(null));
		}
		return new AnnotatedElement(usage.kind(), file, usage.line(), localElement, defaultMember, Map.copyOf(attributes),
			List.copyOf(errors), repeated);
	}

	private static Optional<String> stringValue(Expression expression) {
		return switch (expression) {
			case StringLiteralExpr s -> Optional.of(s.asString());
			case TextBlockLiteralExpr t -> Optional.of(t.asString());
			case BinaryExpr b when b.getOperator() == BinaryExpr.Operator.PLUS ->
				stringValue(b.getLeft()).flatMap(left -> stringValue(b.getRight()).map(right -> left + right));
			default -> Optional.empty();
		};
	}

	private static Optional<TypeDeclaration<?>> enclosingType(Node member) {
		return member.findAncestor(TypeDeclaration.class).map(t -> (TypeDeclaration<?>) t);
	}

	private static String qualifiedName(TypeDeclaration<?> type) {
		return type.getFullyQualifiedName().orElseGet(type::getNameAsString);
	}
}
