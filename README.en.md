# PocketCode

[中文](README.md) · [Build notes in Chinese](docs/BUILD.md) · [Contributing](CONTRIBUTING.md) · [Security](SECURITY.md)

![An illustration of reviewing a change on Android](docs/pocketcode.svg)

PocketCode is an independent Android coding workspace with a Chinese interface. Connect your own model provider, plan a change, approve local commands, run tests and review the diff. The full application runs Codex, Git, Python, Node.js and Bash on your phone. Normal use does not require root. Android SDK 36 support is optional.

**Open source release 0.1.0 (41)** · Android 8.0+ · arm64-v8a · target API 36

Final replies render as Markdown. Tap a file card below a paragraph to preview or export a report, spreadsheet or archive from the project, including files in the project root.

This repository ships source only. You can compile the app's Java code and resources and run host tests without an APK. A full Android package still requires runtime assets from the exact original 1.7.3 ARM64 APK. This repository does not distribute that binary, a prebuilt runtime, or the offline SDK.

## Host checks

On Linux, install Bash, Git, curl, Python 3.11+, JDK 17, Android SDK Platform 36 and Build Tools 36.0.0. Set JAVA_HOME and ANDROID_HOME and put the JDK tools on PATH. From the repository root, run the following.

```bash
python3 -B tools/dependencies.py --fetch
bash tools/check-source.sh
```

The first command verifies seven pinned Maven Central JARs. The second compiles the app and runs local tests without a device or API key. Use `python3 -B tools/package-source.py` to produce a source archive and checksum under `out/`.

## Privacy and licensing

Model requests may include code, images, prompts and tool output. Your chosen provider may charge for usage and apply its own retention policy. Review commands carefully. Local commands share the app's Android access. See [privacy](PRIVACY.md) and [security](SECURITY.md).

Original project material is available under [Apache-2.0](LICENSE). See [NOTICE](NOTICE) and [third-party licenses](third-party/README.md) for exceptions. This project is independent of OpenAI and Termux.
