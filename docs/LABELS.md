# Reading nutrition labels

"Read the label with the camera" on the page for a new or changed food. Everything happens on the phone. Read this before changing it or updating its package.

## How it works
Everything is in `feature/food`, package `label`.

1. `LabelCamera` hands each camera picture to `TextReader`, which finds the lines of text and reads them.
2. `readLabel` (`LabelNumbers.kt`) picks out the serving, calories, fat, carbs, fiber and protein for one serving.
3. `LabelVotes` accepts a number once two pictures agree on it. When it has everything, the food's page opens with the numbers filled in.

Rules:
- **A missing number is better than a wrong one.** Fat, carbs and fiber must fit the percentage of the daily value beside them, calories can't be too low for the macros, and a serving must fit its ounces. Anything that doesn't fit is left out.
- Nothing is saved until the owner has seen the numbers and taps Save. The page names what couldn't be read, and that keeps what was typed.
- "Less than 1 g" counts as 0.5 g.
- It reads US labels, and Canadian ones with English first. Labels per 100 g, as in Europe, are not supported.

## How well it reads
Measured on 2026-12-25 with photos that people took of US packages for Open Food Facts, one photo for each package. The photos and their data are not in this repo, because their license would spread to it. Numbers were compared with the USDA's for the same barcode, and each difference was checked by eye against the photo.

| | Photos | Numbers filled in | Wrong | Photos with nothing missing |
|---|---|---|---|---|
| Used while writing the rules | 188 | about 980 | 4 | 71% |
| Never seen before | 207 | about 1,100 | 2 | 70% |

Typical gaps are shine, tiny print and strongly bent rows. The camera gets more than one picture, so it should do better than this, but only a real phone can show that.

## The two models
They come from PaddleOCR's PP-OCRv6 (small), made by Baidu, under the Apache License 2.0. `label-reader/make_models.py` makes our copies smaller: only the characters on US labels, and half the digits for each number inside. To make them again: `pip install onnx numpy`, then `python3 label-reader/make_models.py <a folder outside the repo>`.

## Its package: do not simply update
The models run on ONNX Runtime from Microsoft. Version 1.32.0 reports how it is used to Microsoft, also on Android, and does so unless told not to. Versions up to 1.28.0 that were checked have no such code. We use 1.23.2, which is also smaller.

Before an update, look in the new `libonnxruntime.so` for `data.microsoft.com`. `TextReaderTest` fails if it is there.
