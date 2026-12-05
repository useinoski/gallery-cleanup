import json, sys, glob, numpy as np
from PIL import Image
from ai_edge_litert.interpreter import Interpreter
A='/home/user/gallery-cleanup/detection/src/main/assets/'
def mk(p):
    it = Interpreter(model_path=A+p, num_threads=4); it.allocate_tensors(); return it
nsfw, anime = mk('marqo_vit_tiny_384_int8.tflite'), mk('anime_real_mobilenetv3_v1_4_fp32.tflite')
def run(it, im):
    x = (np.asarray(im, np.float32)/255-0.5)/0.5
    x = x.transpose(2,0,1)[None]
    it.set_tensor(it.get_input_details()[0]['index'], x); it.invoke()
    return it.get_tensor(it.get_output_details()[0]['index'])[0]
def flat(im):
    a = np.asarray(im).astype(np.int32) >> 4
    k = (a[...,0]*16+a[...,1])*16+a[...,2]
    return np.bincount(k.ravel()).max()/k.size
def score(path):
    im = Image.open(path).convert('RGB'); im.thumbnail((640,640))
    w,h = im.size; s=min(w,h); l,t=(w-s)//2,(h-s)//2
    sq = im.crop((l,t,l+s,t+s)).resize((384,384), Image.BILINEAR)
    lg = run(nsfw, sq); e=np.exp(lg-lg.max()); p=e/e.sum()
    an = run(anime, im.resize((384,384), Image.BILINEAR))
    return dict(nsfw=float(p[0]), anime=float(an[0]), flat=float(flat(im)))
if __name__ == '__main__':
    items = [(e['id'], e['group'], f"/tmp/nsfw/imgs/{e['id']}.jpg") for e in json.load(open('/tmp/nsfw/selection.json'))]
    items += [(p.split('/')[-1], 'synthtext', p) for p in sorted(glob.glob('/tmp/nsfw/synth/*.jpg'))]
    out=[]
    for i,(id_,g,p) in enumerate(items):
        try: r=score(p)
        except Exception as ex: print(id_, ex); continue
        r.update(id=id_, group=g); out.append(r)
        if i%500==0: print(i, flush=True)
    json.dump(out, open('/tmp/nsfw/scores.json','w'))
