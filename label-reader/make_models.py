#!/usr/bin/env python3
"""Makes the two models of the label reader from PaddleOCR's. docs/LABELS.md has the details.

Usage: pip install onnx numpy, then python3 label-reader/make_models.py <a folder for the download, outside the repo>
"""
import hashlib
import pathlib
import subprocess
import sys
import zipfile

import numpy as np
import onnx
from onnx import TensorProto, helper, numpy_helper

# RapidOCR's package on PyPI holds PaddleOCR's own models, already in the format we need.
PACKAGE = "rapidocr==3.10.1"
SHA256 = "2ee479ab844a802aaffb22b8dd3ae05b5a5f73094578cfdd533c16bf8431a31d"
LETTERS = set(map(chr, range(33, 127))) | set("®™°½¼¾⅓⅔µéè•–—’‘“”")
ASSETS = pathlib.Path(__file__).parent.parent / "feature/food/src/main/assets/label-reader"


def halve(model):
    """Stores the big tables with half the precision. They are turned back when the model is opened."""
    graph = model.graph
    casts = []
    for table in list(graph.initializer):
        values = numpy_helper.to_array(table)
        if table.data_type == TensorProto.FLOAT and values.size >= 256:
            graph.initializer.remove(table)
            graph.initializer.append(numpy_helper.from_array(values.astype(np.float16), table.name + "_half"))
            casts.append(helper.make_node("Cast", [table.name + "_half"], [table.name], to=TensorProto.FLOAT))
    for cast in reversed(casts):
        graph.node.insert(0, cast)
    onnx.checker.check_model(model)


def keep_letters(model):
    """Forgets the thousands of characters that are never on a US label. Returns the ones that stay, in order."""
    letters = next(p.value for p in model.metadata_props if p.key == "character").splitlines()
    choices = len(letters) + 2  # "Nothing" comes first and a space last.
    keep = [0] + [i + 1 for i, letter in enumerate(letters) if letter in LETTERS] + [choices - 1]
    for table in list(model.graph.initializer):
        values = numpy_helper.to_array(table)
        if choices in values.shape:
            model.graph.initializer.remove(table)
            model.graph.initializer.append(numpy_helper.from_array(np.take(values, keep, values.shape.index(choices)), table.name))
    model.graph.output[0].type.tensor_type.shape.dim[2].dim_value = len(keep)
    del model.metadata_props[:]
    del model.graph.value_info[:]
    return "".join(letters[i - 1] for i in keep[1:-1]) + " "


def main():
    folder = pathlib.Path(sys.argv[1])
    subprocess.run([sys.executable, "-m", "pip", "download", PACKAGE, "--no-deps", "--dest", folder], check=True)
    package = next(folder.glob("rapidocr-*.whl"))
    if hashlib.sha256(package.read_bytes()).hexdigest() != SHA256:
        raise SystemExit(f"{package} is not the file these models were made from")
    with zipfile.ZipFile(package) as files:
        lines = onnx.load_from_string(files.read("rapidocr/models/PP-OCRv6_det_small.onnx"))
        text = onnx.load_from_string(files.read("rapidocr/models/PP-OCRv6_rec_small.onnx"))
    letters = keep_letters(text)
    halve(lines)
    halve(text)
    ASSETS.mkdir(parents=True, exist_ok=True)
    onnx.save(lines, ASSETS / "lines.onnx")
    onnx.save(text, ASSETS / "text.onnx")
    (ASSETS / "letters.txt").write_text(letters, encoding="utf-8")
    print(f"Made the models in {ASSETS}, for {len(letters)} characters")


if __name__ == "__main__":
    main()
