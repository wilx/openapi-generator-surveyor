# Configuring Surveyor

A manifest selects the definitions, client profiles, builds and worker limits for a survey. This example compares two CLI builds of the same Java client.

```yaml
root: ./definitions
include:
  - "**/openapi.yaml"
  - "**/swagger.yaml"
profiles: [restclient-jackson]
builds:
  - id: release
    runner: cli
    version: 7.29.0
  - id: local
    runner: cli
    jar: ../openapi-generator/modules/openapi-generator-cli/target/openapi-generator-cli.jar
timeoutSeconds: 180
maxYamlCodePoints: 33554432
generateJobs: 1
compileJobs: 2
container: false
overrides:
  billing/openapi.yaml:
    timeoutSeconds: 300
    options:
      useBeanValidation: true
```

Run `surveyor prepare -m survey.yaml` followed by `surveyor run -m survey.yaml --out results/billing`. Prepare resolves both builds and compiles the bundled probe for each distinct set of options. Use `--build local` on either command to select one build.

## Paths and selection

- The manifest's `root`, `jar` and `repository` paths are relative to the manifest. Command-line paths are relative to your working directory. `--root` overrides the manifest root.
- `include` accepts files, directories and glob patterns. Positional input arguments replace this list. Duplicate paths are counted once. Quote patterns so the shell does not expand them.
- `overrides` keys are exact paths relative to the root. Settings apply to that entry across the selected builds. The timeout applies to each process separately.
- `revision` is an optional corpus label. Surveyor records the actual file checksums. The [pilot fetcher](../bin/fetch-pilot) also checks them against a committed list.
- The [directory manifest](../examples/directory.yaml) selects YAMLs under `APIs/` in a local directory checkout. Use `--root` to select the checkout. The pilot covers only six files.

## Generator builds

Every build has a unique `id` and a `runner` of `cli` or `plugin`. Set the optional build `revision` to record the source commit separately from the top-level corpus revision. Surveyor also hashes the installed artifacts. Select a CLI by version or supply a local executable `jar`. Select the Maven plugin by version and, optionally, by a dedicated local Maven repository. A plugin needs the matching installed generator and core artifacts along with their POMs. See [how to build a candidate](pilot.md).

```yaml
builds:
  - {id: released-plugin, runner: plugin, version: 7.29.0}
  - id: branch-a
    runner: plugin
    version: 7.30.0-SNAPSHOT
    repository: ../branch-a-m2
  - id: branch-b
    runner: plugin
    version: 7.30.0-SNAPSHOT
    repository: ../branch-b-m2
```

The default repository is `.surveyor/m2`. `--repo` overrides this default. An explicit per-build repository takes precedence. Give branches with the same version separate repositories. Avoid installing into a repository during a run. Surveyor checks the artifacts before and after the batch. A changed artifact invalidates the run. Use `--maven /absolute/path/to/mvn` to select a host Maven installation.

## Local and remote references

Local references must stay under the input root. Surveyor stages each entry point and the files it references. An explicit allowlist enables remote schema preparation.

```yaml
allowHosts: [schemas.example.org]
```

During `prepare`, approved HTTPS references are downloaded once, including relative references in remote schemas. Only exact host names on the default HTTPS port are allowed. Redirects are disabled. Trust the listed hosts and review all selected specifications. Avoid URLs with credentials. The cache stores URLs and content digests.

Use `--cache PATH` on both commands to select a cache other than `.surveyor/schemas`. `run` verifies cached bytes and rewrites remote references in staged copies, leaving original files intact. Missing, disallowed or changed dependencies produce an input diagnostic. Use a fresh cache and results directory to refresh the snapshot.

The resolver handles file and HTTPS `$ref` links. It does not implement every JSON Schema base URI rule, such as scope changes through `$id` or `$dynamicRef`. Check these specifications separately.

## Execution

