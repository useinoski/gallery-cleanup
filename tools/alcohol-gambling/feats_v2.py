import numpy as np, sys, cv2
from multiprocessing import Pool
from ai_edge_litert.interpreter import Interpreter
S=260
def init():
    global it, inp, out
    it = Interpreter(model_path='/tmp/models/effv2b2_dynint8.tflite', num_threads=1); it.allocate_tensors()
    inp = it.get_input_details()[0]['index']; out = it.get_output_details()[0]['index']
def feat(p):
    im = cv2.imread(p)
    if im is None: return np.zeros(1408, np.float32)
    im = cv2.cvtColor(im, cv2.COLOR_BGR2RGB); h,w=im.shape[:2]; s=640/max(h,w)
    if s<1: im=cv2.resize(im,(round(w*s),round(h*s)),interpolation=cv2.INTER_AREA)
    while im.shape[1]//2>=S and im.shape[0]//2>=S: im=cv2.resize(im,(im.shape[1]//2,im.shape[0]//2),interpolation=cv2.INTER_LINEAR)
    im=cv2.resize(im,(S,S),interpolation=cv2.INTER_LINEAR)
    it.set_tensor(inp, im[None].astype(np.float32)); it.invoke()
    return it.get_tensor(out).reshape(-1).copy()
if __name__=='__main__':
    paths=[l.strip() for l in open(sys.argv[1])]
    with Pool(4, init) as pool: F=np.stack(pool.map(feat, paths, chunksize=64))
    np.save(sys.argv[2], F); print(F.shape)
