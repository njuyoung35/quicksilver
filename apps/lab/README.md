# Quicksilver UI Lab

The lab runs the first-party [demo overlay](resources/qs/ui/demo.edn) over the
original [v0.1 seed catalog](resources/qs/ui/seed/v0.1/README.md). The source
ZIP was recorded in the [runtime guide](../../docs/runtime/index.md) with
SHA-256 `38ce23e4218f2c11adbfcdc86de5508cb166410ccdcb7df1ce951c5b22ede348`.
The nine EDN documents keep their original contents and IDs; the README is
preserved as a source inventory, not a claim that every widget is implemented.

The seven lab-only documents live beside that inventory. The original
[tokens](../../plugins/ui/resources/qs/ui/design/v0.1/tokens.edn) and
[recipes](../../plugins/ui/resources/qs/ui/design/v0.1/recipes.edn) moved
unchanged to the UI source group, alongside the separately authored
[provisional theme](../../plugins/ui/resources/qs/ui/design/themes/qs-provisional.edn).
The lab and workbench share those three design inputs, not the lab seed loader.

Use the [UI toolchain](../../ui-runtime/tool/README.md) to run the lab at
`http://127.0.0.1:8765/?surface=lab`.
