import json, os, io, concurrent.futures as cf, urllib.request, ssl
from PIL import Image
sel = json.load(open(__import__('sys').argv[1]))
ids={(e['id'],e['split']) for e in sel}
os.makedirs('/tmp/gimgs', exist_ok=True)
ctx = ssl.create_default_context(cafile='/root/.ccr/ca-bundle.crt')
def get(e):
    i,s=e; p=f"/tmp/gimgs/{i}.jpg"
    if os.path.exists(p): return True
    for _ in range(3):
        try:
            d = urllib.request.urlopen(f"https://s3.amazonaws.com/open-images-dataset/{s}/{i}.jpg", timeout=60, context=ctx).read()
            im = Image.open(io.BytesIO(d)).convert('RGB'); im.thumbnail((640,640)); im.save(p, quality=90); return True
        except Exception as ex: pass
    return False
with cf.ThreadPoolExecutor(16) as ex: ok=list(ex.map(get, ids))
print(sum(ok), len(ok))
