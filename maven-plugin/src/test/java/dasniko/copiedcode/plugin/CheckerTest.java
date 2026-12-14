package dasniko.copiedcode.plugin;

import dasniko.copiedcode.plugin.CheckResult.Status;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class CheckerTest {

	private static final String V1 = """
		package up;

		public class Foo {
			public static final int LIMIT = 10;

			/** Adds. */
			public int add(int a, int b) {
				return a + b;
			}

			public int add(int a, int b, int c) {
				return a + b + c;
			}

			public String name() {
				return "foo";
			}

			public void gone() {
			}

			public void at(java.util.Date date) {
			}

			public void at(java.sql.Date date) {
			}

			public static final int A = 1, B = 2;

			public enum Mode {
				FAST, SLOW
			}

			public record Point(int x, int y) {
				public Point {
					if (x < 0) {
						throw new IllegalArgumentException();
					}
				}
			}

			public @interface Marker {
				String value() default "";
			}

			public static class Inner {
				public Inner(String s) {
				}
			}
		}
		""";

	private static final String V2 = """
		package up;

		public class Foo {
			public static final int LIMIT = 20;

			/**
			 * Adds two numbers.
			 */
			public int add(int a,
						   int b) {
				// reformatted, comment added
				return a + b;
			}

			public int add(int a, int b, int c) {
				return Math.addExact(a, Math.addExact(b, c));
			}

			public String name() {
				return "foo";
			}

			public String name(String prefix) {
				return prefix + "foo";
			}

			public void at(java.util.Date date) {
			}

			public void at(java.sql.Date date) {
			}

			public static final int A = 1, B = 3;

			public enum Mode {
				FAST
			}

			public record Point(int x, int y) {
				public Point {
					if (x < 0 || y < 0) {
						throw new IllegalArgumentException();
					}
				}
			}

			public @interface Marker {
				String value() default "none";
			}

			public static class Inner {
				public Inner(String s) {
				}
			}
		}
		""";

	@TempDir
	Path tmp;

	private final Map<Gav, Path> jars = new HashMap<>();
	private final List<Gav> resolvedSources = new ArrayList<>();
	private final List<Upstream> upstreams = new ArrayList<>();
	private final List<Dependency> dependencies = new ArrayList<>();

	@BeforeEach
	void setUp() throws IOException {
		jars.put(new Gav("g", "a", "1"), jar("a-1-sources", Map.of("up/Foo.java", V1)));
		jars.put(new Gav("g", "a", "2"), jar("a-2-sources", Map.of("up/Foo.java", V2)));
		jars.put(new Gav("org.keycloak", "kc-other", "2"), jar("other-2-sources", Map.of("kc/Other.java", "package kc; class Other {}")));
		jars.put(new Gav("org.keycloak", "kc-core", "1"), jar("kc-1-sources", Map.of("kc/Core.java", "package kc; class Core { int x; }")));
		jars.put(new Gav("org.keycloak", "kc-core", "2"), jar("kc-2-sources", Map.of("kc/Core.java",
			"package kc; class Core { long x; static class Nested {} }")));

		dependencies.add(new Dependency(new Gav("g", "a", "2"), jar("a-2", Map.of("up/Foo.class", ""))));
		dependencies.add(new Dependency(new Gav("org.keycloak", "kc-core", "2"),
			jar("kc-2", Map.of("kc/Core.class", "", "kc/Core$Nested.class", ""))));
		dependencies.add(new Dependency(new Gav("org.keycloak", "kc-other", "2"), jar("other-2", Map.of("kc/Other.class", ""))));
	}

	private Path jar(String name, Map<String, String> entries) throws IOException {
		Path jar = tmp.resolve(name + ".jar");
		try (OutputStream out = Files.newOutputStream(jar); ZipOutputStream zip = new ZipOutputStream(out)) {
			for (var entry : entries.entrySet()) {
				zip.putNextEntry(new ZipEntry(entry.getKey()));
				zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
			}
		}
		return jar;
	}

	private CheckResult check(String source) {
		return check(source, null);
	}

	private CheckResult check(String source, MemberRef defaultMember) {
		return check(AnnotatedElement.Kind.GENERIC, "g:a", source, "1", defaultMember);
	}

	private CheckResult check(AnnotatedElement.Kind kind, String artifact, String source, String version, MemberRef defaultMember) {
		Map<String, String> attributes = new HashMap<>(Map.of("source", source, "version", version));
		if (artifact != null) {
			attributes.put("artifact", artifact);
		}
		var element = new AnnotatedElement(kind, Path.of("Local.java"), 1, "Local", defaultMember, attributes, List.of(), false);
		return checker().check(element);
	}

	private Checker checker() {
		Checker.SourcesResolver resolver = gav -> {
			resolvedSources.add(gav);
			return Optional.ofNullable(jars.get(gav));
		};
		return new Checker(resolver,
			new VersionResolver(upstreams, dependencies.stream().map(Dependency::gav).toList(), List.of()), dependencies, true);
	}

	@Test
	void checksEachOfSeveralAnnotationsOnItsOwn() {
		var elements = new AnnotationScanner().scan(Path.of("Local.java"), Parsers.create().parse("""
			package de.example;

			import dasniko.copiedcode.CopiedFrom;
			import dasniko.copiedcode.CopiedFromKeycloak;

			class Local {
				@CopiedFrom(artifact = "g:a", source = "up.Foo", version = "1")
				@CopiedFromKeycloak(artifact = "kc-core", source = "kc.Core#x", version = "1", modified = true)
				int add(int a, int b, int c) {
					return a + b + c;
				}

				@CopiedFrom(artifact = "g:a", source = "up.Foo", version = "1")
				int add(int a, int b) {
					return a + b;
				}
			}
			""").getResult().orElseThrow());
		var checker = checker();
		var results = elements.stream().map(checker::check).toList();

		assertThat(results).extracting(CheckResult::status, CheckResult::name).containsExactly(
			tuple(Status.CHANGED, "de.example.Local#add(int, int, int) from up.Foo#add(int, int, int)"),
			tuple(Status.CHANGED, "de.example.Local#add(int, int, int) from kc.Core#x"),
			tuple(Status.UNCHANGED, "de.example.Local#add(int, int)"));
		assertThat(results.get(0).diff()).contains("+    return Math.addExact(a, Math.addExact(b, c));");
		assertThat(results.get(1).diff()).contains("-int x;", "+long x;");

		Set<String> taken = new HashSet<>();
		assertThat(results.subList(0, 2)).extracting(r -> CheckMojo.diffFileName(r.diffName(), taken)).containsExactly(
			"de.example.Local#add(int,_int,_int)@Foo#add(int,_int,_int).diff", "de.example.Local#add(int,_int,_int)@Core#x.diff");
	}

	@Test
	void separatesUnchangedAndChangedUpstreamOfOneElement() {
		var elements = new AnnotationScanner().scan(Path.of("Local.java"), Parsers.create().parse("""
			package de.example;

			import dasniko.copiedcode.CopiedFrom;

			class Local {
				@CopiedFrom(artifact = "g:a", source = "up.Foo#add(int, int)", version = "1")
				@CopiedFrom(artifact = "g:a", source = "up.Foo#add(int, int, int)", version = "1")
				int add(int... values) {
					return java.util.Arrays.stream(values).sum();
				}
			}
			""").getResult().orElseThrow());
		var checker = checker();
		var results = elements.stream().map(checker::check).toList();

		assertThat(results).extracting(CheckResult::status, CheckResult::source)
			.containsExactly(tuple(Status.UNCHANGED, "up.Foo#add(int, int)"), tuple(Status.CHANGED, "up.Foo#add(int, int, int)"));
		assertThat(results.get(0).diff()).isEmpty();
		assertThat(results.get(1).diff()).isNotEmpty();
		assertThat(CheckMojo.diffFileName(results.get(1).diffName(), new HashSet<>()))
			.isEqualTo("de.example.Local#add(int...)@Foo#add(int,_int,_int).diff");
	}

	@Test
	void invalidOneOfSeveralAnnotationsNamesItsSource() {
		var elements = new AnnotationScanner().scan(Path.of("Local.java"), Parsers.create().parse("""
			import dasniko.copiedcode.CopiedFrom;
			class Local {
				@CopiedFrom(artifact = "g:a", source = "up.Foo#name()", version = "1")
				@CopiedFrom(artifact = "g", source = "up.Foo#add(int, int)", version = "1")
				String name() { return "foo"; }
			}
			""").getResult().orElseThrow());
		var result = checker().check(elements.get(1));
		assertThat(result.status()).isEqualTo(Status.INVALID);
		assertThat(result.name()).isEqualTo("Local#name() from up.Foo#add(int, int)");
	}

	@Test
	void ignoresFormattingAndComments() {
		assertThat(check("up.Foo#add(int, int)").status()).isEqualTo(Status.UNCHANGED);
	}

	@Test
	void detectsChangedMethodWithDiff() {
		var result = check("up.Foo#add(int, int, int)");
		assertThat(result.status()).isEqualTo(Status.CHANGED);
		assertThat(result.upstream()).isEqualTo("g:a up.Foo#add(int, int, int) 1 -> 2");
		assertThat(result.diff()).contains("--- g:a:1", "+++ g:a:2", "-    return a + b + c;",
			"+    return Math.addExact(a, Math.addExact(b, c));");
	}

	@Test
	void usesDefaultMemberOfAnnotatedMethod() {
		assertThat(check("up.Foo", new MemberRef("add", List.of("int", "int", "int"))).status()).isEqualTo(Status.CHANGED);
		assertThat(check("up.Foo", new MemberRef("name", List.of())).status()).isEqualTo(Status.UNCHANGED);
	}

	@Test
	void comparesFields() {
		assertThat(check("up.Foo#LIMIT").status()).isEqualTo(Status.CHANGED);
	}

	@Test
	void comparesOnlyTheReferencedVariableOfAFieldDeclaration() {
		assertThat(check("up.Foo#A").status()).isEqualTo(Status.UNCHANGED);
		var result = check("up.Foo#B");
		assertThat(result.status()).isEqualTo(Status.CHANGED);
		assertThat(result.diff()).contains("-public static final int B = 2;", "+public static final int B = 3;");
	}

	@Test
	void comparesEnumConstantsRecordMembersAndAnnotationElements() {
		assertThat(check("up.Foo.Mode#FAST").status()).isEqualTo(Status.UNCHANGED);
		assertThat(check("up.Foo.Mode#SLOW").status()).isEqualTo(Status.REMOVED);
		assertThat(check("up.Foo.Point#x").status()).isEqualTo(Status.UNCHANGED);
		assertThat(check("up.Foo.Point#Point(int, int)").status()).isEqualTo(Status.CHANGED);
		assertThat(check("up.Foo.Point", new MemberRef(MemberRef.CONSTRUCTOR, List.of("int", "int"))).status())
			.isEqualTo(Status.CHANGED);
		assertThat(check("up.Foo.Marker#value").status()).isEqualTo(Status.CHANGED);
		assertThat(check("up.Foo.Marker", new MemberRef("value", List.of())).status()).isEqualTo(Status.CHANGED);
	}

	@Test
	void comparesWholeTypes() {
		assertThat(check("up.Foo").status()).isEqualTo(Status.CHANGED);
		assertThat(check("up.Foo.Inner").status()).isEqualTo(Status.UNCHANGED);
	}

	@Test
	void comparesNestedConstructors() {
		assertThat(check("up.Foo.Inner#Inner(String)").status()).isEqualTo(Status.UNCHANGED);
		assertThat(check("up.Foo.Inner", new MemberRef(MemberRef.CONSTRUCTOR, List.of("String"))).status()).isEqualTo(Status.UNCHANGED);
	}

	@Test
	void detectsRemovedMember() {
		var result = check("up.Foo#gone()");
		assertThat(result.status()).isEqualTo(Status.REMOVED);
		assertThat(result.message()).isEqualTo("up.Foo#gone() not found in sources of g:a:2, Foo has no member named 'gone'");
	}

	@Test
	void unknownBaselineSignatureSuggestsAnExistingOne() {
		var result = check("up.Foo#name(int)");
		assertThat(result.status()).isEqualTo(Status.UNRESOLVABLE);
		assertThat(result.message()).isEqualTo("up.Foo#name(int) not found in sources of g:a:1, Foo declares name() only;"
			+ " set source = \"up.Foo#name()\"");
	}

	@Test
	void typeOnlySourceWithDifferentLocalSignatureExplainsTheLookup() {
		var result = check("up.Foo", new MemberRef("gone", List.of("String")));
		assertThat(result.status()).isEqualTo(Status.UNRESOLVABLE);
		assertThat(result.message()).isEqualTo("up.Foo#gone(String) not found in sources of g:a:1: source names the type only,"
			+ " so the signature of the local copy is looked up, but Foo declares gone(); set source = \"up.Foo#gone()\" to name"
			+ " the upstream member");
	}

	@Test
	void missingTypeOfMemberIsNamed() {
		assertThat(check("up.Typo#x").message()).isEqualTo("up.Typo#x not found in sources of g:a:1, type up.Typo does not exist there");
	}

	@Test
	void unknownBaselineElementIsUnresolvable() {
		assertThat(check("up.Foo#typo()").status()).isEqualTo(Status.UNRESOLVABLE);
		assertThat(check("up.Typo").status()).isEqualTo(Status.UNRESOLVABLE);
	}

	@Test
	void unknownBaselineVersionIsUnresolvable() {
		var result = check(AnnotatedElement.Kind.GENERIC, "g:a", "up.Foo", "0.9", null);
		assertThat(result.status()).isEqualTo(Status.UNRESOLVABLE);
		assertThat(result.message())
			.isEqualTo("sources of g:a:0.9 not found; is version \"0.9\" correct and does it publish a sources jar?");
	}

	@Test
	void sameVersionStillValidatesTheReference() {
		upstreams.add(upstream("g", "a", "1"));
		assertThat(check("up.Foo#add(int, int, int)").status()).isEqualTo(Status.UNCHANGED);
		assertThat(check("up.Foo#typo()").status()).isEqualTo(Status.UNRESOLVABLE);
	}

	@Test
	void ambiguousMemberIsInvalid() {
		var result = check("up.Foo#add");
		assertThat(result.status()).isEqualTo(Status.INVALID);
		assertThat(result.message()).isEqualTo("'add' is overloaded in Foo (add(int, int), add(int, int, int)), add the parameter types"
			+ " to source, e.g. Foo#add(int, int)");
	}

	@Test
	void overloadsOnlyDifferingInPackagesAreInvalid() {
		var result = check("up.Foo#at(Date)");
		assertThat(result.status()).isEqualTo(Status.INVALID);
		assertThat(result.message()).contains("2 overloads of 'at(Date)'", "reference the whole type");
	}

	@Test
	void newOverloadAtCurrentVersionIsChanged() {
		var result = check("up.Foo#name");
		assertThat(result.status()).isEqualTo(Status.CHANGED);
		assertThat(result.message()).contains("overloaded at 2", "source = \"up.Foo#name()\"", "version = \"2\"");
		assertThat(result.diff()).isEmpty();
	}

	@Test
	void unreadableSourcesAreUnresolvableAndNameTheDetectedArtifact() throws IOException {
		Path corrupt = Files.writeString(tmp.resolve("kc-3-sources.jar"), "not a jar");
		jars.put(new Gav("org.keycloak", "kc-core", "3"), corrupt);
		upstreams.add(upstream("org.keycloak", null, "3"));
		var result = check(AnnotatedElement.Kind.KEYCLOAK, null, "kc.Core#x", "1", null);
		assertThat(result.status()).isEqualTo(Status.UNRESOLVABLE);
		assertThat(result.upstream()).isEqualTo("org.keycloak:kc-core kc.Core#x 1 -> 3");
		assertThat(result.message()).startsWith("cannot read kc-3-sources.jar");
	}

	@Test
	void malformedAnnotationIsInvalid() {
		assertThat(check(AnnotatedElement.Kind.GENERIC, "g", "up.Foo", "1", null).status()).isEqualTo(Status.INVALID);
		assertThat(check(AnnotatedElement.Kind.KEYCLOAK, "org.keycloak:kc-core", "kc.Core", "1", null).status())
			.isEqualTo(Status.INVALID);
		assertThat(check(AnnotatedElement.Kind.GENERIC, "g:a", "up.Foo", " ", null).status()).isEqualTo(Status.INVALID);
	}

	@Test
	void keycloakArtifactIsDetected() {
		var result = check(AnnotatedElement.Kind.KEYCLOAK, null, "kc.Core#x", "1", null);
		assertThat(result.status()).isEqualTo(Status.CHANGED);
		assertThat(result.upstream()).startsWith("org.keycloak:kc-core ");
	}

	@Test
	void artifactDetectionOnlyResolvesTheMatchingSources() {
		var result = check(AnnotatedElement.Kind.KEYCLOAK, null, "kc.Other", "2", null);
		assertThat(result.status()).isEqualTo(Status.UNCHANGED);
		assertThat(resolvedSources).containsExactly(new Gav("org.keycloak", "kc-other", "2"));
	}

	@Test
	void artifactDetectionFindsNestedClasses() {
		var result = check(AnnotatedElement.Kind.KEYCLOAK, null, "kc.Core.Nested", "2", null);
		assertThat(result.status()).isEqualTo(Status.UNCHANGED);
		assertThat(result.upstream()).startsWith("org.keycloak:kc-core ");
	}

	@Test
	void artifactDetectionFallsBackToSourcesWithoutResolvedFile() {
		dependencies.replaceAll(d -> new Dependency(d.gav(), null));
		var result = check(AnnotatedElement.Kind.KEYCLOAK, null, "kc.Other", "2", null);
		assertThat(result.status()).isEqualTo(Status.UNCHANGED);
		assertThat(resolvedSources).contains(new Gav("org.keycloak", "kc-core", "2"), new Gav("org.keycloak", "kc-other", "2"));
	}

	@Test
	void undetectableKeycloakArtifactIsUnresolvable() {
		var result = check(AnnotatedElement.Kind.KEYCLOAK, null, "kc.Missing", "1", null);
		assertThat(result.status()).isEqualTo(Status.UNRESOLVABLE);
		assertThat(result.message()).contains("set the annotation's artifact");
	}

	@Test
	void configuredUpstreamWinsOverDependencyVersion() {
		upstreams.add(upstream("org.keycloak", null, "1"));
		assertThat(check(AnnotatedElement.Kind.KEYCLOAK, "kc-core", "kc.Core#x", "1", null).status()).isEqualTo(Status.UNCHANGED);
	}

	@Test
	void unknownCurrentVersionIsUnresolvable() {
		var result = check(AnnotatedElement.Kind.GENERIC, "g:unknown", "up.Foo", "1", null);
		assertThat(result.status()).isEqualTo(Status.UNRESOLVABLE);
		assertThat(result.message()).contains("<upstreams>");
	}

	private static Upstream upstream(String groupId, String artifactId, String version) {
		var upstream = new Upstream();
		upstream.setGroupId(groupId);
		upstream.setArtifactId(artifactId);
		upstream.setVersion(version);
		return upstream;
	}
}
