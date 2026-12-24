# Build, test and debug Rust with Cargo

## Set up the tools

Start JetaProg with `cargo` and `rustc` available on its executable search path.
For a rustup toolchain, install the editor and lint components with
`rustup component add rust-analyzer rust-src rustfmt clippy`.
Check `rust-analyzer --version` in the project directory if the server fails to
start. A project can select a different toolchain in `rust-toolchain.toml`.

Choose **Rust** and **Cargo** in New Project to create a binary crate, or open
the folder containing the workspace's `Cargo.toml`. Trust the project to run
tools. In restricted mode you can still edit, highlight and navigate Rust
declarations using the local index.

## Choose a target

In a trusted Cargo root, the run selector uses local Cargo metadata. This
includes packages matched by workspace globs, binaries under `src/bin`,
executable examples, and integration tests. Targets that declare required
features enable them automatically. Build, Check, Test and Clippy are available
for each package. **Cargo Workspace** actions select all members, including
packages outside the default set.

For a Cargo workspace inside a larger repository, open its manifest or a Rust
source file and run **Cargo → Refresh Workspace Targets** in the command
palette. Repeat for other nested workspaces. Refresh also helps after changing
a manifest or adding targets. User-edited configurations are preserved.

In **Run/Debug Configurations**, choose a package and either a binary or an
example. Put runtime arguments in **Program arguments**. For example,
`--name "two words"` passes two arguments. Relative working directories start
at the open project root. For a test, **Test name** filters functions inside
the selected target. **Integration test target** selects the test executable,
such as `smoke` for `tests/smoke.rs`.

## Edit and check code

Opening Rust source starts rust-analyzer on demand. Members of the same
workspace share a server. Document formatting sends the current editor text
to rustfmt. **Cargo → Format** formats files on disk and **Check Formatting**
only reports differences. Build, Check and Clippy publish compiler locations
in Problems. Use the run selector for streamed console output.

Palette commands operate on the nearest crate for the active Rust file,
manifest or lockfile. With another file selected they use the project root.
Use **Add Dependency** with a crate name or a version such as `serde@1`.
**Remove Dependency** takes the name from the selected package's manifest.
The palette also offers dependency tree, fetch, update, documentation,
benchmarks and clean. **Update Dependencies** can change `Cargo.lock`.
**Clean** removes Cargo build outputs.

## Debug a binary or test

Install `lldb-dap` or a GDB build with DAP support. Configure the native
debugger executable in **Settings → Tools** if needed. On macOS,
`xcrun -f lldb-dap` can locate the adapter.

Set a source breakpoint, choose a **Cargo Run** or **Cargo Test**
configuration and start debugging. Cargo builds the executable first.
JetaProg uses the path Cargo reports, including custom target directories.
Use the debug profile for source stepping. If several test executables are
built, choose a binary test target, library tests only, or an integration
test target. Run documentation tests without the debugger.
