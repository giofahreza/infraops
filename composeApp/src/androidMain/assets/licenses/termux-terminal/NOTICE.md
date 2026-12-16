# Termux Terminal Components

The Java sources under `src/main/java/com/termux/terminal` and
`src/main/java/com/termux/view`, plus the associated selection resources, are
derived from:

- Project: `termux/termux-app`
- Source: https://github.com/termux/termux-app
- Commit: `3df69d1da197dd9bd71a3bafd902dffd720576b4`
- Modules: `terminal-emulator` and `terminal-view`

The upstream project identifies these terminal modules as Apache License 2.0
exceptions to the repository's GPLv3-only default. The Apache License text and
the upstream license statement are included in this directory.

Local changes connect `TerminalSession` to a remote Rust-managed PTY instead of
starting an Android subprocess, expose selection copying to the host app, and
adapt resource imports to the application namespace.