`--container` and `--no-container` override the manifest. The default Docker image is pinned by digest in [Plan.java](../src/main/java/io/github/wilx/surveyor/Plan.java). Set `image` to use another trusted, locally available image. The Docker runner expects a Linux host with local bind mounts, a non-root user and a compatible image with Java and Maven on PATH.

Jobs use a read-only container filesystem, a private scratch directory, no network and a read-only Maven cache. The generator sees a staged input tree. Compilation sees the generated project. Use a dedicated cache with no credentials. Host preparation and remote schema fetching remain separate from this execution environment.

`--generate-jobs` and `--compile-jobs` default to one each. The two stages can overlap. Each generator gets `-Xmx16g`, including the Maven JVM when it runs the plugin. Compilation uses a separate process. Budget for native memory and concurrent compilers as well as generator heaps. A timeout ends its job and leaves other cases running.

### YAML document size

`maxYamlCodePoints` limits each YAML input document to 33,554,432 Unicode code points by default. Set a positive integer in the manifest or override it with `--max-yaml-code-points`. For example, to double the limit for one survey, use the same override during preparation and execution.

```sh
surveyor prepare -m survey.yaml --max-yaml-code-points 67108864
surveyor run -m survey.yaml --max-yaml-code-points 67108864 --out results/large
```

Surveyor applies the limit when scanning directories and staging specifications and referenced schemas. It passes `-DmaxYamlCodePoints=<limit>` to the CLI JVM before `-jar` and to the Maven plugin JVM through `MAVEN_OPTS`, including retries. This works locally and in containers. The separate compilation JVM, 16 GiB generator heap and 32 MiB download cap per remote schema are unchanged.

Each build records the effective `maxYamlCodePoints` in `run.json`. The rerun commands in the summary include the value. Use a new output directory when changing the limit or starting from a run that predates this setting. Comparisons flag a change in the environment when the limits differ or only one run records a limit.

### Disk space monitoring

Surveyor checks the usable space available to the current user before starting work. The minimum is 1 GiB (1,073,741,824 bytes) on each relevant host filesystem. For new directories it checks the nearest existing parent.

| Command | Locations checked |
| --- | --- |
| `prepare` | JVM temporary directory, selected Maven repositories and the schema cache when remote fetching is enabled |
| `run`, `rerun` | JVM temporary directory for staged files and generated projects, results destination and local Maven repositories |
| `compare` | Directory containing the comparison file |

Container jobs use host storage for generated projects. Their read-only Maven repositories and in-memory container filesystems are excluded.

Surveyor checks again before launching each process, every second while it runs and between stages. The check is periodic. A large write can consume space between checks. If space drops below the minimum or the filesystem cannot be checked, Surveyor reports the affected path, stops the batch and exits with status 1. This interruption does not count as a client failure.

After freeing space, repeat a stopped `run` with `--resume` and the original arguments. Saved cases are reused and unfinished work runs again. For other commands, repeat the original command.

## Extending the catalog

Start with [catalog.yaml](../src/main/resources/catalog.yaml). Pass your file with `--catalog PATH` to both `prepare` and `run`. Catalogs define executable commands and must be trusted.

Each named entry supplies `generator`, optional `library`, generator `options`, a `sourceDir`, a source glob relative to that directory, an output `classes` glob relative to the generated project, and a `compile` argument list. The first element is the executable. Commands run directly without a shell. The Maven runner injects batch mode, the repository location and offline mode during the survey.

`evidence` maps relative file paths to lists of literal strings. Use distinctive imports and dependencies in the generated [probe](../src/main/resources/probe.yaml) to verify the requested client and JSON parser. A generator warning about a serializer substitution or missing evidence produces a profile failure. For clients without a selectable serializer, check evidence for their fixed implementation. A candidate that fails verification remains visible in results.

The bundled catalog currently verifies Java RestClient with Jackson 2. Other languages need explicit entries, appropriate tools and output checks. The CLI reports client names, option keys and available library and serializer names where advertised. Plugin discovery uses its configuration help. Treat these lists as candidates for review, since a generator can reject or replace a combination at runtime.
