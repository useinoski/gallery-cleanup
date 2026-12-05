import json, os, io, concurrent.futures as cf, urllib.request, ssl
from PIL import Image
sel = json.load(open('/tmp/nsfw/selection.json'))
os.makedirs('/tmp/nsfw/imgs', exist_ok=True)
ctx = ssl.create_default_context(cafile='/root/.ccr/ca-bundle.crt')
def get(e):
    p = f"/tmp/nsfw/imgs/{e['id']}.jpg"
    if os.path.exists(p): return True
    for _ in range(3):
        try:
            d = urllib.request.urlopen(f"https://s3.amazonaws.com/open-images-dataset/{e['split']}/{e['id']}.jpg", timeout=60, context=ctx).read()
            im = Image.open(io.BytesIO(d)).convert('RGB'); im.thumbnail((640,640)); im.save(p, quality=90); return True
        except Exception as ex: err = ex
    return False
with cf.ThreadPoolExecutor(24) as ex:
    ok = list(ex.map(get, sel))
print(sum(ok), len(ok))
