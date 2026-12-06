# Vendored native libraries

## `moonshine-voice-0.1.6.aar`

Upstream `ai.moonshine:moonshine-voice:0.1.6`, repackaged so it can coexist with
the sherpa-onnx AAR in the same APK:

- Moonshine's `libonnxruntime.so` (ORT 1.23.2) is renamed to `libmoonshine-ort.so`
  and its SONAME is set to that name.
- `libmoonshine.so` and `libmoonshine-jni.so` have their `DT_NEEDED` entry for
  `libonnxruntime.so` replaced with `libmoonshine-ort.so`.

Both libraries export `OrtGetApiBase` under different symbol versions
(`VERS_1.23.2` vs sherpa's `VERS_1.28.2`), so sharing one ORT is not possible and
shipping two files with the same name fails packaging. Do not replace this AAR
with the upstream artifact without redoing the rename/patchelf step.
