<p align="center">
  <img src="packaging/branding/readme-banner.png" alt="JetaProg" width="360">
</p>

[![License: Apache 2.0](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.5.0-7F52FF.svg?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Compose Multiplatform](https://img.shields.io/badge/Compose-1.13.0-4285F4.svg?logo=jetpackcompose&logoColor=white)](https://www.jetbrains.com/compose-multiplatform/)
[![Platforms](https://img.shields.io/badge/platforms-Windows%20%7C%20macOS%20%7C%20Linux-informational.svg)](#build--run)

**JetaProg** is a desktop IDE for Windows, macOS, and Linux built with Kotlin and
Compose Multiplatform. Its embedded MCP server lets coding agents search your
project, navigate symbols, and run Gradle tasks.

[Documentation](docs/README.md) · [Build & run](#build--run) · [Changelog](CHANGELOG.md)

## Features

- **Code editing** with completion, navigation, and project-wide search and replace.
  Bundled plugins cover Kotlin, Java, Python, Rust, Go, C#, C/C++, JavaScript, TypeScript, and more.
- **Build and debug** with run configurations, a test runner, [breakpoints](docs/how-to/breakpoints.md), and watches.
- **Project tools** include a [terminal](docs/reference/ide.md#integrated-terminal),
  [Git and Mercurial](docs/how-to/git-history.md), and a [database console](docs/how-to/database-console.md).
- **Agent integration** lets you [connect agents over ACP](docs/how-to/acp-adapters.md),
  review their changes, and [configure MCP tools](docs/how-to/mcp.md).

JetaProg is under active development. Language support varies, and some tools
require separate installation. See [current limitations](docs/reference/ide.md#feature-limits).

## Build & run

Install **JDK 25** and run the included Gradle wrapper from the repository root.

```bash
./gradlew :app:desktop:run
```

On Windows, use `.\gradlew.bat :app:desktop:run` in PowerShell.

On the welcome screen, choose **Open** and select a project folder, or follow
[Make your first edit](docs/tutorials/first-edit.md) with a single Kotlin file.

Use `./gradlew build` for a full build and `./gradlew :app:desktop:packageDistributionForCurrentOS`
to create a native installer. See [testing and quality checks](docs/reference/ide.md#testing--quality-gates).

## License

The JetaProg IDE, core libraries, plugin SDK and bundled plugins are licensed
under the [Apache License, Version 2.0](LICENSE). Third-party code and fonts
retain their own licenses. See [use of the JetaProg name and logo](packaging/branding/README.md#name-and-logo).

---

[IDE reference](docs/reference/ide.md) · [Report a security issue](SECURITY.md)

Copyright (c) 2026 Aleksandr Pavlov &lt;ckidoz@gmail.com&gt;
