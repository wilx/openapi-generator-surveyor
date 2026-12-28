# Reproduce the RestClient pilot

The pilot exercises the harness using a small, deliberately varied set of definitions. It covers three Swagger 2 and three OpenAPI 3 files from four providers. It does not estimate the success rate for the whole directory.

## Observed results

The baseline was OpenAPI Generator 7.29.0. The candidate was a local build of [8cb07af927c](https://github.com/OpenAPITools/openapi-generator/commit/8cb07af927c214cc8499296338e5a503f411130e), version 7.30.0-SNAPSHOT. The client was Java Spring RestClient with Jackson 2. All jobs ran offline in containers with Temurin 17 and Maven 3.9.16.

| Generation method | Build | Generated | Compiled | Validation retries |
| --- | --- | ---: | ---: | ---: |
| CLI | Released | 6 / 6 | 6 / 6 | 0 |
| CLI | Local | 6 / 6 | 6 / 6 | 0 |
| Maven plugin | Released | 6 / 6 | 6 / 6 | 0 |
| Maven plugin | Local | 6 / 6 | 6 / 6 | 0 |

All six cases were unchanged in each comparison, including the captured diagnostics. The survey measured generation and compilation. Runtime behavior was outside its scope. Warnings can be present in both runs. The separate [validation fixture](../examples/missing-parameter.yaml) failed default validation and compiled on retry through both released entry points.

The [manifest](../examples/pilot.yaml) lists 1Forge, APIs.guru, two Azure Advisor versions, Google Tasks and Google Drive. The [checksums](../examples/pilot.sha256) pin their contents to [this directory snapshot](https://github.com/APIs-guru/openapi-directory/tree/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49).

## Prepare the inputs

Run these commands from the surveyor repository. Use a Linux machine with a local Docker Engine, Git, curl, sha256sum, JDK 17 and Maven 3.9.16. The image is pinned to the digest used for the pilot.

```sh
mvn -B -ntp verify
export PATH="$PWD/bin:$PATH"
bin/fetch-pilot
docker pull maven@sha256:1a352420f7aba21f5ad08df31bab55f74c013fb491f1ae8ab1dd7ff9ed698584
```

For a quick check with only the released CLI, use the commands below. This avoids building the candidate.

```sh
surveyor prepare -m examples/pilot.yaml --build release
surveyor run -m examples/pilot.yaml --build release --out results/quick
```

## Install the candidate

Use a separate checkout and a dedicated Maven repository. This example installs the CLI, plugin, generator and core from the same commit.

```sh
git clone --filter=blob:none --no-checkout https://github.com/OpenAPITools/openapi-generator.git inputs/generator
git -C inputs/generator checkout --detach 8cb07af927c214cc8499296338e5a503f411130e
repo="$PWD/.surveyor/m2"
(
  cd inputs/generator
  mvn -B -ntp -Dmaven.repo.local="$repo" -DskipTests -Dmaven.javadoc.skip=true \
    -Dcheckstyle.skip=true -pl modules/openapi-generator-cli,modules/openapi-generator-maven-plugin \
    -am install
)
```

For a different branch, update the candidate versions and revisions in your own copy of the manifest. Use separate Maven repositories when two branches have the same SNAPSHOT version. The harness records artifact checksums so those builds stay distinguishable.

## Run and compare

```sh
surveyor prepare -m examples/pilot.yaml
surveyor run -m examples/pilot.yaml --out results/pilot
surveyor compare results/pilot/release results/pilot/local --out results/cli-diff.json
surveyor compare results/pilot/plugin-release results/pilot/plugin-local --out results/plugin-diff.json
```

Each invocation of `prepare` compiles the trusted probe on the host. Review the selected tools and dependencies before running it. The public definitions are processed by `run` in disposable containers. Two generators and two compilers can run concurrently in this manifest. Lower the limits with `--generate-jobs 1 --compile-jobs 1` on smaller machines. Each generator can use up to 16 GiB of Java heap.

Check the four `summary.json` files. With six inputs and a single profile, each should record six primary cases. Report any blocked cases alongside compiler failures. Repeating the two compare commands reads the saved results without regenerating clients.

For the full directory, use [directory.yaml](../examples/directory.yaml) with `--root` pointing at a complete, pinned checkout. Do not use the six downloaded inputs as the full corpus.
