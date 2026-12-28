# Java RestClient with Jackson 2

**OpenAPI Generator CLI 7.29.0 and local 7.30.0-SNAPSHOT gave the same results.** For all 3,934 comparable definitions, the two builds recorded the same generation and compilation outcomes. All 68 validation retries also matched. We found no fixes, regressions or changes in normalized diagnostics.

[Per-definition CSV](cases.csv) · [Comparison with diagnostics](cli-diff.json) · [Counts](totals.json) · [Reproduction records](reproductions.json)

The [supplemental survey](supplement/report.md) restored the missing references for all 204 blocked definitions. Both builds compiled all 204 clients on the first attempt. The results below cover the original directory snapshot.

The [compilation failure analysis](compilation/report.md) groups all 115 default and 15 retry failures into 33 patterns. Its [interactive explorer](compilation/index.html) lets you filter the cases and inspect compiler messages, generated source excerpts and experimental results.

## Generation and compilation

We ran the survey on 28 December 2026. The [APIs.guru snapshot](https://github.com/APIs-guru/openapi-directory/tree/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49) contains 4,138 definitions across all API versions, including 2,168 swagger.yaml files and 1,970 openapi.yaml files. Each column counts every definition once, including those blocked by missing references.

| Primary outcome | [Release](release/summary.json) | [Local](local/summary.json) |
| --- | ---: | ---: |
| Missing local reference, generation blocked | 204 | 204 |
| Failed specification validation | 68 | 68 |
| Other generation failure | 33 | 33 |
| Generated but failed compilation | 115 | 115 |
| Generated and compiled | 3,718 | 3,718 |
| **Total** | **4,138** | **4,138** |

Each build generated **3,833 of 3,934** clients with available inputs (97.43%). Of those generated clients, **3,718 of 3,833** compiled (97.00%). That gives a first-attempt success rate of **94.51%** among comparable inputs and **89.85%** across the complete directory.

### Validation retries

Each build retried the same 68 validation failures once with validation disabled. Of those, 67 generated, 52 compiled, 15 failed compilation and one failed generation. Including recoveries, **3,770 of 3,934** comparable definitions compiled (95.83%), or **3,770 of 4,138** across the directory (91.11%). A successful retry does not establish that the generated client covers the entire specification.

## Recurring problems

- **Missing local references.** The snapshot lacked files referenced by 203 Azure definitions and one Spotify definition. Neither generator ran on these 204 paths. The CSV lists the first missing file observed for each.
- **YAML limits.** In 28 of 33 primary generation failures, the log reported the parser's 3,145,728-code-point limit. One example is [Amazon EC2](release/reruns/38ffa91428f7dbc47a49.json).
- **Compiler errors.** Across the 115 primary compiler failures, the first Java diagnostic was “cannot find symbol” in 49 cases and “&lt;identifier&gt; expected” in 19. These counts describe the first reported error per project. For example, [Ably Control 1.0.14](release/reruns/f35ac733321eb326d6a2.json) could not resolve IftttRulePatch.

## Method

The [surveyor](https://github.com/wilx/openapi-generator-surveyor/commit/8aff1275d1d1b0581421e29336f7db27799cfa67) compared the [release CLI](release/run.json) with a [local CLI](local/run.json) built from [8cb07af927c](https://github.com/OpenAPITools/openapi-generator/commit/8cb07af927c214cc8499296338e5a503f411130e). Both passed the RestClient and Jackson 2 profile checks. Surveyor verified [input checksums](inputs.json) and generator artifact hashes before and after the survey.

The [manifest](survey.yaml) selected offline Docker jobs with JDK 17, Maven 3.9.16, a 16 GiB heap per generator, two generation slots, two compilation slots and a 300-second timeout per stage. Maven compiled each generated project's main sources using its own POM. This comparison covers CLI generation only. It does not measure runtime JSON behavior, API compatibility or source identity.

## Reading the results

The CSV has one row per definition. Blank retry columns mean the default attempt did not fail validation. The shared `case_id` identifies the same definition in both builds. A fresh run stores its full records under `<build>/cases/<case_id>.json`. This report includes the six verification records and the full comparison. Missing-file diagnostics use paths relative to the corpus root.

## Reproduction checks

All six reruns reproduced the original stage outcomes. Each pair shows generation followed by compilation. A failed generation leaves compilation marked `NOT_RUN`.

| Build | Case | Attempt | Original | Repeated |
| --- | --- | --- | --- | --- |
| release | [APIs/ably.net/control/1.0.14/openapi.yaml](release/reruns/f35ac733321eb326d6a2.json) | default | PASS / COMPILER | PASS / COMPILER |
| release | [APIs/adyen.com/PayoutService/46/openapi.yaml](release/reruns/dceb0c6e2da3e7edc1d5.json) | default | VALIDATION / NOT_RUN | VALIDATION / NOT_RUN |
| release | [APIs/amazonaws.com/ec2/2016-11-15/openapi.yaml](release/reruns/38ffa91428f7dbc47a49.json) | default | GENERATION / NOT_RUN | GENERATION / NOT_RUN |
| local | [APIs/ably.net/control/1.0.14/openapi.yaml](local/reruns/f35ac733321eb326d6a2.json) | default | PASS / COMPILER | PASS / COMPILER |
| local | [APIs/adyen.com/PayoutService/46/openapi.yaml](local/reruns/dceb0c6e2da3e7edc1d5.json) | default | VALIDATION / NOT_RUN | VALIDATION / NOT_RUN |
| local | [APIs/amazonaws.com/ec2/2016-11-15/openapi.yaml](local/reruns/38ffa91428f7dbc47a49.json) | default | GENERATION / NOT_RUN | GENERATION / NOT_RUN |

## Repeat the comparison

Use the [pilot prerequisites](../../docs/pilot.md#prepare-the-inputs) and [candidate build instructions](../../docs/pilot.md#install-the-candidate). The full survey uses the CLI for generation. Run the following from the surveyor repository with `bin` on your `PATH` and the pinned Docker image available.

```sh
report=reports/2026-12-28-java-restclient-jackson
corpus=inputs/openapi-directory-f04b8d0
out=results/restclient-full
git clone --filter=blob:none --no-checkout https://github.com/APIs-guru/openapi-directory.git "$corpus"
git -C "$corpus" checkout --detach f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49
surveyor prepare -m "$report/survey.yaml"
surveyor run -m "$report/survey.yaml" --out "$out"
surveyor compare "$out/release" "$out/local" --out "$out/cli-diff.json"
```

The [manifest](survey.yaml) resolves the corpus path relative to its own directory. To reuse an existing checkout of the same snapshot, pass `--root /path/to/checkout` to both `prepare` and `run`.
