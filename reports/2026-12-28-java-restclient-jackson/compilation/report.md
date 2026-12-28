# Java RestClient with Jackson 2 · Compilation failures

[Explore cases](index.html) · [Patterns](patterns.csv) · [All 130 cases](cases.csv) · [All diagnostics](diagnostics.jsonl) · [Experimental checks](experiments.csv)

**Three recurring import mistakes account for 21 default failures.** All 21 clients compiled after editing only the imports in generated Java. This gives three focused starting points for upstream tests. The largest concentration by version is Azure Application Gateway, where one reference problem can hide another.

The [original survey](../report.md) found 115 clients that failed compilation after ordinary generation. Another 15 reached compilation only after retrying failed validation with `--skip-validate-spec`. The [restored inputs](../supplement/report.md) added 204 successful compilations and no new failures. The 7.29.0 release and [local 7.30.0-SNAPSHOT](https://github.com/OpenAPITools/openapi-generator/commit/8cb07af927c214cc8499296338e5a503f411130e) had identical sequences of Java diagnostics for all 130 failing paths, including locations and symbol details.

## Using the explorer

Download [index.html](index.html) with the **Download raw file** button on GitHub and open it locally, or open it directly from a checkout. The filters and expandable cases work offline. The links to the report and data files use the files in this directory. Search by API name, model, diagnostic or case ID. Each case ID also appears in the [original survey data](../cases.csv).

## What failed

| Primary family | Default | Retry only | Specs | API directories | Diagnostics |
| --- | ---: | ---: | ---: | ---: | ---: |
| Imports and Java type conflicts | 32 | 1 | 33 | 32 | 762 |
| References within a document | 26 | 3 | 29 | 7 | 2,346 |
| Invalid or colliding Java names | 17 | 4 | 21 | 21 | 524 |
| Enums and union types | 16 | 3 | 19 | 19 | 413 |
| Field initialization | 10 | 0 | 10 | 10 | 20 |
| Skipped or absent models | 5 | 4 | 9 | 9 | 495 |
| Inheritance and collection types | 9 | 0 | 9 | 9 | 81 |
| **Total** | 115 | 15 | 130 | 107 | 4,641 |

Each versioned specification has one primary pattern. The API directory count removes the version and filename from the path. Separate service directories stay separate, including the four GitHub Enterprise Server directories. Diagnostics count messages under the primary pattern of the failing project. A single cause can produce many messages. In 22 projects the log stops at 100 errors, so counts can be incomplete.

## Three import fixes to test first

| Pattern | Specs | Diagnostics | Change that compiled | Example |
| --- | ---: | ---: | --- | --- |
| I1 | 8 | 23 | Drop unused imports of form models skipped by the generator. | [carbone.io/1.2.0](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/carbone.io/1.2.0/openapi.yaml) |
| I2 | 7 | 172 | Import the generated `PassThroughQuery` for deepObject parameters. | [apideck.com/ecommerce/10.0.0](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/apideck.com/ecommerce/10.0.0/openapi.yaml) |
| I3 | 6 | 96 | Import the generated `Schema` model in place of the Swagger annotation. | [googleapis.com/pubsub/v1](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/googleapis.com/pubsub/v1/openapi.yaml) |

Together these cover **21 of 115 default failures (18.3%)** and 291 reported errors. Removing the unused `java.util.Locale` import in three more projects and importing `ArrayList` in one brings the total resolved by import edits alone to **25**. Another five clients compiled after fully qualifying conflicting Java types or annotations. The generated POMs stayed unchanged.

## Where one failure hides another

- **Azure Application Gateway** contributes 23 versions and 2,241 diagnostics (48.3%). Eleven versions have missing models such as `Model0` from `allOf/0`. In the other 12, untyped `UNKNOWN_PARAMETER_NAME` arguments stop compilation first. The referenced parameters resolve within each YAML. Inlining only those parameters in copies eliminated the syntax errors in every version and exposed missing `Model0` in all 12. None of those variants compiled. These pointers are separate from the missing external files in the supplement.
- **[cpy.re/peertube/5.1.0](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/cpy.re/peertube/5.1.0/openapi.yaml)** first needs `java.util.Set`. Adding it reveals four calls to `formParams.addAll` that require a list. Copying the tags into an `ArrayList` at those calls allowed compilation.
- **[telnyx.com/2.0.0](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/telnyx.com/2.0.0/openapi.yaml)** has three pairs of colliding schema names. Renaming one side of each pair removed 39 errors. Dropping four unused multipart imports cleared the remaining errors. This was a validation retry.
- **[just-eat.co.uk/1.0.0](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/just-eat.co.uk/1.0.0/openapi.yaml)** has 64 diagnostics involving `Enum`, 17 unbound initializer names and 17 incompatible `getCode()` overrides. It is counted once in E3, with the other patterns recorded in the case data. Linode and Rev.ai also show more than one problem.

## Input-sensitive results

Seven Codat clients reference classes suppressed by `x-internal`. Every missing symbol matches a skipped schema after allowing for Java name normalization. Setting the flags to false in copies let all seven compile, including four validation retries. This changes which models are exposed and is only a diagnostic experiment.

Quoting YAML keys named `no`, `on` or `off` allowed four clients to compile, including two retries. The unmodified sources had fields named `true` or `false`. [snyk.io/1.0.0](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/snyk.io/1.0.0/openapi.yaml) explicitly uses the quoted keys `"true"` and `"false"`, so preserving the key alone cannot produce a legal Java field name. Renaming one of two colliding schemas also allowed both affected AWS clients and BBC to compile.

## All 33 patterns

### Imports and Java type conflicts

| ID | Pattern | Default | Retry | Evidence | Example |
| --- | --- | ---: | ---: | --- | --- |
| I1 | Unused imports of skipped form models | 8 | 0 | Generation skips form-only models under skipFormModel. The API files still import them. All 23 offending imports are unused. | [carbone.io/1.2.0](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/carbone.io/1.2.0/openapi.yaml) |
| I2 | Missing query model import | 7 | 0 | The deepObject parameter uses PassThroughQuery. The model exists, but the operation class does not import it. | [apideck.com/ecommerce/10.0.0](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/apideck.com/ecommerce/10.0.0/openapi.yaml) |
| I3 | Schema resolves to a Swagger annotation | 6 | 0 | The generated Schema.java exists. Operations import io.swagger.v3.oas.annotations.media.Schema instead of using the model. | [googleapis.com/pubsub/v1](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/googleapis.com/pubsub/v1/openapi.yaml) |
| I4 | Ambiguous imports in operation classes | 4 | 0 | The generated model and a library class share a simple name. Locale collides with java.util.Locale and MediaType with Spring MediaType. | [appwrite.io/client/0.9.3](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/appwrite.io/client/0.9.3/openapi.yaml) |
| I5 | Models shadow standard types or annotations | 4 | 1 | A generated class named Override, String, Objects or JsonProperty hides or conflicts with a standard Java or Jackson type. | [azure.com/iotcentral/preview](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/azure.com/iotcentral/preview/swagger.yaml) |
| I6 | Missing collection imports | 2 | 0 | PeerTube form parameters use Set and the VTEX gift card initializer uses ArrayList without importing them. | [cpy.re/peertube/5.1.0](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/cpy.re/peertube/5.1.0/openapi.yaml) |
| I7 | Missing XML support in a JSON client | 1 | 0 | Twilio models use JacksonXmlRootElement, JacksonXmlProperty, JsonSerialize and XmlNullToEmptyStringSerializer. The generated project cannot resolve them. | [twilio.com/api/1.55.0](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/twilio.com/api/1.55.0/openapi.yaml) |

### References within a document

| ID | Pattern | Default | Retry | Evidence | Example |
| --- | --- | ---: | ---: | --- | --- |
| R1 | References to operation parameters lose their types | 12 | 0 | Azure Application Gateway emits untyped UNKNOWN_PARAMETER_NAME arguments. Local references point into other operations’ parameter arrays. Inlining these exposes the same missing models as R2. | [azure.com/network-applicationGateway/2018-04-01](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/azure.com/network-applicationGateway/2018-04-01/swagger.yaml) |
| R2 | Nested schema references become model names | 11 | 0 | Older Application Gateway versions import missing classes such as Model0 from allOf/0. Other nested pointers yield Subnet or Items. All 11 report Model0. | [azure.com/network-applicationGateway/2015-06-15](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/azure.com/network-applicationGateway/2015-06-15/swagger.yaml) |
| R3 | Other unresolved nested pointers | 3 | 2 | The generator reports unresolved in-document targets. Fragments ending in items, instance or data surface as missing Java types. Conjur emits ERRORUNKNOWN for parameter schemas under paths. | [twinehealth.com/v7.78.1](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/twinehealth.com/v7.78.1/openapi.yaml) |
| R4 | Response components used as schemas | 0 | 1 | Rev.ai uses references to CaptionSrt, CaptionVtt and TranscriptText under components/responses in schema positions. Validation flags the target kind. The retry imports these names as models. | [rev.ai/v1](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/rev.ai/v1/openapi.yaml) |

### Invalid or colliding Java names

| ID | Pattern | Default | Retry | Evidence | Example |
| --- | --- | ---: | ---: | --- | --- |
| N1 | Two wire names produce one Java member | 4 | 1 | Separate properties normalize to the same constant, field or accessor. Examples include _id and id, x-axis and xAxis, and caller-name and caller_name. | [bufferapp.com/1](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/bufferapp.com/1/swagger.yaml) |
| N2 | Boolean literals used as identifiers | 3 | 2 | Generated fields are named true or false. Four YAML documents contain unquoted no, on or off keys. Snyk explicitly uses the strings "true" and "false". | [fec.gov/1.0](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/fec.gov/1.0/openapi.yaml) |
| N3 | Schema names collapse to one model name | 3 | 1 | Distinct schema keys differ only by case or separators. Missing classes include EventType, Endpoint, DateRange and PhoneNumber. Renaming one side removes these missing symbols. | [amazonaws.com/health/2016-08-04](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/amazonaws.com/health/2016-08-04/openapi.yaml) |
| N4 | Empty property or parameter name | 4 | 0 | An empty input name leaves a blank in a field or method signature. Both declarations and later uses fail to parse. | [brainbi.net/1.0.0](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/brainbi.net/1.0.0/openapi.yaml) |
| N5 | Public class name differs from file name | 1 | 0 | The generator warns about path collisions. Files including FileDto0.java contain unsuffixed public types such as FileDto. | [xtrf.eu/2.0](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/xtrf.eu/2.0/openapi.yaml) |
| N6 | Invalid characters in generated names | 2 | 0 | AppVeyor supplies Only Selected in x-enum-varnames. Geneea retains guillemets in a Java local variable. Both fail lexical or syntax checks. | [appveyor.com/1.0.0](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/appveyor.com/1.0.0/swagger.yaml) |

### Enums and union types

| ID | Pattern | Default | Retry | Evidence | Example |
| --- | --- | ---: | ---: | --- | --- |
| E1 | An array declares enum values on the array itself | 5 | 0 | Scalar values appear in an enum on the array. Four clients emit an empty nested enum named String. DRACOON declares a scalar enum, initializes it with an ArrayList and calls add on it. | [gerermesaffaires.com/1.0.6](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/gerermesaffaires.com/1.0.6/openapi.yaml) |
| E2 | An anyOf becomes an enum with an absent value type | 4 | 0 | Four GitHub Enterprise versions combine string choices with an object for Pages source. The generated enum uses an unresolved AnyOfstring… type for its value. | [github.com/ghes-2.18/1.1.4](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/github.com/ghes-2.18/1.1.4/openapi.yaml) |
| E3 | String format enum becomes a Java type | 3 | 1 | With format set to enum, the output refers to a model named Enum, treats Enum as the value type or calls Enum.valueOf with just a string. | [cisco.com/0.0.3](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/cisco.com/0.0.3/swagger.yaml) |
| E4 | Integer enums with textual values | 2 | 1 | Integer schemas list non-integer strings such as Full-Time or created. The emitted enum has no constants or separator before its fields. | [gov.bc.ca/jobposting/1.0.0](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/gov.bc.ca/jobposting/1.0.0/openapi.yaml) |
| E5 | Null-only enum | 1 | 1 | A null-only value list leads to a Java enum with no constants or separator before its fields. | [gsmtasks.com/2.4.13](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/gsmtasks.com/2.4.13/openapi.yaml) |
| E6 | Untyped const alternatives | 1 | 0 | Vercel uses oneOf with const values. The generated enum calls Object.valueOf(String), which does not exist. | [vercel.com/0.0.1](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/vercel.com/0.0.1/openapi.yaml) |

### Field initialization

| ID | Pattern | Default | Retry | Evidence | Example |
| --- | --- | ---: | ---: | --- | --- |
| D1 | Defaults for oneOf or anyOf fields | 4 | 0 | The initializer does not construct the union model. It emits a boolean, a bare string or an empty expression where the generated field expects the union type. | [openstates.org/2021.11.12](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/openstates.org/2021.11.12/openapi.yaml) |
| D2 | Enum initializer has the wrong type or name | 3 | 0 | Docker constructs an enum with new. Figshare emits a name outside the listed choices. ShipEngine assigns a string directly to an enum. | [docker.com/engine/1.33](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/docker.com/engine/1.33/openapi.yaml) |
| D3 | Untyped default inside JsonNullable.of | 2 | 0 | A string default on an untyped property becomes a bare identifier or an empty call to JsonNullable.of(). | [superset.apache.local/superset/v1](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/superset.apache.local/superset/v1/openapi.yaml) |
| D4 | Unquoted discriminator value | 1 | 0 | Rebilly maps the discriminator value Apple Pay to a subtype. The generated String initializer contains Apple Pay without quotes. | [rebilly.com/2.1](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/rebilly.com/2.1/openapi.yaml) |

### Skipped or absent models

| ID | Pattern | Default | Retry | Evidence | Example |
| --- | --- | ---: | ---: | --- | --- |
| S1 | References to models filtered by x-internal | 3 | 4 | All seven Codat clients reference classes the generator says it skipped because x-internal is true. Clearing those flags in copies allows compilation. | [codat.io/banking/2.1.0](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/codat.io/banking/2.1.0/openapi.yaml) |
| S2 | Discriminator or field refers to an absent model | 2 | 0 | Ably maps a subtype to ifttt_rule_patch, which has only extension keys. The New York Times client uses GeoFacet even though generation skips the array alias. | [ably.net/control/1.0.14](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/ably.net/control/1.0.14/openapi.yaml) |

### Inheritance and collection types

| ID | Pattern | Default | Retry | Evidence | Example |
| --- | --- | ---: | ---: | --- | --- |
| T1 | Incompatible inherited getter | 5 | 0 | A child redeclares a property using a type that cannot override the parent getter. Examples include a new enum replacing a string and unrelated child and parent model types. | [apple.com/sirikit-cloud-media/1.0.2](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/apple.com/sirikit-cloud-media/1.0.2/openapi.yaml) |
| T2 | Collection narrowing and method erasure | 1 | 0 | Zalando narrows Page.content from List&lt;Object&gt; to typed lists in subclasses. Getters have incompatible return types and the generated mutators clash after erasure. | [zalando.com/v1.0](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/zalando.com/v1.0/swagger.yaml) |
| T3 | Map emitted with one type argument | 2 | 0 | The field combines type array with additionalProperties. Generated Java uses Map&lt;Object&gt;, which is missing the second type argument. | [mastodon.local/1.0](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/mastodon.local/1.0/openapi.yaml) |
| T4 | Constructor assigns a raw value to a nullable field | 1 | 0 | A generated constructor assigns an OffsetDateTime parameter to an inherited JsonNullable&lt;OffsetDateTime&gt; field without wrapping it. | [windows.net/graphrbac/1.6](https://github.com/APIs-guru/openapi-directory/blob/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49/APIs/windows.net/graphrbac/1.6/openapi.yaml) |

## Method and limitations

- The survey used the CLI, Java RestClient with Jackson 2, JDK 17 and Maven 3.9.16. [Inputs](https://github.com/APIs-guru/openapi-directory/tree/f04b8d0bcd39c52e1cf3ad7a5fe744709832ae49) and generator artifacts were pinned. Each build contributes the same 4,641 javac records, 4,032 from default attempts and 609 from validation retries. These are counted once. Repeated Maven failure summaries are excluded.
- We verified the failing path, case ID and attempt against the published results. We regenerated all 130 release clients with matching input hashes, options, validation mode and container image. We matched every diagnostic to a generated source location, then grouped by the offending Java construct, referenced symbols, input schema and generator messages. For example, the 58 first messages saying `cannot find symbol` span 16 patterns.
- Each case belongs to the most explanatory pattern supported by the original diagnostics. Where multiple issues coexist, the dominant original failure takes precedence. The case file flags secondary observations, including those exposed only in experiments. The 33 patterns are triage categories. Some reflect unusual or inconsistent specifications, and some could share an upstream fix.
- We ran 60 experimental checks on 58 selected release clients in isolated, offline containers. Of 31 initial Java edits, 30 compiled. Of 27 initial input variants, 14 compiled. PeerTube and Telnyx each compiled on a second check, bringing the number of distinct passing variants to 46. The 12 Azure variants still failed. These checks used the generated Maven project and did not test runtime behavior. The selection was targeted. It does not estimate a general fix rate.
- [Cases](cases.csv) and [diagnostics](diagnostics.jsonl) use the original case IDs. Java paths are relative to `src/main/java/org/openapitools/client/`. Source excerpts come from the release regeneration. The [experiments](experiments.csv) are separate, with step 2 building on step 1 where present. The original measurements, generator and specification checkout are unchanged.
