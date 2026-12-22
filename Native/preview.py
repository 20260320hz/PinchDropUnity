"""Regenerate Unity previews from the same models used by the PICO stage."""
from pathlib import Path
import json
import cv2
import numpy as np
from prepare_assets import load_gaussian_asset, DC_BASIS

root = Path(__file__).resolve().parents[1]
source = root / "Vision/App/SceneAssets"
target = root / "Assets/Resources"
target.mkdir(exist_ok=True)
scenes = json.loads((source / "Scenes.json").read_text(encoding="utf-8"))
for item in scenes:
    name = item["id"]
    image = cv2.imdecode(np.fromfile(source/item["photo"], np.uint8), cv2.IMREAD_COLOR)
    h,w = image.shape[:2]
    preview = cv2.resize(image, (720,round(h*720/w)), interpolation=cv2.INTER_AREA)
    cv2.imencode(".jpg",preview)[1].tofile(target/(name+".jpg"))
    cloud = load_gaussian_asset(source/item["model"])
    cloud = cloud[np.isfinite(cloud).all(axis=1) & (cloud[:,2]>.05)]
    rng = np.random.default_rng(37)
    p = cloud[rng.choice(len(cloud),24000,p= (lambda a:a/a.sum())(1/(1+np.exp(-cloud[:,9].astype(float).clip(-30,30)))))]
    uv = p[:,:2] / p[:,2:3]
    lo, hi = np.percentile(uv,[1,99],axis=0)
    xy = (uv-(hi+lo)/2)/np.maximum(hi-lo,.001)
    xy[:,1] *= -h/w
    z = np.log(p[:,2]/np.median(p[:,2])).clip(-1,1)
    color = (p[:,6:9]*DC_BASIS+.5).clip(0,1)
    np.column_stack([xy,z,color]).astype("<f4").tofile(target/(name+".bytes"))
(target/"catalog.json").write_text(json.dumps({"items":scenes},ensure_ascii=False),encoding="utf8")
