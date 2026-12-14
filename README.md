# copied-code-maven-plugin

[![CI build](https://img.shields.io/github/actions/workflow/status/dasniko/copied-code-maven-plugin/maven.yml?branch=main&label=CI%20build)](https://github.com/dasniko/copied-code-maven-plugin/actions/workflows/maven.yml)
[![GitHub Release](https://img.shields.io/github/v/release/dasniko/copied-code-maven-plugin?label=Release)](https://github.com/dasniko/copied-code-maven-plugin/releases)
[![Maven Central](https://img.shields.io/maven-central/v/com.github.dasniko/copied-code-maven-plugin.svg?label=Maven%20Central)](https://central.sonatype.com/artifact/com.github.dasniko/copied-code-maven-plugin)
![GitHub Release Date](https://img.shields.io/github/release-date-pre/dasniko/copied-code-maven-plugin)
![Github Last Commit](https://img.shields.io/github/last-commit/dasniko/copied-code-maven-plugin)
![License](https://img.shields.io/github/license/dasniko/copied-code-maven-plugin?label=License)

Sometimes code has to be copied from a library instead of being reused: the class is internal, the method is private, or it
needs a small modification. Such a copy silently drifts away from upstream when the library is updated.

This plugin makes the drift visible. Mark copied code with `@CopiedFrom` (any Maven artifact) or `@CopiedFromKeycloak`, and
the build reports when the **upstream** element changed between the version you copied (or last reviewed) and the version you
currently build against &mdash; including a diff of what changed upstream.

Your local copy is never compared. A modified copy is checked exactly like an unmodified one.

## How it works

```
upstream @ annotation's version      (baseline, e.g. 26.2.0)   ──┐
                                                                 ├─ compare → changed? → fail/warn + diff
upstream @ current version           (e.g. 26.4.1)             ──┘
```

1. The plugin scans the module's main and test sources for the annotations (they have `SOURCE` retention, so they are read
   from the parsed sources).
2. It resolves the upstream `-sources.jar` for both versions through Maven, downloading them if they are not in the local
   repository yet. Mirrors and repository settings apply.
3. It extracts the referenced type, method, constructor or field from both, and compares them in a normalized form: formatting
   changes are ignored, and so are comment and Javadoc changes by default.
4. If they differ, you get the unified diff. Review your copy, carry over what matters, then bump the annotation's `version`.

## Usage

```xml
<dependency>
  <groupId>com.github.dasniko</groupId>
  <artifactId>copied-code-annotations</artifactId>
  <version>${copied-code.version}</version>
  <scope>provided</scope>
</dependency>
```

```java
@CopiedFromKeycloak(
  source = "org.keycloak.authentication.authenticators.browser.UsernamePasswordForm",
  version = "26.2.0",
  modified = true,
  changes = "skips the login hint",
  reason = "not extensible")
@Override
public void authenticate(AuthenticationFlowContext context) {
  …
}

@CopiedFrom(artifact = "org.apache.commons:commons-lang3", source = "org.apache.commons.lang3.StringUtils#isBlank(CharSequence)",
  version = "3.17.0")
static boolean isBlank(CharSequence cs) {
  …
}
```

### `source`

| Form | Compared upstream element |
|---|---|
| `a.b.Foo` on a type | the whole type |
| `a.b.Foo` on a method, constructor, field, enum constant, record component or annotation element | the member with the same signature (or name) as the annotated one; a compact constructor matches the canonical constructor |
| `a.b.Foo#bar(String, int)` | that method overload; parameter types as simple names, without generics |
| `a.b.Foo#Foo(String)` | that constructor |
| `a.b.Foo#bar` | the field, enum constant or record component `bar`, or the method `bar` if it is not overloaded |

Nested types are written as `a.b.Foo.Inner`. Of a field declaration with several variables, such as `int a = 1, b = 2;`, only the
referenced variable is compared, together with the shared modifiers and type.

### `artifact`

- `@CopiedFrom`: required, `groupId:artifactId`.
- `@CopiedFromKeycloak`: optional, the artifactId only (groupId is `org.keycloak`). If empty, the plugin searches the project's
  `org.keycloak` dependencies for the type's class file, and only downloads the sources of the dependency that contains it.

### Several sources for one element

When code from several upstream elements was merged into one local element, e.g. two almost identical upstream methods into
one method of an abstract base class, repeat the annotation, once per upstream element. `@CopiedFrom` and `@CopiedFromKeycloak`
can be mixed.

```java
@CopiedFromKeycloak(
  source = "org.keycloak.authentication.authenticators.client.JWTClientAuthenticator#authenticateClient(ClientAuthenticationFlowContext)",
  version = "26.8.2", modified = true)
@CopiedFromKeycloak(
  source = "org.keycloak.authentication.authenticators.client.JWTClientSecretAuthenticator#authenticateClient(ClientAuthenticationFlowContext)",
  version = "26.8.2", modified = true)
public void authenticateClient(ClientAuthenticationFlowContext context) {
  …
}
```

The explicit container notation `@CopiedFrom.List({…})` / `@CopiedFromKeycloak.List({…})` works the same way:

```java
@CopiedFromKeycloak.List({
  @CopiedFromKeycloak(source = "org.keycloak.authentication.authenticators.client.JWTClientAuthenticator", version = "26.8.2"),
  @CopiedFromKeycloak(source = "org.keycloak.authentication.authenticators.client.JWTClientSecretAuthenticator", version = "26.8.2")
})
public void authenticateClient(ClientAuthenticationFlowContext context) {
  …
}
```

- Each annotation is checked on its own and has its own result and `version`. A `source` naming a type only refers to the member
  with the local element's signature in each of the types, as in the second example.
- The results name the upstream element after the local one:
  `CHANGED de.example.Base#authenticateClient(ClientAuthenticationFlowContext) from org.keycloak.…JWTClientSecretAuthenticator#authenticateClient(ClientAuthenticationFlowContext) (…)`.
- Their diff files are named `<local element>@<upstream element without package>.diff`, e.g.
  `de.example.Base#authenticateClient(ClientAuthenticationFlowContext)@JWTClientSecretAuthenticator#authenticateClient(ClientAuthenticationFlowContext).diff`.
  With a single annotation, output and file name stay `<local element>` only.
- Two annotations of one element referencing the same upstream element (same artifact and element, whatever the `version`)
  are `INVALID`. An artifact to be detected only equals another one to be detected, as the detection happens later.

## Plugin configuration

```xml
<plugin>
  <groupId>com.github.dasniko</groupId>
  <artifactId>copied-code-maven-plugin</artifactId>
  <version>${copied-code.version}</version>
  <executions>
    <execution>
      <goals>
        <goal>check</goal>
      </goals>
    </execution>
  </executions>
  <configuration>
    <upstreams>
      <!-- all org.keycloak artifacts share one version -->
      <upstream>
        <groupId>org.keycloak</groupId>
        <version>${keycloak.version}</version>
      </upstream>
    </upstreams>
  </configuration>
</plugin>
```

The goal `check` binds to `verify` by default.

| Parameter | Property | Default | Description |
|---|---|---|---|
| `upstreams` | | | Current versions per `groupId` (+ optional `artifactId`) |
| `onChanged` | `copied-code.onChanged` | `FAIL` | `FAIL`, `WARN` or `IGNORE` |
| `onRemoved` | `copied-code.onRemoved` | `FAIL` | `FAIL`, `WARN` or `IGNORE` |
| `onUnresolvable` | `copied-code.onUnresolvable` | `FAIL` | `FAIL`, `WARN` or `IGNORE` |
| `ignoreComments` | `copied-code.ignoreComments` | `true` | Ignore comment and Javadoc changes upstream |
| `includeTestSources` | `copied-code.includeTestSources` | `true` | Scan test sources, too |
| `encoding` | `copied-code.encoding` | `${project.build.sourceEncoding}` | Encoding of the local sources, UTF-8 if not set |
| `diffOutputDirectory` | `copied-code.diffOutputDirectory` | `${project.build.directory}/copied-code` | One `.diff` file per changed upstream element, see [Several sources for one element](#several-sources-for-one-element) |
| `skip` | `copied-code.skip` | `false` | Skip the check |

The current version of an upstream artifact is determined in this order; the first match wins:

1. an `<upstream>` with matching `groupId` and `artifactId`
2. an `<upstream>` with matching `groupId` and no `artifactId`
3. the artifact's version among the project's resolved dependencies
4. the artifact's version in the project's dependency management

## Results

| Result | Meaning | Default |
|---|---|---|
| `UNCHANGED` | upstream element is the same at both versions (also reported when both versions are equal, after checking the reference exists) | info |
| `CHANGED` | upstream changed: review your copy, then bump `version`; also when a method referenced without parameter types became overloaded | fail |
| `REMOVED` | element no longer exists at the current version (removed, renamed or moved) | fail |
| `UNRESOLVABLE` | baseline sources/element, current sources, or the current version cannot be determined, or a local source file mentioning the annotations cannot be parsed | fail |
| `INVALID` | malformed annotation, reference ambiguous at the baseline (e.g. overloaded method without parameter types), or the same upstream element referenced twice by one element | always fail |

Example output:

```
[ERROR] CHANGED de.example.Local#greet(String) (…/Local.java:19)
    upstream org.keycloak:keycloak-services org.keycloak.Foo#greet(String) 26.2.0 -> 26.4.1
    upstream changed, review the local copy and set version = "26.4.1"
    --- org.keycloak:keycloak-services:26.2.0
    +++ org.keycloak:keycloak-services:26.4.1
    @@ -1,3 +1,3 @@
     public String greet(String name) {
    -    return "Hello " + name;
    +    return "Hello, " + name + "!";
     }
```

The diff is computed on the *normalized* upstream code, the same form that is compared: re-printed by JavaParser with its
own indentation and line breaks (long lines are not wrapped), and without comments and Javadoc unless `ignoreComments` is
`false`. That is what keeps formatting-only upstream changes from being reported, but it means the diff does not look exactly
like the upstream file. Open the upstream source at both versions if you need the original layout or comments.

## Requirements

- Maven 3.9.0+, Java 21+ to run the plugin.
- The annotations are compiled for Java 17.
- The upstream artifact has to publish a `-sources.jar`.
- Annotation attributes have to be string literals (concatenation of literals is fine), as they are read from source.

## Snapshots

Every push to `main` is published as version `999.0.0-SNAPSHOT` to the Maven Central snapshot repository. The snapshot
version never changes, so it always is the latest state of `main`. To use it, add the repository for both the annotations
(a dependency) and the plugin:

```xml
<repositories>
  <repository>
    <id>central-portal-snapshots</id>
    <url>https://central.sonatype.com/repository/maven-snapshots/</url>
    <releases>
      <enabled>false</enabled>
    </releases>
    <snapshots>
      <enabled>true</enabled>
    </snapshots>
  </repository>
</repositories>

<pluginRepositories>
  <pluginRepository>
    <id>central-portal-snapshots</id>
    <url>https://central.sonatype.com/repository/maven-snapshots/</url>
    <releases>
      <enabled>false</enabled>
    </releases>
    <snapshots>
      <enabled>true</enabled>
    </snapshots>
  </pluginRepository>
</pluginRepositories>
```

## Building

```bash
./mvnw clean verify
```

Integration tests (`maven-plugin/src/it`) run against fake upstream artifacts installed into an isolated repository.

## License

[Apache License 2.0](LICENSE)
