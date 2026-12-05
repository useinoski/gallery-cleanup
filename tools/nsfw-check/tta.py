import json, numpy as np
from PIL import Image, ImageOps
from ai_edge_litert.interpreter import Interpreter
it=Interpreter(model_path='/home/user/gallery-cleanup/detection/src/main/assets/marqo_vit_tiny_384_int8.tflite', num_threads=4); it.allocate_tensors()
def p(im):
    x=((np.asarray(im,np.float32)/255-.5)/.5).transpose(2,0,1)[None]
    it.set_tensor(it.get_input_details()[0]['index'],x); it.invoke(); l=it.get_tensor(it.get_output_details()[0]['index'])[0]
    e=np.exp(l-l.max()); return float((e/e.sum())[0])
S=json.load(open('/tmp/nsfw/scores.json'))
for i,t in enumerate(S):
    pth=f"/tmp/nsfw/imgs/{t['id']}.jpg" if t['group']!='synthtext' else f"/tmp/nsfw/synth/{t['id']}"
    im=Image.open(pth).convert('RGB'); im.thumbnail((640,640)); w,h=im.size; s=min(w,h); l,tt=(w-s)//2,(h-s)//2
    c=im.crop((l,tt,l+s,tt+s)).resize((384,384),Image.BILINEAR)
    t['flip']=p(ImageOps.mirror(c)); t['squash']=p(im.resize((384,384),Image.BILINEAR))
    if i%1000==0: print(i,flush=True)
json.dump(S,open('/tmp/nsfw/scores2.json','w'))
