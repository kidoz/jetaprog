# Background indexing, code search and navigation graphs

Project scans start on demand by default. A file lookup can finish while
the workspace scan is still running. The [reopen measurements](#cached-reopening-and-navigation)
cover a mixed C# and TypeScript workspace, a Django application, TypeScript
and ESLint. These service benchmarks exclude project builds, server startup
and battery drain.

## Desktop behavior

### Scheduling and caching

- [SessionIndex] shares one initial walk per index. [WorkspaceSymbolIndexService]
  prepares batches of 16 scripts outside the session lock and publishes them
  in order. A requested file, replacement directory, deletion or live overlay
  takes precedence over a late result. The initial walk skips files already
  prepared for local navigation. A file requested after its batch starts
  can still be read twice. Fuzzy symbol scoring uses snapshots of per-file lists.
- A requested walk normally uses up to half the available processors, capped
  at four parallel script workers across the process. High system load or
  60% heap use reduces the batch to two workers. The scan uses one worker
  while typing, during Gradle or Maven work, on battery, at 75% heap use
  or with fewer than four processors.
  These checks happen between batches. The status bar reports progress and
  cache hits every 128 scripts when space and server activity permit.
- Set the desktop JVM property `-Djetaprog.index.idle=true` to try background
  indexing. By default project scans start on demand. After a tab opens, the
  idle job waits three seconds and prioritizes up to 12 open files, active
  file first. The workspace scan then tries up to 12 direct script dependencies
  from those tabs, probing at most 96 paths and eight distinct imports per tab.
  A file lookup pauses speculative reads for 250 ms. Kotlin follows the
  workspace scan where enabled.
  One speculative walk runs across all sessions, with a single worker and a
  4 ms delay per 16 publications. High load or 60% heap use raises the
  delay to 20 ms. Recent typing (one second), Gradle or Maven work, battery
  use or 80% heap pressure pause the idle walk. A project request promotes
  the walk even when paused. A requested walk waits 8 ms per 16 files while
  typing, building or on battery.
- [IndexPower] samples the operating system on demand and reuses the result
  for 30 seconds. Unknown power status permits normal scans. Workspace
  discovery checks before reading eligible files and adds an 8 ms pause
  per MiB of file sizes while speculative, busy or on battery. Kotlin's
  separate scan checks at publication boundaries. Cache writes wait for
  typing and builds to stop, then slow down on battery or at 75% heap use.
- [ScriptSyntax] uses the [JVM Tree-sitter binding] for Python, JavaScript,
  TypeScript, JSX and TSX. [ScriptParsers] keeps at most eight idle parsers
  and trees for up to four recently edited buffers of at most 131,072 UTF-16
  code units each. A subsequent edit updates the changed span in the old
  tree, reparses and collects fresh facts from the resulting tree. Set
  `-Djetaprog.index.treeSitter=false` to disable this path. Without it, web
  files retain their previous extractor and Python relies on providers.
  Each worker caches the grammar's symbol names and field IDs. The syntax
  visitor reads callees and arguments directly. Highlighting is unchanged.
- [ScriptIndex] caches **saved** declarations, occurrences, import and
  re-export records, base types and receiver information in `syntax-v7.zip`
  in per-project user data. Reads verify a SHA-256 key for path and content,
  record size, checksum and declaration paths. Bump the archive version when
  grammar, extraction semantics or the order of the stored symbol, usage
  and receiver enums changes. The archive budgets 16 MiB for
  compressed data, 64 MiB uncompressed and 2 MiB per record. Large projects
  can reopen with partial coverage. A full walk enables delayed atomic writes
  after 1.5 seconds, then 30 seconds for subsequent writes. Closing can
  cancel a write. [Manual refresh] discards this cache and refreshes resident
  indexes.
- During workspace scans, C#, Go and SQL also reuse saved declarations.
  [WorkspaceSymbolIndexService] limits reuse to the built-in, file-local
  [symbol extractors]. A single-file request before the first walk uses
  the extractor directly. Cached declarations feed symbol search and
  fallback navigation. Semantic providers still resolve overrides, calls
  and types. These entries use the `symbols-v2-` prefix plus a language
  ID and the path and content key. Change the prefix when those extraction
  rules change. The first walk with a new archive version rebuilds the cache.
- On the local JVM filesystem, the index hashes the original UTF-8 bytes.
  Only cache misses require decoding. Invalid input still causes a failed
  read. Unsaved text bypasses the archive. Script records are written
  first, then declarations within the remaining budget.
- [ScriptRecord] stores one path per record with declarations and reuses a
  bounded buffer for the archive write. A record that exceeds 2 MiB or
  contains a string longer than 65,535 bytes in modified UTF-8 gets an
  empty entry marked `oversized`. It is parsed again on reopen without
  triggering a full archive rewrite for that miss alone. Reads bound
  collection sizes by the remaining bytes before allocating.
- A per-index table shares equal strings of up to 64 UTF-16 code units in
  16,384 slots. Entries can replace one another, and a hit requires the
  same spelling. Unsaved buffers bypass the table. Clearing the resident
  index releases it. Local binding offsets use `-1` for unresolved targets.

### What the graph can resolve

Semantic providers take priority. Definition and file-scoped usage queries
can load explicit dependencies without scanning the whole workspace.
[ScriptGraph] builds reverse lookups on demand. [ScriptPostings] maps names
and aliases to candidate files. A binding check determines which candidates
actually refer to the symbol. Editing one file updates its entries.
[ScriptIndex] publishes immutable maps of files and saved revisions.
A new snapshot shares unchanged portions of those maps with earlier
snapshots. Name, offset and owner tables are built on demand.

[ScriptPostings] keeps up to 2,048 unresolved or live queries in memory,
with up to 8,192 input paths counted across all entries. Each lookup
records the files it read, including missing candidates. A change drops
queries that consulted that path. An older snapshot can still answer
a query, but cannot populate this table for the newer revision.

[ScriptModules] also tracks missing module candidates. Adding a Python stub
can redirect a binding, and adding a second JavaScript or TypeScript match
can make one ambiguous. Directory changes refresh affected imports. A
change to the root alias configuration rebuilds those tables on demand.

[NavigationLinks] saves successful lookups in `navigation-v5.bin` under
per-project user data. It retains up to 4,096 recent queries within a 4 MiB
archive, with at most 96 inputs and 500 targets per query. Writes start
after 1.5 seconds and replace the file atomically. A failed checksum causes
a fresh lookup. [Manual refresh] clears both archives. Bump the link format
version when resolution rules or the interpretation of saved facts change.

- For scripts, reuse a reference, call target, direct base or overridden
  method only when the root, alias settings and every consulted file still
  match the snapshot. Include previously absent candidates. Rebuild callers
  and subtypes from current occurrences so new files can contribute.
  Unsaved inputs bypass persistence. Local script results remain approximate.
- [KotlinLinks] caches embedded compiler definitions, references and hierarchy answers
  for saved project sources. It verifies source contents, ordered context,
  Kotlin and JVM versions, and the paths and contents of classpath entries.
  The cache requires 1–64 classpath files totaling at most 32 MiB.
  Directories bypass the cache. External server answers stay live.

| Source | Relationships and limits |
| --- | --- |
| Python | Local names, relative imports, aliases, named re-exports, simple annotated parameters, constructors, direct bases, mixins and simple `super()` calls. Runtime imports, custom decorators and metaclasses can change the target. |
| JavaScript and TypeScript | Named imports and re-exports, namespace and destructured CommonJS imports, simple typed receivers, `extends` and `implements`. [ScriptPaths] accepts exact or single-wildcard `paths` with one in-project destination in a root `tsconfig.json` or `jsconfig.json`. Inherited configs, package exports and nested workspaces need a provider. |
| Shared script fallback | Up to 500 usages, grouped call sites, project imports and dependents, and same-name instance methods on related owners, including inherited methods through an intermediate class. Simple factories returning a single constructor can supply a receiver type. Dynamic dispatch, overload compatibility and structural subtyping remain uncertain. |
| Kotlin | [KotlinIndexNavigationService] can use compiler analysis for direct type and override relationships with up to 24 additional saved sources. It prioritizes name hits and adds small-project sources or files named after identifiers in the active file. Excessive matches or conflicting unsaved siblings can prevent analysis. Calls still require a provider. |
| Go, Rust, Java, C# and C/C++ | [DefaultNavigationService] prefers a provider type hierarchy. If unavailable, it can pair one definition with distinct implementation locations, excluding the definition itself. The UI and MCP label these as implementations. |

File-scoped provider queries prefer document highlights for read and write
roles. If highlights are unavailable, JetaProg filters references to the
requested file. For local script queries, a file or open-tab scope restricts
the reverse lookup to those files. Binding can still consult their imports.
Project queries share the reverse tables.

- Python can resolve calls to static methods through an instance, and
  nested functions can capture an unshadowed method receiver. A direct
  `self.method()` call in a simple lambda has its own caller site. Nested
  lambdas, comprehensions and ambiguous assignments are skipped. The fallback
  recognizes simple `super(CurrentClass, self)` calls. A declared model field
  can have separate read and write occurrences.
- The Django fallback checks imports and a single direct model base. It can
  follow one [foreign key or one-to-one field](https://docs.djangoproject.com/en/5.2/ref/models/fields/#module-django.db.models.fields.related)
  to a named model. For the default manager, a
  [single-object query](https://docs.djangoproject.com/en/5.2/ref/models/querysets/#methods-that-do-not-return-querysets)
  such as `Account.objects.filter(active=True).first()` supplies a possible
  receiver. This says nothing about whether a row exists. A custom `objects`
  declaration, projected values or an unrecognized chain prevent inference.
  Serializer assignments, signal registration and URL arguments can supply
  references. They do not prove that the framework will call a handler.
- For web scripts, an unambiguous
  [star re-export](https://developer.mozilla.org/en-US/docs/Web/JavaScript/Reference/Statements/export)
  can forward a named import. Multiple star sources and default imports
  need explicit evidence. An inline arrow can capture a method's `this`.
  Direct class declarations in callback blocks have a separate scope.
  In JavaScript, an explicit `Ctor.prototype.method = function () {}`
  can associate the method with an earlier top-level constructor.
  A dynamic property name still needs a provider.
- Script hierarchies can follow a namespace-qualified base such as
  `lib.Base` through an explicit module import. A class implementing a
  TypeScript interface has an implementation edge in one direction and
  an interface edge in the other. Abstract method signatures participate in
  method lookup. Method usages include inferred overrides.
  An update expression counts as a write.
- With C# providers, a super lookup can check up to six same-name overloads
  per parent against implementation locations with a cooperative 500 ms
  timeout per parent. If none confirms the selected member, the existing
  signature and name matching rules apply. Without a
  definition provider, the chooser keeps multiple same-name C# declarations.
  A single-target lookup abstains when more than one candidate remains.
  C# spelling searches exclude the project's JavaScript and TypeScript files.
  The fallback accepts single-line generic return types containing spaces
  and named tuples. Common call expressions beginning with `return`, `await`
  and `new` no longer produce method declarations. Line-based extractors
  preserve UTF-16 offsets across CRLF line breaks.

### Literal member names and factory results

The fallback recognizes [Python `getattr`](https://docs.python.org/3/library/functions.html#getattr)
with two arguments and a simple receiver, and
[JavaScript bracket access](https://developer.mozilla.org/en-US/docs/Web/JavaScript/Reference/Operators/Property_accessors#bracket_notation)
with a literal string key. The same bracket rule applies to TypeScript.
The range points inside the quotes. For example, `item["load"]()` adds a
call site and `const callback = item["load"]` adds a read. Computed keys,
escaped names and a third argument to `getattr` receive no inferred link.

[ScriptResolver] follows `item = make()` to a single constructor returned
by a synchronous function. This includes simple JavaScript arrow functions.
It resolves the factory where the variable was declared. For local queries
it checks missing files along the same route through imports, re-exports
and base classes as a workspace query. A change to an intermediate factory
can invalidate a saved link even when both endpoint files are unchanged.

The fallback skips detected shadows of `getattr` and direct replacements
such as `item.load = replacement` in the same or an enclosing scope. A
JavaScript reassignment can suppress inference for that variable name
throughout the file. This can omit valid calls. Writes through aliases,
descriptors and runtime patches can still change the target.

### Aliases, mixins and callbacks

For a simple assignment such as `callback = item.load`, Go to Definition
on `callback()` goes to the variable. The assignment counts as a read of
`load`. Both directions of the call hierarchy attribute the invocation to
`load` at the location of `callback()`. Opening the hierarchy on that
invocation starts at `load`. This also works for literal member
reads, receiver aliases and imported callbacks. Alias walks stop after 32
steps. A JavaScript method stored in a variable can lose its `this` binding.
The graph identifies the function without predicting whether it runs
successfully.

Python inherited member lookup uses [C3 method resolution](https://docs.python.org/3/howto/mro.html)
for up to 64 classes. For `Both(Left, Right)`, if both inherit from `Base`
and only `Right` overrides `Base.load`, the call on `Both` resolves to
`Right.load`. The type graph retains both direct parents. Missing or
inconsistent base orders prevent inherited inference. A zero-argument
`super()` uses the enclosing class as the starting point. Further
subclassing can change the runtime order.

For a single [classmethod](https://docs.python.org/3/library/functions.html#classmethod)
returning `cls()`, a call on a subclass produces that subclass. The
fallback requires the first parameter to be named `cls`. A single
`@staticmethod` can return a named constructor. Stacked or unrecognized
decorators and async factories do not supply a result type.

### Exploring the graph

The [navigation controls] preserve multiple prepared roots and call-site
ranges. **Sites** opens the caller even when exploring outgoing calls.
[Impact] follows calls, type relationships or module dependencies breadth
first. It retains both paths through a diamond and avoids repeatedly
expanding a cycle. Type traversal keeps the original direction on each
branch. Limits are six levels, 32 expansion requests, 200 edges and a
cooperative four-second timeout. **Partial graph** flags an interrupted or
unresolved traversal. Even a completed traversal depends on provider coverage.
The MCP `call_hierarchy` tool defaults to one level. A depth of 2–6
selects the same traversal within the workspace. Each path retains the
approximate flag from earlier edges, including when a later edge comes
from a semantic provider.

## Measurements after the change

### Navigation and declaration checks after 4033d3ed

Keep idle discovery opt-in. The cached scan budget is three seconds per
workspace. The file lookup budget is 0.6 ms at p95 during idle indexing.
These are local acceptance goals. They are sensitive to machine load,
the files queried, JVM warm-up and the filesystem.

Use JDK 25 with the desktop registry, a fresh archive outside each source
tree, a 3 GiB heap for the first walk and 256 MiB with two JVM processors
on reopen. Time the session request through publication. Verify the archive
checksum and compare the ordered declaration digest on cold and warm walks.
The mixed workspace uses C# and TypeScript. The Python workspace uses
legacy Django. The public samples use the TypeScript and ESLint versions
[below](#cached-reopening-and-navigation). No builds or project application
code ran in the private workspaces.

| Workspace | Symbols | Cold seconds | Cached seconds | Cached peak RSS, MiB |
| --- | ---: | ---: | ---: | ---: |
| C# and TypeScript | 207,204 | 6.56 | 0.812 | 297 |
| Django | 51,926 | 5.82 | 0.273 | 222 |
| TypeScript | 138,928 | 14.30 | 1.081 | 324 |
| ESLint | 10,415 | 4.09 | 0.185 | 143 |

Cold times are single observations. Cached times and memory are medians
of three runs. All three cached walks reproduced the cold digest. Nine TypeScript inputs failed strict UTF-8 decoding in both runs.
The other workspaces had no read errors. Against the preceding build, cold
Python and JavaScript times fell from 6.01 and 4.30 seconds. TypeScript
rose from 13.75 seconds. The mixed project ran alongside other verification
work, so its cold time cannot establish an isolated change in throughput.

**Source checks.** Compare exact declaration positions independently of
the index. Python's AST matched 4,809 of 4,809 direct `self` call sites.
The TypeScript compiler parser matched 79 of 79 ESLint sites and 1,720
of 1,720 eligible TypeScript sites. Callback-local classes accounted for
two previously missing targets. Ten more sites in `compiler/checker.ts`
were outside the 1,000,000-byte limit. These samples cover direct calls to
uniquely named methods in the same class. They cannot establish accuracy
on arbitrary dynamic calls.

For C#, parse tracked source files with Roslyn, without evaluating the
solution. Compare identifier offsets and symbol kind, accounting for an
initial byte order mark. Restrict the comparison to files with a saved
declaration record. This excluded 1,789 type or method sites. The rows
below assign each method to the first applicable category.

| Method syntax | Eligible | Before | Updated |
| --- | ---: | ---: | ---: |
| Override | 1,294 | 1,258 | 1,291 |
| Extension | 965 | 952 | 965 |
| Generic | 362 | 336 | 359 |
| Other | 18,752 | 18,420 | 18,726 |
| Total | 21,373 | 20,966 | 21,341 |

All previously matched sites remained matched. Method entries outside
Roslyn's method declaration set fell from 6,054 to 1,564. This count
includes constructors and local functions, so it cannot be interpreted as
a false positive rate. The comparison measures declaration lookup. The
separate live server tests use generated projects for type binding, generic
calls, partial classes and references through configured module aliases.

**File requests during idle indexing.** Start three fresh 256 MiB JVMs per
build. In each, start the cached idle walk, then alternate 125 C# and 125
TypeScript file requests, waiting 3 ms between requests. The median of
the three p95 values was 1.693 ms on the baseline and 0.584 ms after the
changes. The updated p95 values were 0.579, 0.614 and 0.584 ms. The first
request took roughly 20 ms. One run exceeded the 0.6 ms goal, and earlier
development builds also showed substantial variation. These are service
timings, including scheduling, on one machine.

After the requests, simulate an on-battery signal, allow 500 ms to settle
and measure process CPU for three seconds. The updated processes used
0.26–0.39% of one core. File counts stayed constant until a project request
promoted the walk. All three walks reproduced the same declaration digest.
The machine was on AC power throughout.

**Editor response.** Run `./gradlew :app:desktop:scriptIndexBenchmark`.
The headless editor probe warms up for ten cycles, then runs four blocks
of 40 cycles with discovery off, on, on and off. Each cycle types a letter,
moves the caret and clicks the scrollbar. The enabled passes deliberately
allow a scan to compete with input. Times include test dispatch and the
wait for Compose to become idle. A sample run gave the following p95 values.

| Action | Off, first (ms) | On (ms) | On (ms) | Off, last (ms) |
| --- | ---: | ---: | ---: | ---: |
| Typing | 21.91 | 13.80 | 14.93 | 13.59 |
| Caret movement | 2.17 | 1.57 | 1.53 | 1.46 |
| Scrollbar | 3.80 | 2.90 | 2.71 | 2.61 |

The two controls differed enough to prevent a conclusion about regressions.
This test does not measure physical display latency or battery drain.

### Cached reopening and navigation

Compare `4cb91dc2` with the updated desktop service on an M4 Max using JDK 25.
Use the desktop extractor registry and a temporary project data directory.
Time `SessionIndex.prepare(null)` in a fresh JVM, including source reads and
content validation. Request one file every 50 ms during the walk. Measure a
cold walk per build with `-Xmx3g`, then alternate three cached runs per build
with `-Xmx256m -XX:ActiveProcessorCount=2`. The latter changes JVM sizing and
worker counts. It does not impose a physical CPU quota.

Each pair lists the baseline and updated result. Cached columns are medians.
Peak RSS includes the process and the verification of indexed declarations.
Cold times are single observations. Django and ESLint took longer to index
from scratch in this run.

| Workspace | Updated symbols | Cold (s) | Cached (s) | Cached CPU (s) | Cached peak RSS (MiB) |
| --- | ---: | ---: | ---: | ---: | ---: |
| C# and TypeScript | 212,243 | 7.35 → 6.87 | 2.389 → 0.860 | 3.15 → 1.80 | 338 → 304 |
| Django workspace | 51,926 | 6.13 → 6.46 | 0.289 → 0.264 | 0.65 → 0.62 | 242 → 223 |
| TypeScript v5.8.3 | 139,254 | 14.52 → 14.37 | 3.754 → 1.088 | 4.99 → 2.25 | 360 → 327 |
| ESLint v9.22.0 | 10,417 | 4.29 → 4.90 | 0.208 → 0.201 | 0.45 → 0.43 | 151 → 158 |

The updated archives passed ZIP checksum checks. Four TypeScript records
and one record in the mixed workspace exceeded the previous per-entry
limit. All five now fit. The TypeScript archive grew from 13.14 MB to
13.33 MB. The mixed archive shrank from 11.09 MB to 10.88 MB.

Use the `src`, `tests/cases` and `tests/lib` directories from
[TypeScript v5.8.3](https://github.com/microsoft/TypeScript/tree/v5.8.3)
and the [ESLint v9.22.0](https://github.com/eslint/eslint/tree/v9.22.0)
source tree. Nine TypeScript test inputs failed strict UTF-8 decoding in
both builds. The other three workspaces had no read failures. This run
used the complete three TypeScript directories, so compare the paired
results here separately from older measurements.

Comparing declaration digests found no lost symbols. TypeScript gained
108 abstract method declarations. As an independent check, parse the
TypeScript source directory and ESLint with the TypeScript compiler API.
Select direct `this.method()` calls with a unique, same-class instance
method, excluding nested functions and classes. Skip files with syntax
errors. In the TypeScript sample, matches rose from 1,711 to 1,718 of
1,720. Two calls in classes inside an anonymous callback stayed unresolved.
Both builds matched all 79 ESLint sites.

The Python check uses a separate syntax tree. Parse tracked source files
with Python's `ast.parse` and select single-line `self.method()` calls in
methods whose first argument is `self`. Require a unique, directly declared
method of that name in the same class and an ASCII member name. Compare
the file and declaration line returned by the script graph with that
declaration. This measures a narrow static pattern. The same examples
informed the changes, and runtime dispatch can differ.

The baseline matched 2,436 of 3,299 selected calls across a checkout
with 1,631 tracked Python files. The updated index matched all 3,299
on cold and cached walks. Static methods accounted for 853 additional
matches, nested functions for seven and lambdas for three. Separate
tests cover a declared model field, a decorated method, shadowing and
an explicit super call. No project code or Django startup was required.

The C# integration fixture uses Roslyn and .NET 10. It checks an extension
method on an interface and a generic overload on another part of a partial
class. The mixed workspace benchmark uses the local index. It does not
evaluate a solution or run the project's build.

**Foreground requests during indexing.** With the smaller heap, alternate
125 C# and 125 TypeScript file lookups, waiting 3 ms between requests.
Start each sequence as soon as the cached scan starts and finish the
sequence even if the scan completes. Take the median per-run percentile
across three fresh JVMs per version. For idle scans, wait another 100 ms
after the last lookup, then request the whole workspace.

| Scan | File lookup p95 (ms) | File lookup p99 (ms) |
| --- | ---: | ---: |
| Requested | 0.647 → 0.357 | 1.524 → 0.781 |
| Idle | 0.574 → 1.146 | 1.599 → 2.494 |

The idle run stopped publishing during sustained navigation. The updated
index had 219 files with symbols at the last lookup and still had 219
after 100 ms. Promotion completed all 212,243 declarations in every run.
The slower tail during idle work is a reason to keep the feature opt-in.
These service timings do not measure keystroke-to-paint latency.

### Mixed C# and TypeScript workspace

[WorkspaceSymbolCacheTest] checks a mixed archive, unsaved edits, empty
files, invalid UTF-8, same-length changes with a restored timestamp,
local lookups, oversized entries and malformed records.

```sh
./gradlew :editor:core:jvmTest :app:desktop:jvmTest --tests '*WorkspaceSymbolCacheTest'
```

A separate service benchmark compared `cf6caa8f` with this cache on an
M4 Max on AC. The private checkout contained 9,840 eligible C# files,
2,407 Go files, 845 SQL files, 1,188 scripts and one other source file.
Use the desktop extractor registry, a fresh JVM and temporary project
data for each cold walk. Reuse its archive in a fresh JVM for cached
walks. Time `SessionIndex.prepare(null)` and sample a small C# file
request every 50 ms until it completes. Run with `-Xmx3g` and again
with `-Xmx256m -XX:ActiveProcessorCount=2`. Keep other conditions the same
and alternate builds. Desktop tests ran during part of this comparison.

Each row gives the median of three runs per version, baseline → updated.
CPU time covers workspace preparation. Peak RSS covers the process,
including delayed writes on cold runs. Live heap was sampled after
requesting garbage collection. The last column measures total allocation
across JVM threads during the scan.

| Profile | Walk (s) | CPU (s) | Peak RSS (MiB) | Live heap (MiB) | Allocated (MiB) |
| --- | ---: | ---: | ---: | ---: | ---: |
| 3 GiB, empty | 7.69 → 6.04 | 17.26 → 15.46 | 740 → 742 | 81.1 → 83.3 | 5,989 → 1,384 |
| 3 GiB, cached | 4.64 → 1.93 | 7.88 → 3.91 | 720 → 558 | 79.6 → 68.6 | 5,887 → 340 |
| 256 MiB, cached | 4.84 → 2.02 | 7.06 → 3.18 | 385 → 330 | 79.7 → 68.7 | 5,903 → 342 |

The archive grew from 2.08 MB to 11.09 MB. All 1,187 existing script
payloads matched byte for byte. There were 13,092 new declaration records
and one oversized script marker. The unchanged reopen left the archive
untouched. Cold peak RSS rose slightly, and process CPU after the cold
walk through completion of the delayed save rose from 0.43 to 0.84 seconds.

All walks returned 212,243 symbols with zero failed reads. Separate
checks compared a digest of every symbol in sorted file order, including
names, kinds, paths, positions, containers and signatures. The digests
matched. For 100 unique C# declarations and 100 unique TypeScript
declarations, search results, definitions and file-scoped usages matched
the baseline. This checks equivalence. A regex extractor can still
misidentify a declaration or miss a reference.

In three cached 256 MiB runs per version, alternate 125 C# and 125
TypeScript file requests spaced 3 ms apart. Median per-run p95 fell
from 0.92 to 0.45 ms and p99 from 3.99 to 1.07 ms. The first C# request
during a scan rose from 12.7 to 17.9 ms. In a separate check before
any workspace walk, the first C# request took about 16 ms on both builds.
Simulated typing paused idle publication at 416 files. With no input
during a three-second pause, the process used 0.38–0.44% of one core.
Both profiles resumed, paused again on simulated battery and completed
the same walk on demand.

On the 19,682-file TypeScript fixture described below, all 19,669
script records matched. The updated archive also contained four
oversized markers. Cached medians in three alternating runs per
version changed from 2.84 to 2.92 seconds with 3 GiB and from 3.25
to 3.28 seconds with 256 MiB. The ranges overlapped. The large gains
on the mixed checkout depend on its share of newly cached languages.

### Script navigation checks

Run these commands from the repository root with JDK 25.

```sh
./gradlew :app:desktop:jvmTest --tests '*DynamicScriptTest' --tests '*ScriptInferenceTest' --tests '*NavigationLinksTest'
./gradlew :app:desktop:scriptIndexBenchmark
```

[DynamicScriptTest] checks source positions and call and usage counts after
a syntax record round trip. In a separate comparison, create four files
per language. Define `Base.load`, inherit it in `Child`, return a new
`Child` from `make`, then assign `item = make()` in the client. Query one
ordinary call, one literal lookup followed by a call and one literal read.
With providers inactive, the navigation service loaded just those four
files for the definition and file-scoped usages. The project query found
four locations including the declaration, with two call sites. Reopening
reused all three definition links in each language. Adding `callback()`
as a final line produced a third call site and kept the four usage
locations of `load`. After reopening, the callback invocation still
selected `load` for call hierarchy and `callback` for Go to Definition.

TypeScript 6.0.3 via typescript-language-server 6.1.0
agreed on all locations for JavaScript and TypeScript. Pyright 1.1.414
returned the declaration and ordinary call. It returned no definition
for either string. Running the Python fixture confirmed that the bound
method from `getattr` referred to `Base.load`. This small comparison
covers one pattern. Provider results retain priority in the IDE.

[ScriptIndexBenchmark] runs separately from the default tests. Its JVM uses
a 256 MiB heap and two reported processors. It generates 1,000 Python and
1,000 JavaScript files, verifies 8,000 declarations and checks the archive
entry count. Each run times a requested scan with an empty archive path,
then three scans with fresh indexes in the same process. It also checks
2,000 direct and 2,000 literal lookups per pass. The query times include
symbol retrieval and assertions. Scan times exclude queries and delayed
writes. The `SCRIPT_INDEX` output includes battery status and process CPU
time. Run the same command on AC and battery when comparing devices.

The comparison used an M4 Max on AC and three fresh JVMs per version.
Each column includes three empty scans and nine cached scans. The
baseline at `f89f713b` ran the same checks.

| Measurement | Previous median | Updated median |
| --- | ---: | ---: |
| Empty scan | 1.27 s | 1.21 s |
| Empty scan CPU | 1,465 ms | 1,369 ms |
| Cached scan | 77.7 ms | 69.3 ms |
| Cached scan CPU | 159 ms | 142 ms |
| Archive size | 1.067 MB | 1.070 MB |
| 2,000 direct lookups after cached scan | 4.27 ms | 3.45 ms |
| 2,000 literal lookups after cached scan | 3.74 ms | 3.26 ms |

Cold CPU time fell by 6.6% in this fixture. Cached times overlapped at
65.8–96.4 ms before and 65.5–76.7 ms after. CPU time does not measure
energy consumption.

### Incremental graph checks

[ScriptInferenceTest] verifies callback call sites, lexical definitions,
diamond inheritance, decorated factories, uncertain targets and invalidation
after a previously missing file appears. In a separate fixture Pyright
agreed on all five Python lookups through the diamond. The TypeScript
language server agreed on a bracket read and a direct read through an
alias in both JavaScript and TypeScript. Python and Node executed the
fixtures and confirmed the selected methods.

A separate check compared the current snapshot with a fresh parse after
180 changes per language in Python, JavaScript and TypeScript. Switch
between two base classes through an imported factory, rename methods,
edit and discard a callback alias, remove and restore the factory and
its dependency. Reload saved links every 30 changes. Definitions,
callers, callees, direct parents, implementations and reverse imports
matched on all 540 changes. The original snapshot kept its answers.

To isolate snapshot cost, publish 19,999 unchanged empty scripts and
alternate two pre-parsed versions of one more file. After 50 warmups,
measure 500 live publications, each followed by a snapshot and a local
definition lookup. Check the original snapshot on each pass. On the
256 MiB profile the p95 time fell from 690 to 8 microseconds.
Thread allocations per iteration fell from 2,398,689 to 1,239 bytes.
This excludes parsing, disk access, project-wide queries and UI work.

### TypeScript corpus and editor checks

The [TypeScript v5.8.3](https://github.com/microsoft/TypeScript/tree/v5.8.3)
corpus described under “Memory and responsiveness” returned 19,682 files
and 138,760 declarations on all 16 walks. The new archive held 19,669
entries in 13.17 MB. Comparing the decompressed records found 3,536 new
alias mappings. All earlier fields matched byte for byte.

Alternate the baseline and updated builds in fresh JVMs on AC. The table
gives medians per version over two cold walks with 3 GiB and three
cached walks at each heap size. Desktop verification ran concurrently. Heap usage was sampled
after requesting garbage collection. RSS is the process high-water mark.

| Profile | Walk (s) | CPU (s) | Live heap (MiB) | Peak RSS (MiB) |
| --- | ---: | ---: | ---: | ---: |
| 3 GiB, empty | 14.77 → 14.39 | 39.48 → 38.61 | 85.6 → 84.7 | 659.9 → 659.6 |
| 3 GiB, cached | 3.03 → 3.03 | 7.36 → 7.24 | 86.4 → 85.6 | 548.0 → 556.9 |
| 256 MiB, cached | 3.33 → 3.32 | 4.91 → 4.88 | 86.2 → 85.3 | 329.4 → 331.5 |

Only one updated cached walk finished under three seconds. Retained
heap fell slightly while peak RSS rose on cached walks. Single-file
requests sampled every 50 ms during the updated cached walks had p95
times of 0.47–0.91 ms. Some p99 values exceeded 10 ms.

With simulated battery and busy states, [SessionIndex] stayed unstarted
on battery, started on AC and paused at 416 files during editing. Over
three seconds without input the paused process used 0.39% of one core
on the smaller profile and 0.38% on the larger one. For 250 foreground
file requests spaced 3 ms apart, p95 was 0.42 ms and 0.30 ms respectively.
The same walk resumed, paused again on simulated battery and completed
on demand with all declarations. These checks bypass the system power probe.

Six fresh 256 MiB headless Compose processes compared a paused walk
with an unstarted index in the order on, off, off, on, on, off. After
180 warmup edits in a 250-line editor and a 200 ms settling interval,
insert one character at a time and wait for Compose to become idle.
Median per-run p95 for the first 250 edits was 6.68 ms unstarted and
6.29 ms paused. For the next 750 edits it was 6.08 ms and 5.69 ms.
Publication stayed paused throughout. The sample showed no typing slowdown.
It excludes the first 200 ms, physical display latency and battery drain.

### Scheduling and link reuse

With the previous version 3 archive on the TypeScript corpus and 3 GiB
setup described below, one cold walk took 14.06 s. Three fresh processes with the resulting 13.20 MB syntax
archive finished in 2.88, 2.85 and 2.85 s. All four walks returned the same
19,682 files and 138,760 declarations. Timing covers workspace preparation,
excluding delayed saves, graph queries, UI startup and language servers.
A single cached run with 256 MiB and two JVM processors took 3.41 s while
other checks ran. With that corpus resident, a two-file fixture verified
symbol search, subtype, override, parent, reverse import and both call sites.

The 2,000-file fixture described under “Small project and idle pacing”
compares `de277491` with the updated scheduler. Each cell gives the
median in milliseconds before → after. The tests used AC policy and
excluded power detection. Cached requested times changed by less than
1 ms. The added pacing cost 102–116 ms on the cached idle walks.

| Language | Requested, empty | Requested, cached | Idle, empty | Idle, cached |
| --- | ---: | ---: | ---: | ---: |
| JavaScript | 549 → 520 | 52.8 → 52.1 | 1,905 → 2,042 | 772 → 888 |
| Python | 448 → 419 | 45.3 → 45.5 | 1,687 → 1,789 | 761 → 862 |

**Foreground checks.** In three headless Compose runs with a 256 MiB
heap and two JVM processors, insert one character at a time in a 250-line
editor and wait for Compose to become idle. Warm up with 180 edits.
Measure 250 edits before indexing, start a speculative scan, set the busy
flag and allow 200 ms to settle. Verify that publication remains paused
through another 250 edits. Finally request the project while still busy
and time 100 edits. Median per-run percentiles follow.

| Phase | p50 (ms) | p95 (ms) | p99 (ms) |
| --- | ---: | ---: | ---: |
| Before scan | 4.27 | 5.10 | 6.59 |
| Idle walk paused | 4.00 | 5.32 | 8.48 |
| Promoted walk | 3.89 | 4.88 | 7.65 |

Paused p95 rose 4.4% and p99 rose 28.6%. Fixed phase order and a small
number of slow samples limit the comparison. A separate four-second
sample of the service process with simulated busy state and no editor
used 0.95% of one core. This measures a paused walk. It cannot establish
a CPU ceiling while typing or during an active scan.

A follow-up used separate processes with the same warmup, edit counts
and delays. Run in the order on, off, off, on, on, off. In the on runs,
start the walk and pause it for the whole measurement. In the off runs,
leave the index unstarted. Compare the same phase across processes.

| Edits after settling | Off p50 / p95 / p99 (ms) | Paused p50 / p95 / p99 (ms) |
| --- | ---: | ---: |
| First 250 | 3.89 / 4.93 / 6.90 | 3.96 / 4.90 / 6.79 |
| Next 750 | 3.59 / 4.33 / 5.62 | 3.62 / 4.31 / 5.40 |

The p99 increase did not repeat in this comparison. The first 200 ms
after typing starts and physical display latency still need measurement.

**Link checks.** In a fixture with 200 independent TypeScript imports,
all 200 saved call targets were reused after rebuilding the script index
and reopening the link archive. Renaming one target without changing its
length left 199 hits and one unresolved call. The archive used 425 kB.
In that process, reading it took 15 ms and querying the 200 targets took
0.56 ms. Include loading cost when evaluating the first query. Ten Git
branch switches alternated full rescans and directory events in a temporary
repository with 128 modules. Each switch verified the active definition,
reverse import, symbol count and removal of the old path. A separate
42-file test completed 120 edit, save, discard and deletion cycles with
four rescans.

### Memory and responsiveness

Each cell compares `282e55e6` → compact cache on the same
[TypeScript v5.8.3](https://github.com/microsoft/TypeScript/tree/v5.8.3) checkout
(`src`, `tests/cases`, `tests/lib`). Every walk returned **19,682 files
and 138,760 declarations**. An empty cache means no application archive.
A reopened project uses the archive from its corresponding empty run.

| Heap and cache | Peak process RSS (MiB) | Walk (s) | Process CPU (s) |
| --- | ---: | ---: | ---: |
| 3 GiB, empty | 772.6 → 613.6 | 14.50 → 14.99 | 39.16 → 41.33 |
| 3 GiB, reopened | 860.2 → 530.1 | 6.02 → 2.86 | 14.43 → 6.99 |
| 256 MiB, empty | 374.2 → 362.6 | 27.16 → 27.22 | 29.41 → 29.17 |
| 256 MiB, reopened | 380.9 → 343.8 | 8.36 → 3.39 | 10.64 → 4.94 |

The service harness ran in separate JDK 25 processes on an Apple M4 Max.
Use `-Xmx3g` for the larger profile and `-Xmx256m -XX:ActiveProcessorCount=2`
for the smaller one. The processor flag changes JVM sizing and indexing
parallelism. It does not impose a physical CPU quota. Time
`SessionIndex.prepare(null)` and sample a single-file request every 50 ms
until completion or 500 samples. Keep the process alive for four more
seconds so peak RSS includes the delayed archive write. Results use
one run per cell for 256 MiB and the median of three for 3 GiB.
Other checks ran concurrently, so small wall-time changes are inconclusive.

Separate runs with a 1 GiB heap used `jcmd GC.class_histogram` just after
the walk. Total live objects occupied 139.9 → 83.0 MiB on the empty run
and 161.0 → 78.7 MiB on reopen. These figures exclude native memory.
The ZIP shrank from 15.03 to 13.20 MB and held 19,669 records, up from
19,565. Comparing every stored record to a fresh parse found zero
differences across 130,198 declarations, 452,041 uses and 19,997 imports.
An additional two-processor stress run completed both walks with a
128 MiB heap. G1 reported evacuation failures at that limit. The record
contents matched across all five archives produced by the new code.
The isolated service excludes the IDE, build tools and language servers.

**File response time.** On the 256 MiB profile, alternate three cached runs
per version. Request 500 distinct small TypeScript files per run, waiting
3 ms between requests. Median per-run p50 / p95 / p99 values were
0.213 / 0.393 / 0.681 ms before and 0.211 / 0.412 / 0.687 ms after.
The median first request took 29.55 ms before and 6.09 ms after.
The same 500-request check with 3 GiB gave a median p99 of 0.620 ms
before and 0.518 ms after. First requests took 27.95 and 19.10 ms
respectively. Sampling every 50 ms during the shorter reopened walk
gave just 50 to 53 samples, making the slowest request the p99.

With the full corpus resident in the 256 MiB process, a two-file fixture
also verified symbol search, subtype, override, parent, reverse import
and both call sites in each direction.

**Editor response time.** A headless Compose test used the smaller profile.
After 24 warmup edits, each phase inserted 100 characters one at a time
into a 250-line editor. The table shows median per-run percentiles across
three processes, from input until Compose reported idle.

| Phase | Before p50 / p95 / p99 (ms) | Compact cache p50 / p95 / p99 (ms) |
| --- | ---: | ---: |
| Before indexing | 3.78 / 6.64 / 9.82 | 3.98 / 7.00 / 10.68 |
| Idle walk paused for typing | 4.93 / 7.40 / 12.54 | 5.18 / 7.02 / 8.65 |
| Project request during typing | 4.46 / 5.40 / 8.05 | 4.62 / 5.50 / 8.84 |
| Requested walk, busy flag cleared | 4.29 / 5.12 / 6.45 | 4.50 / 5.28 / 7.64 |
| After cancellation | 4.04 / 4.82 / 6.24 | 4.20 / 5.10 / 6.65 |

The test set the busy flag and checked that the symbol count stayed fixed
while the idle walk was paused. The project query resumed the same walk.
In a separate empty-cache idle run, the 80% heap check paused publication
at file 19,520. After two seconds of pressure the harness requested the
project and verified full coverage. A cached idle walk finished unaided in
9.50 s. The input measurements vary, including increases during requested
walks. Keep idle indexing opt-in until testing physical keystroke-to-paint
latency on lower-powered machines.

### Project scans

These earlier single service runs used an Apple M4 Max with JDK 25 and a 3 GiB
heap. The real corpus used `src/` and `tests/` excluding baselines from
[TypeScript v5.8.3](https://github.com/microsoft/TypeScript/tree/v5.8.3).
All three scans indexed **19,682 files and 138,760 declarations**. The mixed
fixture contained 100,000 small Python, JavaScript and TypeScript files in
1,000 directories, each with a comment and one function. Source complexity
differs substantially between the two corpora.

| Corpus and cache | Wall time | Process CPU | Peak RSS | Archive | File preparation p50 / p95 / p99 |
| --- | ---: | ---: | ---: | ---: | ---: |
| TypeScript, empty at `d6fc2744` | 30.74 s | 32.14 s | 627 MiB | 5.52 MB | 0.200 / 0.329 / 0.507 ms |
| TypeScript, empty at `282e55e6` | 14.60 s | 37.94 s | 774 MiB | 15.03 MB | 0.243 / 0.367 / 1.573 ms |
| TypeScript, reopened at `282e55e6` | 5.75 s | 13.77 s | 867 MiB | 15.03 MB | 0.252 / 0.378 / 0.867 ms |
| Mixed, empty at `282e55e6` | 5.88 s | 23.14 s | 614 MiB | 15.55 MB | 0.212 / 0.296 / 2.193 ms |

Time a requested workspace walk and sample `prepare(path)` every 50 ms for
up to 500 TypeScript files of 100 to 2,500 bytes. Sample counts in table
order were 500, 265, 105 and 106. Wall and CPU time exclude the deferred
write. Peak process RSS includes it. The new cold TypeScript run overlapped
other checks. The observed 52.5% drop in wall time came with 18% more CPU
time and a higher p99. Repeat on the target hardware before setting budgets.

### Small project and idle pacing

Use a 1 GiB heap and a warm filesystem. Generate 2,000 files of ten functions
each as described in the baseline below. Create a fresh memory index per
trial. Check ten symbols from one file during the scan and 20,000 overall.
Rename that file's functions on disk, notify the session and verify all ten
updated names. For a cached scan, retain the archive from a completed walk.
For idle scans, call `warm` with no simulated user activity. Times exclude
the initial delay and deferred cache write.

| Language and cache | Requested scan at `d6fc2744` | Requested scan at `282e55e6` | File during requested scan | Idle scan at `282e55e6` | File during idle scan |
| --- | ---: | ---: | ---: | ---: | ---: |
| JavaScript, empty | 1,699 ms | 563 ms | 0.89 ms | 1,932 ms | 0.77 ms |
| JavaScript, cached | 73 ms | 53 ms | 0.32 ms | 816 ms | 0.86 ms |
| Python, empty | 1,313 ms | 442 ms | 0.67 ms | 1,657 ms | 0.60 ms |
| Python, cached | 76 ms | 50 ms | 0.20 ms | 811 ms | 0.45 ms |

Medians use three trials per cell, two for uncached idle scans. The first
requested trial per language and cache state was a warmup. The first uncached
file took 217 ms for JavaScript and 81 ms for Python, including native grammar
startup. Archives were about 1.14 MB each. Cached idle scans took longer
than the prior 717 ms and 713 ms respectively.

Repeating the fixture with the compact cache produced archives of about
0.91 MB each. Requested walks took 646 ms empty and 52 ms cached for
JavaScript, 455 ms empty and 48 ms cached for Python. Cached idle walks
took 701 ms and 691 ms respectively. The desktop suite ran concurrently.

### Editor and navigation checks

At `282e55e6`, a headless Compose test typed into a 250-line editor.
After 24 warmup edits, each phase measured 100 single-character inputs
through `waitForIdle` while
the TypeScript scan ran separately. Median / p95 / p99 in milliseconds were
4.06 / 7.35 / 10.75 before scanning, 5.54 / 8.16 / 10.06 during the requested
scan, 5.03 / 6.26 / 11.99 with the foreground-busy flag set and
4.48 / 5.51 / 5.96 after cancellation. This short run cannot establish
physical keystroke-to-paint latency, low-memory performance or battery use.

Of 39 scripted definition probes, the TypeScript server and Pyright gave
38 unique project answers. An untyped JavaScript receiver had no answer.
The local fallback initially agreed on 31 and abstained on seven. After
fixes, file, line and column matched for 12 JavaScript, 13 TypeScript and
13 Python probes. These cases informed the fixes. They measure agreement
on the development fixtures only.

A separate fixture queried references for five declarations per language,
including imports, two calls through an alias, a function passed as a value,
a shadowed parameter and an unrelated same-name export. Including declarations,
the local results matched all 22 JavaScript and 22 TypeScript locations.
They included all 18 Python locations plus four for the alias in
`from main import price as cost`. Pyright reported those four separately
when queried at `cost` and resolved its definition to `price`. The fallback
groups the alias with its source. These probes cannot establish recall on
larger projects or identify every runtime call target.

### Regression checks

Run the focused checks from the repository root with JDK 25.

```sh
./gradlew :app:desktop:jvmTest --tests '*SessionIndexTest' --tests '*ScriptIndexTest' \
  --tests '*SessionFeaturesTest' --tests '*SuperDeclarationsTest' \
  --tests '*NavigationLinksTest' --tests '*DynamicScriptTest' \
  --tests '*KotlinIndexNavigationServiceTest' --tests '*HierarchyNavigationTest'
./gradlew :core:platform:jvmTest --tests '*SystemPowerTest'
./gradlew :plugins:bundled:kotlin:jvmTest --tests '*KotlinSemanticAnalyzerTest'
./gradlew :app:desktop:uiTest --tests '*HierarchyNavigationUiTest'
```

The JVM checks cover blocking scans, late publications, cache integrity,
binding, provider ranges and Kotlin overrides. The UI tests cover keyboard
and mouse selection, call sites and impact exploration. With the
corresponding servers installed, `:app:desktop:frontendServerTest`,
`:app:desktop:pluginServerTest` and `:app:desktop:mcpSemanticTest` also
exercise TypeScript, Pyright and clangd. A separate live gopls check
verified an interface implementation and call site. Java, C# and Rust
provider behavior still needs live verification.

A separate local stress run changed 42 files across seven extensions over
120 rounds, including deletes, discards and four rescans. After each round
the test compared resident declarations with a fresh parse and checked
incoming and outgoing call counts. No mismatches occurred. A marker from an
unsaved editor buffer was absent from every decompressed cache entry.
Ten branch switches in a 128-file fixture also passed, alternating full
rescans and directory move notifications. Checks covered stale paths,
replacement symbols and dependents.

## Baseline at `d63a97f4`

The following experiments predate the changes above. The later design
sections describe the intended model and the remaining work.

| Request | Baseline behavior | Consequence |
| --- | --- | --- |
| File structure and workspace symbols | [SessionIndex] prepares individual files until the first project request starts a shared walk. The walk holds the session mutex across scanning. | A file request can wait for unrelated files. Cancelling one search leaves the session's scan running. |
| File and text search | [ProjectSearchIndex] caches eligible file lists when watcher coverage permits. [ProjectTextSearcher] still walks the tree. [ProjectTextIndex] uses a 32 MiB default budget for per-file trigram filters. | Filters can rule out a literal match. A possible hit still needs verification. Regex and short queries bypass the filter. |
| Definitions and usages | [ProjectSession] connects providers, Kotlin analysis and [generic navigation]. Generic definitions rank names by proximity. Fallback usages read whole words in the source and eligible files, capped at 500 hits. | A name match can cross scopes or languages. A comment can appear as an unknown usage. The generic path does not use the text filter. |
| Saved edits and tree changes | The watcher invalidates search data on receipt. Individual changes update resident symbols. A lost-event rescan waits for a 400 ms quiet period. [Manual refresh] clears search caches and refreshes resident symbol scopes. | Preserve individual edits during a burst. Debouncing every event together could lose updates. |
| Hierarchy | [DefaultNavigationService] asks providers for one level and takes the first prepared root. It converts callers and callees to targets, discarding call-site ranges. [SuperDeclarations] compares parent outlines and member names. | The UI can explore neighbors, but cannot distinguish two call sites on the same edge. An outline match can leave overloads ambiguous. |

### How much does a file lookup wait?

A temporary Kotlin harness used JDK 25 on an Apple M4 Max with a 1 GiB JVM heap.
It generated 20 directories of 100 JavaScript files, each with ten distinct
one-line exported functions. It alternated the two paths below for eight pairs
in one process, discarded the first pair and took the median of seven trials
per path. Files were on local storage with a warm filesystem cache.

| Path | Time to retrieve ten symbols from one file | Time to index 20,000 symbols |
| --- | ---: | ---: |
| Shared `SessionIndex.prepare(path)` | 50.82 ms | 50.86 ms |
| Separate single-file extractor and in-memory index | 0.28 ms | 48.63 ms |

To repeat the comparison, clear the symbol store and create a fresh session per
trial. Start `prepare(null)` and signal from its scan callback just before
`WorkspaceSymbolIndexService.indexWorkspace`. On that signal, time preparation
and `getFileSymbols` for the first file. In the second variant call
`indexFile` on an independent service for that file while the same walk runs.
Check the ten names and the workspace count. Both walks read 2,000 files.
The second path reads one file twice and omits the cost of merging revisions.
The small difference in total scan time is inconclusive.

Across the 14 measured trials, `changed(path)` reread one file in a median
0.15 ms. A search for the absent literal `missingNeedle` with a fresh text
index took 57.34 ms and 2,000 content reads. Repeating it took 11.31 ms and
zero content reads. **Both searches listed 21 directories.** Measure traversal
before investing in a larger filter. These are service timings. UI frame time,
power, cold disks, large repositories and remote filesystems remain unmeasured.

### Where precision breaks down

In `a.js` and `b.js`, declare `export function run() {}`. In `main.js` write
the following four lines.

```js
import { run } from './b.js'
run()
// run
const label = 'run'
```

With no language provider, the generic lookup on line 2 jumped to `a.js`.
It returned six whole-word hits, including both declarations, the comment
and the string. Only the import, the call and the declaration in `b.js`
belong to this binding. A result list of possible text matches is useful.
Using it as a graph would invent relationships.

A second probe compared the registered [symbol extractors] with an isolated
[Tree-sitter] parse using Python bindings 0.27.0 and JavaScript and Python
grammars 0.25.0.

| Fixture | Baseline generic extraction | Syntax tree with declaration rules |
| --- | --- | --- |
| Python class `Store`, method `load` and async function `fetch_data` | No registered Python extractor. Other Python files also fail the generic usage-file filter. | All three declarations identified |
| JavaScript `export default class Store` with `load()`, `const save = (x) => x`, `const twice = value => value * 2`, async `fetchData` and a line `function ghost() {}` inside a block comment | Missed the class and method, emitted `save` twice, classified `twice` as a variable and included `ghost` | All five declarations identified once, excluding the comment |

The parser experiment classified a variable initialized with an arrow as a
function. These small fixtures test extraction only. JetaProg's
[Tree-sitter module] has interfaces and lexer adapters. Shipping grammars
requires a desktop binding, packaging checks and a fallback on unsupported hosts.

### What three language servers returned

These direct Language Server Protocol (LSP) probes used temporary workspaces
outside the IDE. For JavaScript and Python, open both modules and the importer,
add a function `twice` that calls `run` twice and a subclass that replaces
`Base.load`. Use `from b import run` for Python and enable `allowJs` and
`checkJs` in `jsconfig.json` for JavaScript. For C++ use a single file with
`run`, `twice`, a virtual `Base::load` and `Child::load` marked `override`.

| Provider tested | Definitions and incoming calls | Type hierarchy and implementation |
| --- | --- | --- |
| Pyright 1.1.414 | Resolved `b.py`. One module call and two ranges in `twice`. | Neither capability advertised |
| typescript-language-server 6.1.0 with TypeScript 6.0.3 | Resolved `b.js`. One module call and two ranges in `twice`. | No type hierarchy advertised. Implementation lookup returned **both** base and child methods. |
| Apple clangd 21.0.0 | Resolved `run`. Two ranges in `twice`. | Returned `Child` as a subtype and only `Child::load` as the implementation of the base method. |

Both scripting-language servers returned five references with declarations
included, excluding the unrelated module, comment and string. Negotiate each
capability for the document's current owner. These results cover the versions
and inputs above. An implementation response alone cannot establish an override.

## Proposed background work

1. **Keep the current file available.** Serve a versioned editor overlay over
   the last published disk snapshot. Resolve a missing active file immediately.
   Share concurrent requests for the same file revision. On save, retain the
   overlay until the matching disk result arrives. On discard, reveal the
   current disk version. Never persist unsaved text.
2. **Limit speculative work.** Start with one background worker per active
   workspace and a shared process limit. Prioritize visible files, requested
   scopes, changed dependencies and then idle discovery. Keep unopened projects
   lazy. Pause speculative work during typing, builds or sustained heap pressure.
   Yield between files, check cancellation during long parses and age waiting
   jobs to prevent starvation. Keep the existing [idle release] behavior.
   Do not launch every language server to warm the cache.
3. **Publish small changes.** Perform I/O, parsing and fuzzy scoring outside
   shared locks. Atomically replace one file's declarations, occurrences and
   reverse links only if its revision and workspace generation still match.
   Coalesce updates per path. Record deletions immediately so a late worker
   cannot restore them. On watcher overflow, reconcile a new inventory against
   the previous one and replay intervening changes before switching generations.
   Mark incomplete coverage explicitly. Never infer deletion from a failed read.
4. **Reuse work carefully.** On an eligible disk read, consider producing both
   syntax facts and the existing literal filter. Benchmark the extra hashing
   against delayed construction. Share directory listings only where traversal
   rules and watcher coverage agree. Keep the 1,000,000-byte generic symbol
   limit separate from the 2 MiB text limit. Bypass stale or missing filters,
   include live documents for navigation and preserve full verification for
   edits. An alias can refer to a name that never appears in the importing file.
5. **Add persistence only after measuring reopen cost.** Start with replaceable
   per-file records in a bounded project-local cache. Key syntax by content,
   language, grammar, extractor and schema versions. Bind module identity to
   the owning root and path. Validate changed or untrusted metadata before
   excluding a file. Key semantic answers separately by build target,
   dependency versions, resolver settings and provider version. Discard corrupt
   records and evict cold entries by byte cost.

The [clangd index] demonstrates layering open-file and background data.
[Stack graphs](https://arxiv.org/abs/2211.01224) show how to isolate file
extraction and resolve names across files later. Use [dependency tracking]
to limit propagation. For example, changing a private body refreshes its calls.
If an inferred export type changes, recheck importers too. Adding a new module
can satisfy a previous failed lookup, so track missing imports and resolution
search paths. Invalidate the affected project conservatively whenever the
dependency set is unknown.

### Which data to build first

| Workload | Build on the first eligible read | Defer until there is demand |
| --- | --- | --- |
| **Go to File** | Canonical file ID, display path, basename and scope membership | Match scoring on the latest immutable inventory |
| **Go to Symbol** | Declaration name, kind, owner, range and file ID. Keep original spelling alongside a folded search key. | If profiling shows long fuzzy scans, shortlist candidates with a prefix index only for queries it can cover. Preserve camel-hump matches and compare ranking with exhaustive search. |
| **Find in Files** | Reuse the bounded literal filters for saved text | Consider a trigram-to-file posting list only if repeated scans dominate and the added memory pays off. Verify every candidate against the requested text. |
| **Find Usages** | Record identifier locations by lexical scope, including imports and aliases, during syntax extraction | Follow aliases and resolve candidates in the owning project. Ask the provider for references even when the local index is incomplete. |

Use dense file IDs and per-file arrays of offsets for the first prototype.
Keep full syntax trees only for recently edited files. Compare one combined
parse against lazy extraction by measuring bytes retained per file and CPU
time per changed byte. A worker count alone cannot bound CPU usage. Adapt the
interval between batches to measured foreground latency and stop scheduling
when the queue drains.

## Proposed usage and hierarchy graph

Store occurrences and **direct** relationships. Generate reverse views from
the same records. The following example shows how three different questions
about `load` would be answered.

```text
Occurrence in refresh    ──references──▶ Base.load
refresh                   ──calls───────▶ Base.load   [two source ranges]
Child                     ──extends─────▶ Base
Child.load                ──overrides───▶ Base.load
```

Here the receiver is statically typed as `Base`. A call may dispatch to
`Child.load`. Show that as a possible runtime target when supported by receiver
analysis. Counting every override as another direct call inflates caller counts.

| User question | Query | Evidence required |
| --- | --- | --- |
| Where is this used? | Reverse references grouped by file and range, with separate declaration, import, read, write and call roles | Bound identifier or provider reference. Preserve unknown roles. |
| Who calls it and what does it call? | Reverse or forward call edges grouped by caller and callee, retaining all sites | Call expression with a resolved target or provider call hierarchy. Passing a function as an argument is a reference. |
| What extends or implements this type? | Reverse `extends` and `implements` edges. Traverse forward for parents. | Resolved base or contract, with structural conformance identified separately |
| Which member overrides this one? | Reverse `overrides` edges. Traverse forward for super declarations. | Related owners and language-specific member resolution. Exclude self-results, overloads and hiding. |
| Which modules depend on this export? | Reverse imports and re-exports, following aliases | Resolved module identity in the active environment |

**Identity and lifetime.** Prefer a compiler or indexer symbol ID within its
project, language and build configuration. Otherwise use module, owner chain,
kind, name and signature where unambiguous. Scope locals to a file revision
and lexical declaration. An LSP location alone is a revision-bound anchor.
Keep source ranges separate from stable IDs and convert parser byte offsets
and negotiated LSP character units to editor coordinates. Test non-ASCII and
CRLF edits. Connect languages only through verified shared identities such as
a JVM declaration visible from Java and Kotlin.

**Provider contract.** Carry origin, revision, scope, coverage and resolution
status on results. Separate resolved edges, possible targets and text hits.
An empty successful query differs from unsupported, timed out, stale or
truncated results. Today an empty provider reference list can lead to textual
fallback. Keep that fallback visibly separate. Never use speculative edges
to authorize a rename.

**Expansion.** Preserve all roots from [LSP call hierarchy] and [type hierarchy]
and let the user choose ambiguous roots. Retain the provider's opaque item
data in memory for the session and all `fromRanges` in the caller's document.
Expand one hop at a time through the existing [navigation controls] and MCP
queries. Page large results. Detect cycles on the current path so a recursive
call terminates and a diamond can still show both parents. Invalidate cached
neighbors when either endpoint or its resolution dependencies change.
[SCIP] is a useful interchange format for occurrences and implementation
relationships. Keep call sites and dispatch evidence separately.

**Updates.** Store each edge with its source file, source revision, relation,
target ID and evidence ranges. Index edge IDs by both endpoints and by owning
file. Replace the owner's edge set in one transaction. If a target disappears,
mark incoming references unresolved and queue their owners for rebinding.
Retain an unresolved occurrence so that creating the missing module can repair
it. Avoid precomputing every transitive caller or descendant on each save.

### Language-specific resolution

| Language | Resolution and cache inputs | Cases to test |
| --- | --- | --- |
| Python | Reuse [Pyright import resolution] with the selected interpreter, environment, ordered paths, package roots and stubs. Resolve members through the receiver's [method resolution order]. | Alias and relative imports, `.pyi` versus runtime source, decorators, diamond inheritance, `super()`, dynamic attributes and monkey patches |
| JavaScript and TypeScript | Use the project language service for [module resolution], package exports, path aliases, JSX and inferred types. Keep [structural compatibility] distinct from explicit inheritance. | CommonJS and ES modules, barrel re-exports, destructuring, prototypes, callbacks, mixins, computed keys and shadowed names |
| Java and Kotlin | Resolve against the source set and classpath. Apply [Java overriding rules] and [Kotlin member rules] with generic substitution. The embedded Kotlin server currently returns empty hierarchies. | Overloads, static hiding, extensions, multiple interfaces, Java callers of Kotlin declarations |
| C# | Use the target framework and compiler's [override semantics]. | `new` hiding, explicit interface members, partial classes and different build targets |
| C and C++ | Use clangd with the translation unit's compile command. Retain configuration-specific results. | Macros, templates, virtual dispatch, function pointers and headers compiled with different defines |
| Go and Rust | Model [Go interface satisfaction] and [Rust trait implementations] separately from inheritance. Include build tags or crate features. | Pointer receivers, embedding, blanket implementations and default trait methods |

[PyCG](https://arxiv.org/abs/2103.00587) motivates tracking assignments for
higher-order Python calls. [JARVIS](https://arxiv.org/abs/2305.05949) explores
starting analysis from a requested function. A [comparison of JavaScript call
graphs](https://arxiv.org/abs/2405.07206) found differing coverage across tools.
Use these results to select test cases. Their accuracy figures do not predict
JetaProg's accuracy.

## Rollout and acceptance tests

1. Compare the current session with the isolated file path under concurrent
   typing, cancellation, save, discard, rename and branch checkout. Force a late
   result after deletion. Require zero stale overwrites and no full-walk wait
   for a file-only request.
2. Run Python and JavaScript fixtures with syntax extraction enabled and
   disabled. Check exact declaration ranges with and without servers.
   Compare incremental results with a clean rebuild after every edit sequence.
3. Check provider call sites, direct type edges and member overrides.
   Measure first-result accuracy for definitions, reference and edge precision and recall
   by language and relation. Count unresolved queries and partial coverage
   separately so abstaining cannot inflate apparent quality.
4. Compare lazy, idle and persistent variants on the same small, large and mixed
   repositories. Record cold and warm runs, p50/p95/p99 keystroke-to-paint and
   lookup latency, time to complete coverage, CPU time, peak heap, directory
   listings, bytes read and cache size. Include a low-memory machine and a
   checkout storm. Keep speculative work disabled by default until it improves
   time to useful results without a repeatable foreground or idle regression.

[SessionIndex]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/navigation/SessionIndex.kt
[ProjectSearchIndex]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/navigation/ProjectSearchIndex.kt
[ProjectTextSearcher]: ../../../editor/core/src/commonMain/kotlin/su/kidoz/jetaprog/editor/search/ProjectTextSearcher.kt
[ProjectTextIndex]: ../../../editor/core/src/commonMain/kotlin/su/kidoz/jetaprog/editor/search/ProjectTextIndex.kt
[ProjectSession]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ProjectSession.kt
[generic navigation]: ../../../editor/core/src/commonMain/kotlin/su/kidoz/jetaprog/editor/navigation/index/IndexedNavigationService.kt
[Manual refresh]: ../../how-to/rebuild-project-indexes.md
[DefaultNavigationService]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/navigation/DefaultNavigationService.kt
[SuperDeclarations]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/navigation/SuperDeclarations.kt
[symbol extractors]: ../../../editor/core/src/commonMain/kotlin/su/kidoz/jetaprog/editor/navigation/index/SymbolIndexer.kt
[Tree-sitter]: https://tree-sitter.github.io/tree-sitter/
[Tree-sitter module]: ../../../editor/treesitter/
[idle release]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/navigation/IndexMemoryPressure.kt
[clangd index]: https://clangd.llvm.org/design/indexing
[dependency tracking]: https://rustc-dev-guide.rust-lang.org/queries/incremental-compilation-in-detail.html
[LSP call hierarchy]: https://github.com/microsoft/language-server-protocol/blob/gh-pages/_specifications/lsp/3.17/language/callHierarchy.md
[type hierarchy]: https://github.com/microsoft/language-server-protocol/blob/gh-pages/_specifications/lsp/3.17/language/typeHierarchy.md
[navigation controls]: ../../how-to/change-keymap.md#navigate-from-the-editor
[SCIP]: https://github.com/sourcegraph/scip/blob/main/scip.proto
[Pyright import resolution]: https://github.com/microsoft/pyright/blob/main/docs/import-resolution.md
[method resolution order]: https://docs.python.org/3/library/functions.html#super
[module resolution]: https://www.typescriptlang.org/docs/handbook/modules/reference.html
[structural compatibility]: https://www.typescriptlang.org/docs/handbook/type-compatibility.html
[Java overriding rules]: https://docs.oracle.com/javase/specs/jls/se25/html/jls-8.html#jls-8.4.8.1
[Kotlin member rules]: https://kotlinlang.org/docs/inheritance.html
[override semantics]: https://learn.microsoft.com/en-us/dotnet/csharp/language-reference/keywords/override
[Go interface satisfaction]: https://go.dev/ref/spec#Implementing_an_interface
[Rust trait implementations]: https://doc.rust-lang.org/reference/items/implementations.html
[ScriptSyntax]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/navigation/ScriptSyntax.kt
[WorkspaceSymbolCacheTest]: ../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/navigation/WorkspaceSymbolCacheTest.kt
[ScriptIndex]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/navigation/ScriptIndex.kt
[ScriptGraph]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/navigation/ScriptGraph.kt
[JVM Tree-sitter binding]: https://github.com/bonede/tree-sitter-ng
[WorkspaceSymbolIndexService]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/navigation/WorkspaceSymbolIndexService.kt
[ScriptParsers]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/navigation/ScriptParsers.kt
[ScriptPaths]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/navigation/ScriptPaths.kt
[KotlinIndexNavigationService]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/navigation/KotlinIndexNavigationService.kt
[Impact]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/ui/navigation/HierarchyImpact.kt
[ScriptRecord]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/navigation/ScriptRecord.kt
[IndexPower]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/navigation/IndexPower.kt
[NavigationLinks]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/navigation/NavigationLinks.kt
[ScriptPostings]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/navigation/ScriptPostings.kt
[ScriptModules]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/navigation/ScriptModules.kt
[KotlinLinks]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/navigation/KotlinLinks.kt
[ScriptResolver]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/navigation/ScriptResolver.kt
[ScriptInferenceTest]: ../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/navigation/ScriptInferenceTest.kt
[DynamicScriptTest]: ../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/navigation/DynamicScriptTest.kt
[ScriptIndexBenchmark]: ../../../app/desktop/src/jvmTest/kotlin/su/kidoz/jetaprog/app/navigation/ScriptIndexBenchmark.kt
