"""Trace only the owner-supplied logo alpha silhouette into native Android vectors.

Development-only dependency: the already isolated OpenCV host experiment environment.
No model, generated replacement, source-image publication or network access.
"""
from pathlib import Path
import argparse
import hashlib
import json

import cv2
import numpy as np


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('source', type=Path)
    args = parser.parse_args()
    source = cv2.imread(str(args.source), cv2.IMREAD_UNCHANGED)
    if source is None or source.ndim != 3 or source.shape[2] != 4:
        raise ValueError('Expected the approved transparent RGBA symbol')
    digest = hashlib.sha256(args.source.read_bytes()).hexdigest()
    if digest != 'd78eca41aa07404b3c2e867152ad9cbee4b14a8b3ffff02823bf1e2d68d7bb1e':
        raise ValueError('Source is not the owner-approved symbol')
    mask = (source[:, :, 3] >= 128).astype(np.uint8) * 255
    contours, _ = cv2.findContours(mask, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
    contours = [c for c in contours if cv2.contourArea(c) > 100]
    x, y, width, height = cv2.boundingRect(mask)
    traced = [cv2.approxPolyDP(c, .55, True) for c in contours]
    raster = np.zeros_like(mask)
    cv2.fillPoly(raster, traced, 255)
    intersection = np.count_nonzero((mask > 0) & (raster > 0))
    union = np.count_nonzero((mask > 0) | (raster > 0))
    fidelity = intersection / union
    if len(traced) != 5 or fidelity < .995:
        raise ValueError('Silhouette fidelity gate failed')
    paths = []
    for contour in traced:
        points = contour[:, 0, :]
        path = 'M' + ' L'.join(f'{px-x},{py-y}' for px, py in points) + ' Z'
        paths.append(f'    <path android:fillColor="#252B26" android:pathData="{path}" />')
    header = '<?xml version="1.0" encoding="utf-8"?>\n<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
    root = Path(__file__).resolve().parents[1]
    resources = root / 'apps/android/src/main/res'
    symbol = header + f'    android:width="49dp" android:height="50dp" android:viewportWidth="{width}" android:viewportHeight="{height}">\n'
    symbol += '\n'.join(paths) + '\n</vector>\n'
    (resources / 'drawable/beside_symbol.xml').write_text(symbol, encoding='utf-8', newline='\n')
    scale = 64 / max(width, height)
    tx, ty = (108-width*scale)/2, (108-height*scale)/2
    launcher = header + '    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">\n'
    launcher += f'  <group android:scaleX="{scale:.8f}" android:scaleY="{scale:.8f}" android:translateX="{tx:.8f}" android:translateY="{ty:.8f}">\n'
    launcher += '\n'.join(paths) + '\n  </group>\n</vector>\n'
    (resources / 'drawable/ic_launcher_foreground.xml').write_text(launcher, encoding='utf-8', newline='\n')
    manifest = {'source_sha256': digest, 'source_size': [source.shape[1], source.shape[0]],
                'alpha_threshold': 128, 'source_bounds': [x, y, width, height],
                'components': len(traced), 'approximation_max_source_pixels': .55,
                'rasterized_silhouette_iou': fidelity, 'opencv_version': cv2.__version__,
                'method': 'Alpha contour trace, uniform scaling only; flat original charcoal, no arbitrary redraw.',
                'outputs': {str(p.relative_to(root)).replace('\\', '/'): hashlib.sha256(p.read_bytes()).hexdigest()
                            for p in [resources / 'drawable/beside_symbol.xml', resources / 'drawable/ic_launcher_foreground.xml']}}
    (root / 'data/manifests/brand-symbol.json').write_text(json.dumps(manifest, indent=2)+'\n', encoding='utf-8', newline='\n')
    print(f'Traced {len(traced)} components; silhouette IoU={fidelity:.6f}; no source image copied.')


if __name__ == '__main__':
    main()
