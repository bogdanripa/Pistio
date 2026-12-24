# The engine of Pistio's own voice

The voice (Supertonic 3, 137 MB) is downloaded; the engine that runs it can't be. Google Play forbids `.so` files from
anywhere else, and Apple's guideline 2.5.2 forbids downloaded code. Microsoft's full ONNX Runtime added 29 MB to the
Android app and 22 MB to the iPhone app, so this folder builds one that knows only what our four models use.

- `convert.py`: turns the ONNX models into the engine's own format (`.ort`), already optimized, weights still 16-bit.
- `ops.config`: the operations and number types those models use. The engine can do nothing else: new models need a new
  config and a new engine (`convert.py` ends with the command).
- `build.sh android|ios`: builds the engine from Microsoft's source at a fixed commit. The results are in git:
  `androidApp/libs/onnxruntime.aar` and `Packages/onnxruntime/onnxruntime.xcframework`.
- `.github/workflows/voice-engine.yml` runs it by hand (Actions, "voice engine") and commits the result to that branch.

Not above ONNX Runtime 1.28: from 1.29 on it reports its use to Microsoft unless told not to (microsoft/onnxruntime
issue 34322), and what a skier does stays on the phone. `Packages/onnxruntime/objectivec` comes from the same version.
