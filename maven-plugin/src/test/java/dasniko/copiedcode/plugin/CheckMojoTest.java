package dasniko.copiedcode.plugin;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class CheckMojoTest {

	@Test
	void diffFileNamesAreUniqueAlsoOnCaseInsensitiveFileSystems() {
		Set<String> taken = new HashSet<>();
		assertThat(CheckMojo.diffFileName("a.B#c(Map<String, Integer>)", taken)).isEqualTo("a.B#c(Map_String,_Integer_).diff");
		assertThat(CheckMojo.diffFileName("a.B#c(Map<String, Integer>)", taken)).isEqualTo("a.B#c(Map_String,_Integer_)-2.diff");
		assertThat(CheckMojo.diffFileName("a.B#C(Map<String, Integer>)", taken)).isEqualTo("a.B#C(Map_String,_Integer_)-3.diff");
	}

	@Test
	void longDiffFileNamesAreShortened() {
		String longName = "a.B#c(" + "VeryLongParameterTypeName, ".repeat(20) + "int)";
		String name = CheckMojo.diffFileName(longName, new HashSet<>());
		assertThat(name).hasSizeLessThan(255).startsWith("a.B#c(VeryLongParameterTypeName,").endsWith(".diff");
		assertThat(CheckMojo.diffFileName(longName.replace("int)", "long)"), new HashSet<>())).isNotEqualTo(name);
	}

	@Test
	void diffFileNamesOfSeveralAnnotationsNameTheUpstreamElement() {
		Set<String> taken = new HashSet<>();
		assertThat(CheckMojo.diffFileName(result(null).diffName(), taken)).isEqualTo("a.B#c(Ctx).diff");
		assertThat(CheckMojo.diffFileName(result("up.X#c(Ctx)").diffName(), taken)).isEqualTo("a.B#c(Ctx)@X#c(Ctx).diff");
		assertThat(CheckMojo.diffFileName(result("up.Y.Inner").diffName(), taken)).isEqualTo("a.B#c(Ctx)@Inner.diff");
		// same simple name in another package
		assertThat(CheckMojo.diffFileName(result("other.X#c(Ctx)").diffName(), taken)).isEqualTo("a.B#c(Ctx)@X#c(Ctx)-2.diff");
	}

	private static CheckResult result(String source) {
		return new CheckResult(Path.of("B.java"), 1, "a.B#c(Ctx)", "g:a", CheckResult.Status.CHANGED, "", List.of("-x", "+y"), source);
	}
}
