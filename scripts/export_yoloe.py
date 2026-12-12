"""Export the pinned, offline YOLOE-26n vocabulary as a box-only Android ONNX graph."""

import argparse
import ast
import hashlib
import os
from pathlib import Path
import re


def kotlin_names(file, variable):
    source = file.read_text(encoding="utf-8").split(f"val {variable} = ", 1)[1].split(".split", 1)[0]
    return "".join(re.findall(r'"([^"]*)"', source)).split(",")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("weights", type=Path, help="Official yoloe-26n-seg.pt; mobileclip2_b.ts must be beside it")
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    weights, output = args.weights.resolve(), args.output.resolve()
    if not weights.is_file() or not (weights.parent / "mobileclip2_b.ts").is_file():
        parser.error("stage the original weights and text encoder first")
    pins = {
        weights: "1741c1f8da3cea47e2c01829c334a50dc0b9bbd05e685b90a3ce84fae32c8c1b",
        weights.parent / "mobileclip2_b.ts":
            "35d7f213e4d75f38514e4656ad3cb91158bd33e3805d8ac349f23b186f66982f",
    }
    for artifact, expected in pins.items():
        with artifact.open("rb") as stream:
            if hashlib.file_digest(stream, "sha256").hexdigest() != expected:
                parser.error(f"unrecognized export input: {artifact.name}")
    os.environ["YOLO_AUTOINSTALL"] = "false"
    os.chdir(weights.parent)

    import onnx
    import torch
    from onnx import TensorProto, helper, utils
    from ultralytics import YOLOE

    camera = Path(__file__).resolve().parents[1] / "apps/android/src/main/kotlin/com/beside/android/camera"
    labels = kotlin_names(camera / "OnnxDetector.kt", "detectorClassNames")
    labels += kotlin_names(camera / "YoloeVocabulary.kt", "yoloeExtraNames")
    torch.set_num_threads(1)
    model = YOLOE(str(weights))
    model.set_classes(labels)
    exported = model.export(format="onnx", imgsz=320, simplify=True, opset=17, device="cpu", end2end=False)
    graph = onnx.load(exported)
    metadata = {item.key: item.value for item in graph.metadata_props}
    assert list(ast.literal_eval(metadata["names"]).values()) == labels and metadata["end2end"] == "False"
    inferred = onnx.shape_inference.infer_shapes(graph)
    combined = next(node for node in inferred.graph.node if "output0" in node.output)
    assert combined.op_type == "Concat" and len(combined.input) == 3
    boxes, scores, _ = combined.input
    reduced = utils.Extractor(inferred).extract_model(["images"], [boxes, scores])
    del reduced.graph.output[:]
    reduced.graph.node.extend([
        helper.make_node("Concat", [boxes, scores], ["channels"], axis=1),
        helper.make_node("Transpose", ["channels"], ["output"], perm=[0, 2, 1]),
    ])
    reduced.graph.output.append(helper.make_tensor_value_info("output", TensorProto.FLOAT, [1, 2100, 4 + len(labels)]))
    onnx.checker.check_model(reduced, full_check=True)
    output.parent.mkdir(parents=True, exist_ok=True)
    onnx.save(reduced, output)


if __name__ == "__main__":
    main()
