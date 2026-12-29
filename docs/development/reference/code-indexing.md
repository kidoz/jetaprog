# Background indexing, code search and navigation graphs

A file lookup can now finish while a workspace scan is still running.
Python, JavaScript and TypeScript also have a local syntax index for use when
semantic providers have no answer. The first complete scan costs more CPU.
Keep idle scans opt-in until editor responsiveness has been measured across
more projects.

## Desktop behavior

- [SessionIndex] shares one initial walk per index. The walk reads and parses
  files outside the session lock, then publishes each file under the lock.
  A file requested separately, a replacement directory, a deletion or a live
  overlay takes precedence over a late result. One additional read of an
  active file is possible. Fuzzy symbol scoring uses snapshots of per-file lists.
- Set the desktop JVM property `-Djetaprog.index.idle=true` to try background
  indexing. By default project scans start on demand. After a tab opens, the
  idle job waits three seconds and tries the workspace index followed by the
  Kotlin index where enabled. One speculative walk runs across all sessions.
  It pauses between batches for recent typing (one second), Gradle work or
  80% heap pressure. It waits 4 ms per 16 publications. A project query
  promotes that walk. These checks do not interrupt a parse in progress.
- [ScriptSyntax] uses the [JVM Tree-sitter binding] for Python, JavaScript,
  TypeScript, JSX and TSX. It reads UTF-16 offsets, records declarations,
  imports, uses and direct bases, then closes the parser and tree. Set
  `-Djetaprog.index.treeSitter=false` to disable this path. Without the parser,
  web files retain their previous extractor and Python relies on providers.
  Highlighting is unchanged.
- [ScriptIndex] caches **saved** syntax in `syntax-v1.zip` in the IDE's
  per-project user data. Reads still check file contents. A SHA-256 key
  covers path and content. Increment the archive version when changing
  grammar or extraction semantics. Reject bad sizes, checksums and mismatched
  declaration paths. Records over 512 KiB are skipped. The archive has a
  16 MiB budget. A full walk enables delayed atomic writes after 1.5 seconds,
  with a 30-second delay for subsequent writes. Closing can cancel a write.
  [Manual refresh] discards this cache and refreshes resident indexes.
- [ScriptGraph] resolves local names, named imports, aliases and simple module
  receivers. Definition and file-scoped usage queries can load explicit
  project dependencies without scanning the whole workspace. In the duplicate
  `run` example below the IDE picks `b.js` and finds three project locations,
  two of them in `main.js`. Project queries rebind against a snapshot. Replacing
  a module invalidates that snapshot even if file length stays the same.
- Semantic providers take priority. The fallback shows usage candidates
  (up to 500), grouped call sites, direct parents and subtypes, and same-name
  instance methods on related owners. It recognizes simple TypeScript
  `implements`, `extends` and Python `super()`. It cannot establish runtime
  dispatch, full Python import order, structural subtyping, package exports,
  arbitrary aliases or overload compatibility. An unresolved binding can
  yield no result. Use a configured language server for those cases.
- [DefaultNavigationService] keeps multiple prepared roots and call-site
  ranges. The desktop chooser retains the provider item for a requested hop.
  MCP returns a count for known call sites. Provider results remain
  language-specific. A local syntax edge is an approximation.

## Measurements after the change

The benchmark used the machine and corpus layout described in the baseline
below. In a separate JVM, run the same ten-function fixture in each file,
first with JavaScript exports, then with Python functions returning an integer.
Create an empty memory index per trial. Request one file as the walk starts.
Check ten symbols in that file and 20,000 overall. Rename that file's ten
functions on disk, notify the session and verify all ten updated names.
For a cached scan, retain the archive from a completed walk. For an idle
scan, call `warm` with no simulated user activity. Times exclude the startup
delay and deferred cache write.

| Language and cache | File during requested scan | Full requested scan | File during idle scan | Full idle scan |
| --- | ---: | ---: | ---: | ---: |
| JavaScript, empty | 1.11 ms | 1,699 ms | 1.00 ms | 2,315 ms |
| JavaScript, cached | 0.39 ms | 73 ms | 0.41 ms | 717 ms |
| Python, empty | 0.84 ms | 1,313 ms | 0.78 ms | 1,939 ms |
| Python, cached | 0.25 ms | 76 ms | 0.25 ms | 713 ms |

These are medians of three trials per cell, two for uncached idle scans.
The first requested trial per language and cache state was a warmup. That
first uncached file took **202 ms for JavaScript and 88 ms for Python**,
including first use of the native grammars. The desktop test suite ran
concurrently. Both archives occupied about 1.14 MB each. The single-file
rewrite and update medians ranged from 1.16 to 1.63 ms.

Compared with the baseline's 50.82 ms wait, warmed-up file lookups avoid
most of the wait. The old JavaScript extractor finished an entire walk in
about 51 ms. Parsing the larger set of facts from scratch took about 1.7 s.
Idle pacing spreads that cost over more time. It does little to reduce total
CPU time on a first scan. These service timings do not establish typing
latency, memory ceilings for the in-memory graph or battery impact.

### Regression checks

Run the focused checks from the repository root with JDK 25.

```sh
./gradlew :app:desktop:jvmTest --tests '*SessionIndexTest' --tests '*ScriptIndexTest' \
  --tests '*SessionFeaturesTest' --tests '*SuperDeclarationsTest'
./gradlew :app:desktop:uiTest --tests '*HierarchyNavigationUiTest'
```

The first group covers blocking scans, late publications, cached syntax,
binding and provider ranges. The second exercises keyboard and mouse
selection and captures the call counts shown in the popup. With the
corresponding servers installed, `:app:desktop:frontendServerTest`,
`:app:desktop:pluginServerTest` and `:app:desktop:mcpSemanticTest` also
exercise TypeScript, Pyright and clangd.

A separate local stress run changed 42 files across seven extensions over
120 rounds, including deletes, discards and four rescans. After each round
the test compared resident declarations with a fresh parse and checked
incoming and outgoing call counts. No mismatches occurred. A marker from an
unsaved editor buffer was absent from every decompressed cache entry.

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
2. Add Python and JavaScript syntax extraction behind a switch. Check exact
   declaration ranges against hand-labelled fixtures with and without servers.
   Compare incremental results with a clean rebuild after every edit sequence.
3. Preserve provider call sites, then add direct type and member edges.
   Measure definition top-one accuracy, reference and edge precision and recall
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
[ScriptIndex]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/navigation/ScriptIndex.kt
[ScriptGraph]: ../../../app/desktop/src/jvmMain/kotlin/su/kidoz/jetaprog/app/navigation/ScriptGraph.kt
[JVM Tree-sitter binding]: https://github.com/bonede/tree-sitter-ng
