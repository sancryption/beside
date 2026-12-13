"""Export a pinned, offline YOLOE-26 vocabulary as a box-only Android ONNX graph."""

import argparse
import ast
import hashlib
import json
import os
from pathlib import Path
import re


def kotlin_names(file, variable):
    source = file.read_text(encoding="utf-8").split(f"val {variable} = ", 1)[1].split(".split", 1)[0]
    return "".join(re.findall(r'"([^"]*)"', source)).split(",")


def mixed_prompt_embeddings(model, labels, examples, manifest):
    """Use local, annotated reference images only at export time."""
    import cv2
    import numpy as np
    import torch
    from torch.nn.functional import normalize

    embeddings = model.get_text_pe(labels).clone()
    for label, references in manifest.items():
        vectors = []
        for image_id, box in references.items():
            path = examples / f"{image_id}.jpg"
            image = cv2.imread(str(path))
            if image is None:
                raise ValueError(f"Missing or unreadable exemplar: {path}")
            height, width = image.shape[:2]
            scale = 320 / max(width, height)
            width, height = round(width * scale), round(height * scale)
            left, top = (320 - width) // 2, (320 - height) // 2
            canvas = np.full((320, 320, 3), 114, dtype=np.uint8)
            canvas[top:top + height, left:left + width] = cv2.resize(image, (width, height))
            rgb = np.ascontiguousarray(canvas[:, :, ::-1].transpose(2, 0, 1)[None], dtype=np.float32) / 255
            # The visual prompt encoder takes a box mask in stride-8 feature coordinates.
            x1, y1, x2, y2 = (np.asarray(box) * [width, height, width, height] + [left, top, left, top]) / 8
            mask = torch.zeros((1, 1, 40, 40))
            mask[:, :, int(y1):int(np.ceil(y2)), int(x1):int(np.ceil(x2))] = 1
            vectors.append(model.get_visual_pe(torch.from_numpy(rgb), mask)[0, 0])
        index = labels.index(label)
        visual = normalize(torch.stack(vectors).mean(0), dim=0)
        embeddings[0, index] = normalize(visual + embeddings[0, index], dim=0)
    return embeddings


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("weights", type=Path, help="Official YOLOE-26n or 26s checkpoint; mobileclip2_b.ts must be beside it")
    parser.add_argument("output", type=Path)
    parser.add_argument("--expanded", action="store_true", help="Use the expanded everyday vocabulary")
    parser.add_argument("--size", type=int, choices=(320, 416, 640), default=320)
    parser.add_argument("--exemplars", type=Path, help="Directory with the pinned profile's local Open Images JPGs")
    args = parser.parse_args()
    weights, output = args.weights.resolve(), args.output.resolve()
    if args.exemplars and not args.expanded:
        parser.error("--exemplars requires --expanded")
    examples = args.exemplars.resolve() if args.exemplars else None
    if not weights.is_file() or not (weights.parent / "mobileclip2_b.ts").is_file():
        parser.error("stage the original weights and text encoder first")
    checkpoints = {
        "yoloe-26n-seg.pt": "1741c1f8da3cea47e2c01829c334a50dc0b9bbd05e685b90a3ce84fae32c8c1b",
        "yoloe-26s-seg.pt": "48f24206bc8680d60cbbfa296b0140da849669b9515058b72f5a945142df0654",
    }
    if weights.name not in checkpoints:
        parser.error(f"unrecognized export input: {weights.name}")
    pins = {
        weights: checkpoints[weights.name],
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
    if args.expanded:
        labels += kotlin_names(camera / "YoloeVocabulary.kt", "yoloeExpandedNames")
    assert len(set(labels)) == len(labels)
    torch.set_num_threads(1)
    model = YOLOE(str(weights))
    if examples:
        model.model.eval()
        manifest_path = Path(__file__).resolve().parents[1] / "evaluation/fixtures/yoloe-exemplars-v1.json"
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
        model.model.set_classes(labels, mixed_prompt_embeddings(model, labels, examples, manifest))
    else:
        model.set_classes(labels)
    exported = model.export(format="onnx", imgsz=args.size, simplify=True, opset=17, device="cpu", end2end=False)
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
    rows = sum((args.size // stride) ** 2 for stride in (8, 16, 32))
    reduced.graph.output.append(helper.make_tensor_value_info("output", TensorProto.FLOAT, [1, rows, 4 + len(labels)]))
    onnx.checker.check_model(reduced, full_check=True)
    output.parent.mkdir(parents=True, exist_ok=True)
    onnx.save(reduced, output)


if __name__ == "__main__":
    main()
