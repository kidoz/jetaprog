# ZCode Desktop adapter for macOS

Use this package from an ACP v1 desktop client that can launch a stdio command.
JetaProg already includes this adapter.

1. Install ZCode Desktop, configure a CLI-compatible provider and choose a working model.
2. Install a Java 25 or newer runtime. Set JAVA_HOME for the client if needed.
3. Extract the whole ZIP. Keep the executable beside the lib directory.
4. Set the client's agent command to the absolute path of the extracted
   `zcode-acp` file, with no arguments. Use the project root as the working
   directory. Pass the same absolute directory as the ACP session cwd.

The launcher looks in /Applications and ~/Applications. Set ZCODE_APP to the
absolute path of a custom ZCode.app installation. ZCode Desktop 4.2.1 on
macOS arm64 was tested. The launcher prefers ZCode Helper so the CLI and
its MCP tools stay out of the Dock. It falls back to the main executable
in Node mode if the helper is unavailable.

If the model list is empty, add an API key provider and enable a model in
ZCode → Settings → Model settings. Retry in the same chat to refresh the list.
If prompted, select a model in your client's session settings and send again.
Desktop OAuth sign-in alone does not supply models to the separate app server
in the tested version.

The adapter requires Build mode and forwards approval prompts to your client.
ZCode's own rules can already authorize actions. Use trusted checkouts.
Store credentials only in your provider. Desktop-only credentials, live GUI
tabs and provider deletion are unavailable. The adapter can resume completed
sessions reported by the bundled CLI. It supports text, file links, embedded
text, images on vision models, models and reasoning levels, tool progress,
questions, context usage, /compact, Stop and MCP.

JetaProg source is distributed under the included Apache License, Version 2.0.
Dependencies in lib retain their respective licenses. This package does
not include ZCode Desktop, Java, a model or credentials.
