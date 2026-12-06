import numpy as np, sys, json
from multiprocessing import Pool
from PIL import Image
from ai_edge_litert.interpreter import Interpreter
MODEL='/home/user/gallery-cleanup/detection/src/main/assets/alcohol_gambling_tinyclip_vit40m_dynint8.tflite'
def rnd(x): return int(np.floor(x+0.5))
def crop_rect(W,H,box,scale):
    # Same as PeopleGenderMath.cropRect in the app.
    x0,y0,x1,y1=box[0]*W,box[1]*H,box[2]*W,box[3]*H
    x0,y0,x1,y1=rnd(x0),rnd(y0),rnd(x1),rnd(y1)
    cx,cy=(x0+x1)/2,(y0+y1)/2
    s=min(max(x1-x0,y1-y0)*scale,min(W,H))
    s=max(1,min(rnd(s),min(W,H)))
    l=min(max(rnd(cx-s/2),0),W-s); t=min(max(rnd(cy-s/2),0),H-s)
    return (l,t,l+s,t+s)
def init():
    global it, inp, out
    it=Interpreter(model_path=MODEL, num_threads=1); it.allocate_tensors()
    inp=it.get_input_details()[0]['index']; out=it.get_output_details()[0]['index']
def feat(a):
    e,scale=a
    im=Image.open(f"/tmp/gimgs/{e['id']}.jpg").convert('RGB')
    c=im.crop(crop_rect(im.width,im.height,e['box'],scale)).resize((224,224),Image.BILINEAR)
    it.set_tensor(inp,np.asarray(c,np.float32)[None]); it.invoke(); return it.get_tensor(out).reshape(-1).copy()
if __name__=='__main__':
    sel=json.load(open(sys.argv[1])); scale=float(sys.argv[2])
    with Pool(4,init) as pool: F=np.stack(pool.map(feat,[(e,scale) for e in sel],chunksize=32))
    np.save(sys.argv[3],F); print(F.shape)
