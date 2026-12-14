package dasniko.copiedcode.plugin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class AnnotationScannerTest {

	private static final Path FILE = Path.of("Local.java");

	private static List<AnnotatedElement> scan(String source) {
		return new AnnotationScanner().scan(FILE, Parsers.create().parse(source).getResult().orElseThrow());
	}

	@TempDir
	Path tmp;

	@Test
	void readsSourcesInTheGivenEncoding() throws IOException {
		Files.writeString(tmp.resolve("A.java"), """
			import dasniko.copiedcode.CopiedFromKeycloak;
			// Grüße
			class A {
				@CopiedFromKeycloak(source = "org.keycloak.Foo", version = "26.0.0") void a() {}
			}
			""", StandardCharsets.ISO_8859_1);
		assertThat(new AnnotationScanner().scan(List.of(tmp), StandardCharsets.ISO_8859_1).elements()).hasSize(1);
		// undecodable bytes are replaced, the annotations are still found
		assertThat(new AnnotationScanner().scan(List.of(tmp), StandardCharsets.UTF_8).elements()).hasSize(1);
	}

	@Test
	void reportsUnparseableFilesMentioningTheAnnotations() throws IOException {
		Path broken = Files.writeString(tmp.resolve("Broken.java"), "import dasniko.copiedcode.CopiedFrom; class Broken {");
		Files.writeString(tmp.resolve("Other.java"), "class Other {");
		var result = new AnnotationScanner().scan(List.of(tmp), StandardCharsets.UTF_8);
		assertThat(result.elements()).isEmpty();
		assertThat(result.parseProblems()).containsOnlyKeys(broken);
	}

	@Test
	void findsAllTargetsWithDefaultMembers() {
		var elements = scan("""
			package de.example;

			import dasniko.copiedcode.CopiedFrom;
			import dasniko.copiedcode.CopiedFromKeycloak;
			import java.util.List;

			@CopiedFromKeycloak(source = "org.keycloak.Foo", version = "26.0.0")
			class Local {
				@CopiedFrom(artifact = "g:a", source = "a.Up", version = "1.0")
				static final String FIELD = "x";

				@CopiedFrom(artifact = "g:a", source = "a.Up", version = "1.0")
				Local(List<String> values, int... rest) {
				}

				@CopiedFromKeycloak(source = "org.keycloak.Foo#other", version = "26.0.0", modified = true, reason = "because")
				void method(java.util.Map<String, Integer> map) {
				}
			}
			""");

		assertThat(elements)
			.extracting(AnnotatedElement::kind, AnnotatedElement::localElement, AnnotatedElement::defaultMember, AnnotatedElement::line)
			.containsExactly(
				tuple(AnnotatedElement.Kind.KEYCLOAK, "de.example.Local", null, 7),
				tuple(AnnotatedElement.Kind.GENERIC, "de.example.Local#FIELD", new MemberRef("FIELD", null), 9),
				tuple(AnnotatedElement.Kind.GENERIC, "de.example.Local#Local(List, int...)",
					new MemberRef(MemberRef.CONSTRUCTOR, List.of("List", "int...")), 12),
				tuple(AnnotatedElement.Kind.KEYCLOAK, "de.example.Local#method(Map)", new MemberRef("method", List.of("Map")), 16));
		assertThat(elements.getLast().attributes()).isEqualTo(Map.of("source", "org.keycloak.Foo#other", "version", "26.0.0"));
		assertThat(elements).allSatisfy(e -> assertThat(e.errors()).isEmpty());
	}

	@Test
	void findsEnumConstantsRecordMembersAndAnnotationElements() {
		var elements = scan("""
			package de.example;

			import dasniko.copiedcode.CopiedFrom;

			class Local {
				enum Mode {
					@CopiedFrom(artifact = "g:a", source = "a.Up.Mode", version = "1.0") FAST
				}

				record Point(@CopiedFrom(artifact = "g:a", source = "a.Up.Point", version = "1.0") int x, int y) {
					@CopiedFrom(artifact = "g:a", source = "a.Up.Point", version = "1.0")
					Point {
					}
				}

				@interface Marker {
					@CopiedFrom(artifact = "g:a", source = "a.Up.Marker", version = "1.0")
					String value();
				}
			}
			""");

		assertThat(elements)
			.extracting(AnnotatedElement::localElement, AnnotatedElement::defaultMember)
			.containsExactly(
				tuple("de.example.Local.Mode#FAST", new MemberRef("FAST", null)),
				tuple("de.example.Local.Point#x", new MemberRef("x", null)),
				tuple("de.example.Local.Point#Point(int, int)", new MemberRef(MemberRef.CONSTRUCTOR, List.of("int", "int"))),
				tuple("de.example.Local.Marker#value()", new MemberRef("value", List.of())));
		assertThat(elements).allSatisfy(e -> assertThat(e.errors()).isEmpty());
	}

	@Test
	void matchesQualifiedNameAndWildcardImport() {
		assertThat(scan("""
			import dasniko.copiedcode.*;
			class A {
				@CopiedFrom(artifact = "g:a", source = "a.Up", version = "1.0") void a() {}
				@dasniko.copiedcode.CopiedFromKeycloak(source = "a.Up", version = "1.0") void b() {}
			}
			""")).hasSize(2);
	}

	@Test
	void ignoresUnrelatedAnnotationsWithTheSameName() {
		assertThat(scan("""
			import other.CopiedFrom;
			class A {
				@CopiedFrom(source = "x") void a() {}
			}
			""")).isEmpty();
	}

	@Test
	void concatenatesStringLiterals() {
		var element = scan("""
			import dasniko.copiedcode.CopiedFromKeycloak;
			class A {
				@CopiedFromKeycloak(source = "org.keycloak." + "Foo", version = "26.0.0") void a() {}
			}
			""").getFirst();
		assertThat(element.attributes()).containsEntry("source", "org.keycloak.Foo");
	}

	@Test
	void reportsNonLiteralAttributes() {
		var element = scan("""
			import dasniko.copiedcode.CopiedFromKeycloak;
			class A {
				@CopiedFromKeycloak(source = "org.keycloak.Foo", version = Versions.KEYCLOAK) void a() {}
			}
			""").getFirst();
		assertThat(element.errors()).containsExactly("version must be a string literal, but is 'Versions.KEYCLOAK'");
	}

	@Test
	void multiVariableFieldNeedsExplicitMember() {
		var elements = scan("""
			import dasniko.copiedcode.CopiedFromKeycloak;
			class A {
				@CopiedFromKeycloak(source = "org.keycloak.Foo", version = "26.0.0") int a, b;
				@CopiedFromKeycloak(source = "org.keycloak.Foo#a", version = "26.0.0") int c, d;
			}
			""");
		assertThat(elements.get(0).errors()).singleElement().asString().contains("several variables");
		assertThat(elements.get(1).errors()).isEmpty();
	}

	@Test
	void singleAnnotationIsNotRepeated() {
		assertThat(scan("""
			import dasniko.copiedcode.CopiedFrom;
			class A {
				@CopiedFrom(artifact = "g:a", source = "a.Up", version = "1.0") void a() {}
				@CopiedFrom(artifact = "g:a", source = "a.Up", version = "1.0") void b() {}
			}
			""")).extracting(AnnotatedElement::repeated).containsExactly(false, false);
	}

	@Test
	void eachRepeatedAnnotationIsAnElementOfItsOwn() {
		var elements = scan("""
			package de.example;

			import dasniko.copiedcode.CopiedFromKeycloak;

			class Local {
				@CopiedFromKeycloak(source = "org.keycloak.A#authenticateClient(Context)", version = "26.8.2", modified = true)
				@CopiedFromKeycloak(source = "org.keycloak.B#authenticateClient(Context)", version = "26.8.1", modified = true)
				void authenticateClient(Context context) {}

				@CopiedFromKeycloak(source = "org.keycloak.A", version = "26.8.2")
				void other() {}
			}
			""");

		assertThat(elements)
			.extracting(AnnotatedElement::localElement, e -> e.attributes().get("source"), e -> e.attributes().get("version"),
				AnnotatedElement::line, AnnotatedElement::repeated)
			.containsExactly(
				tuple("de.example.Local#authenticateClient(Context)", "org.keycloak.A#authenticateClient(Context)", "26.8.2", 6, true),
				tuple("de.example.Local#authenticateClient(Context)", "org.keycloak.B#authenticateClient(Context)", "26.8.1", 7, true),
				tuple("de.example.Local#other()", "org.keycloak.A", "26.8.2", 10, false));
		assertThat(elements).allSatisfy(e -> assertThat(e.errors()).isEmpty());
	}

	@Test
	void readsContainerAnnotations() {
		var elements = scan("""
			import dasniko.copiedcode.CopiedFrom;
			import dasniko.copiedcode.CopiedFromKeycloak.List;
			class A {
				@CopiedFrom.List({
					@CopiedFrom(artifact = "g:a", source = "a.Up#a()", version = "1.0"),
					@CopiedFrom(artifact = "g:a", source = "a.Other#a()", version = "1.0")
				})
				void a() {}

				@dasniko.copiedcode.CopiedFromKeycloak.List(value = {
					@dasniko.copiedcode.CopiedFromKeycloak(source = "a.Up#b()", version = "1.0"),
					@dasniko.copiedcode.CopiedFromKeycloak(source = "a.Other#b()", version = "1.0")
				})
				void b() {}

				@dasniko.copiedcode.CopiedFrom.List(@CopiedFrom(artifact = "g:a", source = "a.Up#c()", version = "1.0"))
				void c() {}

				@List({@dasniko.copiedcode.CopiedFromKeycloak(source = "a.Up#d()", version = "1.0")})
				void d() {}
			}
			""");

		assertThat(elements)
			.extracting(AnnotatedElement::kind, e -> e.attributes().get("source"), AnnotatedElement::line, AnnotatedElement::repeated)
			.containsExactly(
				tuple(AnnotatedElement.Kind.GENERIC, "a.Up#a()", 5, true),
				tuple(AnnotatedElement.Kind.GENERIC, "a.Other#a()", 6, true),
				tuple(AnnotatedElement.Kind.KEYCLOAK, "a.Up#b()", 11, true),
				tuple(AnnotatedElement.Kind.KEYCLOAK, "a.Other#b()", 12, true),
				tuple(AnnotatedElement.Kind.GENERIC, "a.Up#c()", 16, false),
				tuple(AnnotatedElement.Kind.KEYCLOAK, "a.Up#d()", 19, false));
		assertThat(elements).allSatisfy(e -> assertThat(e.errors()).isEmpty());
	}

	@Test
	void ignoresUnrelatedContainerAnnotations() {
		assertThat(scan("""
			import dasniko.copiedcode.CopiedFrom;
			import java.util.List;
			class A {
				@CopiedFromKeycloak.List({}) @List({}) @other.CopiedFrom.List({}) void a() {}
			}
			""")).isEmpty();
	}

	@Test
	void reportsContainerWithOtherValues() {
		var element = scan("""
			import dasniko.copiedcode.CopiedFrom;
			class A {
				@CopiedFrom.List({@Deprecated}) void a() {}
			}
			""").getFirst();
		assertThat(element.errors()).containsExactly("@CopiedFrom.List must contain @CopiedFrom annotations only, but contains '@Deprecated'");
	}

	@Test
	void mixesCopiedFromAndCopiedFromKeycloak() {
		var elements = scan("""
			import dasniko.copiedcode.CopiedFrom;
			import dasniko.copiedcode.CopiedFromKeycloak;
			class A {
				@CopiedFromKeycloak(source = "org.keycloak.Up", version = "26.0.0")
				@CopiedFrom(artifact = "org.apache.commons:commons-lang3", source = "org.apache.commons.lang3.StringUtils", version = "3.17.0")
				static boolean isBlank(CharSequence cs) { return false; }
			}
			""");
		assertThat(elements).extracting(AnnotatedElement::kind, AnnotatedElement::repeated)
			.containsExactly(tuple(AnnotatedElement.Kind.KEYCLOAK, true), tuple(AnnotatedElement.Kind.GENERIC, true));
		assertThat(elements).allSatisfy(e -> assertThat(e.errors()).isEmpty());
	}

	@Test
	void resolvesTheDefaultMemberForEachAnnotation() {
		var refs = scan("""
			import dasniko.copiedcode.CopiedFromKeycloak;
			class A {
				@CopiedFromKeycloak(source = "org.keycloak.JWTClientAuthenticator", version = "26.8.2")
				@CopiedFromKeycloak(source = "org.keycloak.JWTClientSecretAuthenticator", version = "26.8.2")
				@CopiedFromKeycloak(source = "org.keycloak.Other#check(Context)", version = "26.8.2")
				public void authenticateClient(Context context) {}
			}
			""").stream().map(CopiedCodeReference::from).toList();
		assertThat(refs).extracting(r -> r.source().toString(), CopiedCodeReference::derivedMember).containsExactly(
			tuple("org.keycloak.JWTClientAuthenticator#authenticateClient(Context)", true),
			tuple("org.keycloak.JWTClientSecretAuthenticator#authenticateClient(Context)", true),
			tuple("org.keycloak.Other#check(Context)", false));
	}

	@Test
	void sameUpstreamElementTwiceIsInvalid() {
		var elements = scan("""
			import dasniko.copiedcode.CopiedFrom;
			import dasniko.copiedcode.CopiedFromKeycloak;
			class A {
				@CopiedFromKeycloak(source = "org.keycloak.Up", version = "26.0.0")
				@CopiedFromKeycloak(source = "org.keycloak.Up#a(int)", version = "26.1.0")
				@CopiedFromKeycloak(source = "org.keycloak.Up#a(int)", version = "26.1.0", artifact = "kc")
				@CopiedFrom(artifact = "org.keycloak:kc", source = "org.keycloak.Up", version = "26.0.0")
				@CopiedFrom(artifact = "org.keycloak:other", source = "org.keycloak.Up", version = "26.0.0")
				void a(int i) {}
			}
			""");
		assertThat(elements).extracting(AnnotatedElement::errors).containsExactly(
			List.of("references the same upstream element org.keycloak:? org.keycloak.Up#a(int) as the annotation in line 5"),
			List.of("references the same upstream element org.keycloak:? org.keycloak.Up#a(int) as the annotation in line 4"),
			List.of("references the same upstream element org.keycloak:kc org.keycloak.Up#a(int) as the annotation in line 7"),
			List.of("references the same upstream element org.keycloak:kc org.keycloak.Up#a(int) as the annotation in line 6"),
			List.of());

		var result = new Checker(gav -> Optional.empty(), new VersionResolver(List.of(), List.of(), List.of()), List.of(), true)
			.check(elements.getFirst());
		assertThat(result.status()).isEqualTo(CheckResult.Status.INVALID);
		assertThat(result.name()).isEqualTo("A#a(int) from org.keycloak.Up");
	}
}
