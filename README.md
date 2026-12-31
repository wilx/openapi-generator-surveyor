# OpenAPI Generator Surveyor

Test whether real API definitions produce clients that compile. Run the same collection against a release and a local build, then see which APIs improved, which regressed and which still fail with different errors.

The first verified profile is **Java Spring RestClient with Jackson 2**. Surveyor tests generation through either the CLI or Maven plugin. A separate Maven process runs `mvn compile` in the generated project. The survey does not exercise live endpoints or JSON behavior at runtime.

[Full APIs.guru survey results](reports/2026-12-28-java-restclient-jackson/report.md) · [Compilation failure analysis](reports/2026-12-28-java-restclient-jackson/compilation/report.md) · [Reproduce the six-definition pilot](docs/pilot.md) · [Manifest and catalog reference](docs/configuration.md) · [Apache 2.0](LICENSE)

## Try a local example

Use JDK 17 and Maven 3.9.16 on your PATH. The example uses a released generator and a small specification included here. It needs no OpenAPI Generator checkout.

```sh
git clone https://github.com/wilx/openapi-generator-surveyor.git
cd openapi-generator-surveyor
mvn -B -ntp verify
export PATH="$PWD/bin:$PATH"

surveyor prepare -m examples/local.yaml
surveyor run -m examples/local.yaml --out results/example
cat results/example/release/summary.md
```

`prepare` downloads the required artifacts and compiles the bundled probe to warm a dedicated Maven repository. It runs locally, even for a container manifest. Only use builds, catalogs and manifests you trust. `run` uses Maven offline and verifies the selected profiles before surveying your inputs. You can also use `java -jar target/surveyor.jar` in place of `surveyor`.

The example runs both release entry points. Look under `results/example/release` for CLI generation and `results/example/plugin` for plugin generation. Use `--build release` to select just one.

## Test your definitions

After preparing the example, these commands use the default released CLI. Choose a new output directory for each run. Input files and patterns are relative to `--root`.

```sh
surveyor run --root /path/to/apis 'orders/openapi.yaml' --out results/orders
surveyor run --root /path/to/apis . --out results/discovered
surveyor run --root /path/to/apis '**/openapi.yaml' '**/swagger.yaml' --out results/selected
```

A directory scan finds documents with a top-level `openapi` or `swagger` field. Explicit paths and patterns also select malformed inputs. Related schemas remain available to each entry point. Keep the root large enough to include shared files. See [configuration](docs/configuration.md) for per-file settings, remote schema caching and local builds.

Surveyor and both generator runners default to **33,554,432 Unicode code points** per YAML document. For larger inputs, set [`maxYamlCodePoints`](docs/configuration.md#yaml-document-size) in the manifest or pass `--max-yaml-code-points`.

For third-party definitions, use the [container instructions](docs/pilot.md). Review inputs first, as recommended by [OpenAPI Generator](https://github.com/OpenAPITools/openapi-generator#readme). Local execution runs generated Maven projects with your user permissions. Containers limit the files and tools available to a job. They do not make arbitrary inputs safe.

## Compare two builds

```sh
surveyor compare results/pilot/release results/pilot/local --out results/cli-diff.json
surveyor compare results/pilot/plugin-release results/pilot/plugin-local --out results/plugin-diff.json
```

Use the two build directories produced by the [pilot](docs/pilot.md), or compare saved runs from different dates. Surveyor matches cases by relative path and profile. It checks the input and reference hashes, profile settings, timeout, invocation method and toolchain before labeling fixes or regressions.

| Baseline | Candidate | Interpretation |
| --- | --- | --- |
| Compiler error | Compiles | Fixed |
| Compiles | Compiler error | Regression |
| Duplicate method | Incompatible types | Diagnostics changed |
| Compiles | Missing dependency | Blocked |
| No matching input | Compiles | Unmatched |

The comparison JSON records both stage outcomes, counts of persistent diagnostics and signed counts of new and disappearing diagnostics. Resume any interrupted runs before comparing them. Positive counts indicate messages added by the candidate. Temporary paths and Java source locations are normalized for matching. Original messages remain in the case records. Check `newOptionsToReview` for generator options added since the baseline.

## Failures and retries

```sh
surveyor run -m examples/retry.yaml --out results/retry
cat results/retry/plugin/summary.md
```

This fixture deliberately omits a path parameter. The default validation failure stays in the primary counts. Only validation failures trigger one fresh attempt with validation disabled. A successful retry is compiled and reported separately. Review its warnings because the parser may have dropped parts of the input.

Each summary includes commands to reproduce failed attempts. Use `--attempt retry` to reproduce a recorded second attempt. A rerun writes under `reruns/` and leaves the original case intact. To resume an interrupted batch, repeat the original `run` command with `--resume`. For changed inputs, toolchains or generator artifacts, choose a new output directory.

Surveyor requires at least **1 GiB of usable space** on each filesystem it writes to. If space falls below that limit, it stops active jobs and exits with an error. Free space and repeat the same `run` command with `--resume` to keep completed cases. See [disk space monitoring](docs/configuration.md#disk-space-monitoring) for details.

## Results

Each build has its own directory.

| File | Contents |
| --- | --- |
| `run.json` | Build coordinates and hashes, tool versions, heap, YAML code point limit, worker limits, catalog checks and available options |
| `inventory.json` | Selected inputs and skipped files |
| `cases/<id>.json` | Input and reference checksums, effective settings, outcomes, timings and diagnostics for each attempt |
| `summary.json`, `summary.md` | Primary counts, retry counts and failure reproduction commands |
| `logs/<id>/` | Failure logs by attempt |
| `checks/` | Failed catalog checks |

Generated projects are temporary. Keep the original inputs, caches, tool versions and local builds if you need to reproduce a run. Local logs and reproduction commands can contain private paths or input data. Review them before sharing.

A completed survey can contain client failures. The command returns a nonzero status for setup errors, unverified profiles and interrupted execution. Read the structured results to judge the clients. JSON and Markdown summaries count each selected input once per profile and build. Compilation is unattempted when generation fails.

## Development

`mvn verify` runs the test suite without a Docker daemon or generator checkout. Use `bin/surveyor --help` for command options. The pilot instructions cover integration checks with real generators and container execution.
