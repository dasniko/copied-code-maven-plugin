package dasniko.copiedcode.plugin;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A raw annotation usage as found by the {@link AnnotationScanner}, before validation.
 *
 * @param kind          which annotation
 * @param file          local source file
 * @param line          line of the annotation
 * @param localElement  description of the annotated local element
 * @param defaultMember upstream member to compare if {@code source} names a type only; {@code null} for an annotated type
 * @param attributes    the string attributes relevant for the check ({@code artifact}, {@code source}, {@code version})
 * @param errors        problems found while reading the attributes
 * @param repeated      whether the local element carries several annotations, so that its results have to name the upstream source
 */
record AnnotatedElement(Kind kind, Path file, int line, String localElement, MemberRef defaultMember, Map<String, String> attributes,
						List<String> errors, boolean repeated) {

	AnnotatedElement withError(String error) {
		List<String> all = new ArrayList<>(errors);
		all.add(error);
		return new AnnotatedElement(kind, file, line, localElement, defaultMember, attributes, List.copyOf(all), repeated);
	}

	enum Kind {
		GENERIC("dasniko.copiedcode.CopiedFrom"),
		KEYCLOAK("dasniko.copiedcode.CopiedFromKeycloak");

		final String qualifiedName;

		Kind(String qualifiedName) {
			this.qualifiedName = qualifiedName;
		}

		String simpleName() {
			return TypeNames.simpleName(qualifiedName);
		}

		String packageName() {
			return qualifiedName.substring(0, qualifiedName.lastIndexOf('.'));
		}

		/**
		 * The nested container annotation of the repeated annotation.
		 */
		String containerName() {
			return qualifiedName + ".List";
		}
	}
}
