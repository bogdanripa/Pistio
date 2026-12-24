"""Turns the voice's ONNX models into the format Pistio's small engine reads (README.md).

    pip install onnxruntime==1.28.0 onnx numpy
    python convert.py <folder with duration, text, vector and vocoder .onnx> <output folder>

Then, for ops.config, in ONNX Runtime's source:
    PYTHONPATH=tools/python python tools/python/create_reduced_build_config.py \
        --format ORT --enable_type_reduction <output folder> ops.config
"""
import pathlib
import sys
import tempfile

import numpy as np
import onnx
import onnxruntime as ort
from onnx import TensorProto, helper, numpy_helper

LEVEL = ort.GraphOptimizationLevel


def halved(model):
    """Optimizing unpacks the 16-bit weights to 32 bits, twice the download. Packs those that lose nothing by it."""
    graph, weights, casts = model.graph, [], []
    for w in graph.initializer:
        if w.data_type == TensorProto.FLOAT:
            full = numpy_helper.to_array(w)
            half = full.astype(np.float16)
            if full.size >= 1024 and np.array_equal(half.astype(np.float32), full):
                weights.append(numpy_helper.from_array(half, w.name + "_16"))
                casts.append(helper.make_node("Cast", [w.name + "_16"], [w.name], to=TensorProto.FLOAT))
                continue
        weights.append(w)
    nodes = casts + list(graph.node)
    del graph.initializer[:], graph.node[:]
    graph.initializer.extend(weights)
    graph.node.extend(nodes)
    return model


def main(source, out):
    out.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as work:
        for name in ["duration", "text", "vector", "vocoder"]:
            step = pathlib.Path(work) / f"{name}.onnx"
            options = ort.SessionOptions()
            options.graph_optimization_level = LEVEL.ORT_ENABLE_ALL
            options.optimized_model_filepath = str(step)
            # That one is for Intel processors.
            ort.InferenceSession(source / f"{name}.onnx", options, disabled_optimizers=["NchwcTransformer"])
            onnx.save(halved(onnx.load(step)), step)

            options = ort.SessionOptions()
            options.graph_optimization_level = LEVEL.ORT_DISABLE_ALL
            options.add_session_config_entry("session.save_model_format", "ORT")
            options.optimized_model_filepath = str(out / f"{name}.ort")
            ort.InferenceSession(step, options)
            print(name, (source / f"{name}.onnx").stat().st_size, "->", (out / f"{name}.ort").stat().st_size)


if __name__ == "__main__":
    main(pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2]))
