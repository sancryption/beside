# DET-001 expanded YOLOE recognition

The opt-in handset profile precomputes 352 class prompts for the same YOLOE-26n detector at 320 pixels. It mixes text and visual embeddings for headphones, ceiling fans and kettles. Four separate annotated examples per class are used at export time. The APK needs only the fused ONNX graph. Other profiles continue to use their existing artifacts.

For spoken find and visibility requests, the full vocabulary supplies competing labels. A small candidate for the named object can direct one crop within the existing frame and request deadlines. Generic fan requests accept evidence for a fan subtype and return the specific detected label. The expanded decoder drops close runner-up scores and keeps original scores for admitted candidates. These scores have no probability calibration.

## Targeted evaluation

The [42-image evaluation manifest](../evaluation/fixtures/yoloe-heldout-v1.json) and [12-image reference manifest](../evaluation/fixtures/yoloe-exemplars-v1.json) are disjoint by image ID. The sample includes eight annotated classes and a mix of object sizes. A hit requires a matching class and box IoU of at least 0.50 at raw score 0.30 or higher. The sample is a spot check, and overlap with upstream model training is unknown. Predictions in images without a matching annotation require manual review before counting them as false positives.

| Object | 117-label baseline, full frame | Mixed export, full frame | Mixed export, named search with a proposal crop |
| --- | ---: | ---: | ---: |
| Headphones | 0/9 | 4/9 | 4/9 |
| Ceiling fan | Unavailable | 6/6 | 6/6 |
| Kettle | Unavailable | 4/9 | 4/9 |
| Bottle family | 6/10 | 6/10 | 7/10 |

Manual review confirmed four wrong headphone, two wrong fan-family and two wrong kettle detections on unannotated images. The mixed export avoided the baseline's one scissors label on a headphone box. It found none of the four annotations for small headphones occupying less than 5% of image area. The named proposal crop recovered one small bottle and introduced one extra scissors prediction on an image without a scissors annotation. Desk and standing fans have labels but were not measured in this sample.

At 320 pixels, the text-only 352-class export found three of six ceiling fans and zero of nine headphones. A crop using the annotated headphone location still found zero of nine. A narrow, dynamically encoded text vocabulary also found zero of nine and took 16 seconds to set up on the host in one run. The prompt-free checkpoint found three of six ceiling fans and has an `earphone` class among its 4,585 names. It has no explicit headphones or headset label. YOLOE-26s with expanded text prompts reached two of nine headphones at 640 pixels before margin filtering, and the reproduced scissors confusion remained. These checks support a limit for text-only 320-pixel YOLOE on this sample.

## Export

Stage the pinned checkpoint, its encoder, and the reference JPGs locally. Each reference comes from the Open Images validation split at `https://open-images-dataset.s3.amazonaws.com/validation/<image-id>.jpg`. Use Ultralytics 8.4.235, PyTorch 2.15.0+cpu, ONNX 1.23.2 and onnxslim 0.1.99 for the pinned export.

```powershell
python scripts/export_yoloe.py <weights>/yoloe-26n-seg.pt <assets>/perception-models/yoloe-26n-320-expanded.onnx --expanded --exemplars <reference-images>
```

Pass the assets root via `-PbesidePerceptionAssets`. Public APK distribution remains subject to the [project license status](../LICENSE-STATUS.md).

The manifests convert Google LLC's Open Images validation box annotations to XYXY order and select a subset of images and labels. The annotations are [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). See [Open Images dataset and licensing](https://storage.googleapis.com/openimages/web/factsfigures_v7.html#licenses) and [Kuznetsova et al., IJCV 2020](https://doi.org/10.1007/s11263-020-01316-z).
