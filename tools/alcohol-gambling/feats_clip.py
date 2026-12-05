import numpy as np, sys
from multiprocessing import Pool
from PIL import Image
from ai_edge_litert.interpreter import Interpreter
MODEL=sys.argv[1]
def init():
    global it, inp, out
    it=Interpreter(model_path=MODEL, num_threads=1); it.allocate_tensors()
    inp=it.get_input_details()[0]['index']; out=it.get_output_details()[0]['index']
def feat(p):
    try:
        im=Image.open(p).convert('RGB'); im.thumbnail((640,640)); im=im.resize((224,224),Image.BILINEAR)
    except Exception: return np.zeros(512,np.float32)
    it.set_tensor(inp,np.asarray(im,np.float32)[None]); it.invoke(); return it.get_tensor(out).reshape(-1).copy()
if __name__=='__main__':
    paths=[l.strip() for l in open(sys.argv[2])]
    with Pool(4,init) as pool: F=np.stack(pool.map(feat,paths,chunksize=64))
    np.save(sys.argv[3],F); print(F.shape)
