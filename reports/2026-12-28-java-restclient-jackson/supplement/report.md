# Restoring local references for 204 Java RestClient definitions

**Both CLI builds generated and compiled all 204 clients with default validation.** Stage outcomes and normalized diagnostics matched for every definition. The [original survey](../report.md) measured the unmodified directory. For this follow-up, we checked the entry YAMLs against the [original hashes](../inputs.json) and supplied the missing dependencies in a separate input tree.

[Reference map](references.csv) · [Outcomes by definition](outcomes.csv) · [Detailed comparison](cli-diff.json) · [Source checksums](dependencies.json)

## What was missing

There were 410 external `$ref` occurrences across 204 definitions. They resolve to 188 distinct documents. The survey previously recorded the first missing file in each blocked definition.

### Microsoft Azure Network

The [directory snapshot](https://github.com/APIs-guru/openapi-directory/tree/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49) splits the Network API into separate service and version directories. The original Microsoft documents use relative references to JSON files in a shared directory for each API version. A reference such as `./routeFilter.json#/definitions/RouteFilter` therefore no longer finds its neighbor after the split.

For each of the 203 Azure YAMLs, we used `info.x-origin` to resolve the original relative path and kept its API version. Of 187 distinct Azure targets, 173 have a YAML counterpart with a matching origin URL and JSON Pointer in the directory. These account for 316 direct references. The other 14 targets are 13 versions of `networkInterface.json` and the 2017-03-01 version of `expressRouteCircuit.json`. Following nested links leaves 101 entry points whose complete reference graph has directory counterparts. The other 102 require outside files.

The test used [Microsoft's historical JSON files](https://github.com/Azure/azure-rest-api-specs/tree/3d12d70d765934c2f59d1d1d3eb4485719c04361/specification/network/resource-manager/Microsoft.Network/stable) consistently for all 23 API versions. The chosen repository revision is from 31 July 2020, just before [an Azure directory update](https://github.com/APIs-guru/openapi-directory/commit/1982a9f036e61489b805f43d9f6bd3633f770c60). The original URLs referenced a moving branch and the entries came from several import dates. This is a version-matched reconstruction. We could not confirm whether the files were byte-for-byte identical to those used during each import.

- All 409 Azure references point to definitions in the correct API version. Of these, 400 appear at the same source location and nine follow an intermediate reference through `expressRouteCircuit.json` that was expanded inline in the directory.
- We verified 19,354 nested reference occurrences in 280 JSON specifications and 2,832 example documents. Every file and pointer resolved.
- For an example, compare the [directory entry](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/azure.com/network-expressRouteCircuit/2016-12-01/swagger.yaml) with the [provider's sibling routeFilter.json](https://github.com/Azure/azure-rest-api-specs/blob/3d12d70d765934c2f59d1d1d3eb4485719c04361/specification/network/resource-manager/Microsoft.Network/stable/2016-12-01/routeFilter.json).

### Spotify Web API

The [directory entry](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/spotify.com/1.0.0/openapi.yaml#L7286-L7288) references `../policies.yaml` in the vendor extension `components.x-spotify-policy`. The [old relative URL](https://developer.spotify.com/_data/documentation/web-api/policies.yaml) returned HTTP 404. The [original schema URL](https://developer.spotify.com/_data/documentation/web-api/reference/open-api-schema.yml) now redirects to [Spotify's current schema](https://developer.spotify.com/reference/web-api/open-api-schema-personal.yaml). Resolving the same relative reference there leads to [Spotify's policy file](https://developer.spotify.com/reference/policies.yaml).

The retrieved file includes all nine policy keys present in the pinned YAML plus `MachineLearning`. Its historical contents are unverified. We kept the original entry point and added only the policy file. Its SHA-256 is `c40577926d8ecb1fbccfdc97320fd90a1ec04fbe0e1f2a8cf4eb82a1017e4215`.

## Reference inventory

A definition may reference several files. The last column counts distinct versioned documents that have a counterpart in the directory.

| Target | References | Definitions using it | Source documents | Directory counterparts |
| --- | ---: | ---: | ---: | ---: |
| `applicationGateway.json` | 9 | 9 | 9 | 9 |
| `expressRouteCircuit.json` | 17 | 17 | 17 | 16 |
| `interfaceEndpoint.json` | 5 | 5 | 5 | 5 |
| `loadBalancer.json` | 17 | 13 | 13 | 13 |
| `networkInterface.json` | 142 | 110 | 23 | 10 |
| `networkProfile.json` | 9 | 9 | 9 | 9 |
| `networkSecurityGroup.json` | 27 | 27 | 23 | 23 |
| `policies.yaml` | 1 | 1 | 1 | 0 |
| `privateEndpoint.json` | 4 | 4 | 4 | 4 |
| `publicIpAddress.json` | 17 | 13 | 13 | 13 |
| `routeFilter.json` | 40 | 25 | 16 | 16 |
| `routeTable.json` | 23 | 23 | 23 | 23 |
| `serviceEndpointPolicy.json` | 9 | 9 | 9 | 9 |
| `virtualNetwork.json` | 90 | 86 | 23 | 23 |

## Supplemental results

| CLI build | Entries | Generated | Compiled | Retries |
| --- | ---: | ---: | ---: | ---: |
| [7.29.0](run/release/summary.json) | 204 | 204 | 204 | 0 |
| [7.30.0-SNAPSHOT at 8cb07af927c](run/local/summary.json) | 204 | 204 | 204 | 0 |

The [release](run/release/run.json) and [local build](run/local/run.json) used the same respective CLI artifacts, profile, container, JDK, Maven, heap and timeouts as the main survey. The [manifest](survey.yaml) selects only original entry points. Each build reported circular `allOf` references while generating examples for 167 Azure definitions. Each also reported five Spotify discriminator warnings. Compilation does not establish runtime correctness or completeness of the generated examples.

Combining the unchanged original outcomes for 3,934 definitions with these 204 supplemental results gives 4,037 generated and 3,922 compiled on the first attempt per build (94.78% of all 4,138 definitions compiled). Including 52 successful validation retries from the original survey gives 3,974 compiled (96.04%). These combined counts describe an augmented corpus.

## Reproduce the supplement

Run these commands from the repository root using Python 3.9 or later. Both scripts use only the standard library. The [reference map](references.csv) records the source location, original URL, matching directory file where available, provider URL and checksum of each target. The [entry points](entries.json), [dependency hashes](dependencies.json) and [file lists](expected-files.json) are the inputs to [restore.py](restore.py).

### Verify the published results

[verify_runs.py](verify_runs.py) checks the published mappings and outcomes against the 204 blocked case IDs and input hashes in the main report. This step works offline from a clean checkout.

```sh
python3 -B reports/2026-12-28-java-restclient-jackson/supplement/verify_runs.py
```

### Fetch the sources

Use a fresh checkout for these commands. If you already have the pinned sources, skip the corresponding downloads and use your existing paths in the restoration step. The Azure checkout is limited to the stable Network specifications. Spotify serves a live file. If it changes, supply a saved copy matching the digest above.

```sh
set -eu
mkdir -p inputs
directory=inputs/openapi-directory-f04b8d0
azure=inputs/azure-rest-api-specs-3d12d70
mkdir "$directory"
curl -fsSL --retry 2 -o inputs/directory-f04b8d0.tar.gz \
  https://codeload.github.com/APIs-guru/openapi-directory/tar.gz/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49
tar -xzf inputs/directory-f04b8d0.tar.gz --strip-components=1 -C "$directory" \
  openapi-directory-f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs

git init -q "$azure"
git -C "$azure" remote add origin https://github.com/Azure/azure-rest-api-specs.git
git -C "$azure" sparse-checkout set --cone specification/network/resource-manager/Microsoft.Network/stable
git -C "$azure" fetch --no-tags --depth=1 --filter=blob:none origin 3d12d70d765934c2f59d1d1d3eb4485719c04361
git -C "$azure" checkout --detach FETCH_HEAD
curl -fsSL --retry 2 -o inputs/spotify-policies.yaml https://developer.spotify.com/reference/policies.yaml
```

### Restore and check the inputs

The script checks every input against its recorded SHA-256 and creates a new directory only after all checks pass. It leaves the original files unchanged. Identical dependencies can share hard links inside the restored tree, so treat it as read-only.

```sh
set -eu
report=reports/2026-12-28-java-restclient-jackson/supplement
restored=inputs/restclient-supplement
python3 "$report/restore.py" inputs/openapi-directory-f04b8d0 \
  inputs/azure-rest-api-specs-3d12d70 inputs/spotify-policies.yaml "$restored"
python3 -B "$report/verify_runs.py" --inputs "$restored"
```

### Repeat the CLI comparison

Build Surveyor, pull the Docker image and [install the candidate](../../../docs/pilot.md#install-the-candidate) as described in the [pilot instructions](../../../docs/pilot.md#prepare-the-inputs). The pilot's six input files are unnecessary here. With JDK 17 and Maven 3.9.16 on the host, run the following commands. Preparation uses the bundled probe locally. The survey runs offline in Docker and compiles the main sources of each generated Maven project.

```sh
set -eu
report=reports/2026-12-28-java-restclient-jackson/supplement
out=results/restclient-supplement
java -Xmx6g -jar target/surveyor.jar prepare -m "$report/survey.yaml"
java -Xmx6g -jar target/surveyor.jar run -m "$report/survey.yaml" --out "$out"
java -Xmx6g -jar target/surveyor.jar compare "$out/release" "$out/local" --out "$out/cli-diff.json"
python3 -B "$report/verify_runs.py" --run "$out"
```

The 6 GiB limit applies to Surveyor. Each generator JVM has its own 16 GiB heap limit. The final check compares all recorded input hashes and stage outcomes with the published results. See the new `cli-diff.json` for diagnostic differences between the two builds.
