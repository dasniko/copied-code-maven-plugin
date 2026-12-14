package dasniko.copiedcode.plugin;

import java.nio.file.Path;
import java.util.List;

/**
 * Outcome of checking one annotated local element.
 *
 * @param file         local source file
 * @param line         line of the annotation
 * @param localElement description of the annotated local element
 * @param upstream     description of the upstream element, including the compared versions where known
 * @param status       result
 * @param message      explanation for anything but {@link Status#UNCHANGED}
 * @param diff         unified diff of the upstream element between the versions, empty unless {@link Status#CHANGED}
 * @param source       upstream element telling this result apart from those of the local element's other annotations;
 *                     {@code null} if the local element has a single annotation
 */
record CheckResult(Path file, int line, String localElement, String upstream, Status status, String message, List<String> diff,
				   String source) {

	enum Status {
		/** Upstream element is the same at the baseline and the current version. */
		UNCHANGED,
		/** Upstream element changed; review the local copy, then bump the annotation's version. */
		CHANGED,
		/** Upstream element no longer exists at the current version (removed, renamed or moved). */
		REMOVED,
		/** Baseline or current upstream sources, or the version to compare against, cannot be determined. */
		UNRESOLVABLE,
		/** Malformed annotation or ambiguous reference. */
		INVALID
	}

	CheckResult {
		diff = List.copyOf(diff);
	}

	/**
	 * A local file mentioning the annotations that cannot be parsed may contain copied code that would go unchecked.
	 */
	static CheckResult unparseable(Path file, String problems) {
		return new CheckResult(file, 1, file.getFileName().toString(), "?", Status.UNRESOLVABLE,
			"cannot parse the local source, copied code in it is not checked: " + problems, List.of(), null);
	}

	/**
	 * The local element, and for one of several annotations also the upstream element.
	 */
	String name() {
		return source == null ? localElement : localElement + " from " + source;
	}

	/**
	 * Base of the diff file name: the local element, and for one of several annotations also the upstream element without its
	 * package, which keeps the name short and still tells the files of one local element apart.
	 */
	String diffName() {
		if (source == null) {
			return localElement;
		}
		int hash = source.indexOf('#');
		String type = hash < 0 ? source : source.substring(0, hash);
		return localElement + "@" + TypeNames.simpleName(type) + (hash < 0 ? "" : source.substring(hash));
	}

	String location() {
		return file + ":" + line;
	}
}
