# Bundled model packs

These directories are copied out of the APK into the app's private storage on first launch, because
ONNX Runtime opens a file path and an asset lives inside a zip. See `BundledPacks`.

**They are not in version control.** Together they are about 690 MB, and a repository carrying them is
slow to clone, slow to diff and awkward to mirror. A fresh clone therefore builds an app with no
built-in packs; everything else still works, and packs can still be downloaded or imported from a
folder.

## What has to be here

One directory per direction, named `source-target`:

    zh-en/   en-zh/   ja-zh/   zh-ja/

Each holding:

| File | Source |
|---|---|
| `encoder_model*.onnx` | the model's encoder, int8 |
| `decoder_model*.onnx` | the model's decoder, int8, **not** the merged variant |
| `source.spm`, `target.spm` | from the model repository |
| `vocab.json` | from the model repository |
| `config.json` | from the model repository |
| `nfkc_exceptions.tsv` | **only when the model's charsmap is not null** - see below |

## Where each pack comes from

- **zh-en, en-zh**: `Xenova/opus-mt-zh-en` and `onnx-community/opus-mt-en-zh`. Download the int8
  encoder and the *unmerged* decoder. Use the **onnx-community** export for en-zh: the Xenova one has a
  truncated decoder (57 MB against 184 MB) that loads happily and then produces fluent nonsense.
  Neither needs `nfkc_exceptions.tsv`; both declare a null charsmap.
- **ja-zh, zh-ja**: exported here with Optimum from `shun89/opus-mt-ja-zh` and `shun89/opus-mt-zh-ja`,
  quantised to int8 with `onnxruntime.quantization.quantize_dynamic(..., QuantType.QInt8)`. Both use
  the `nmt_nfkc` normaliser, so both carry an exception table.

## The exception table

`nmt_nfkc` normally means a 237 KB compiled Darts trie, which is the largest and most error-prone
piece of a SentencePiece port. It does not have to be ported: `nmt_nfkc` is NFKC with a short list of
deliberate deviations, and the JVM already does NFKC.

`nfkc_exceptions.tsv` is that list of deviations, derived by running the model's own normaliser over
every codepoint NFKC would change and keeping the ones where they disagree - 189 entries, two
kilobytes. Regenerate it with `tools/derive_nfkc_exceptions.py` against the pack's `source.spm`.
